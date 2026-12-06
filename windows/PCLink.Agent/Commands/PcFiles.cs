using System.Runtime.InteropServices;
using System.Text.Json;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Commands;

/// <summary>One chunk read from a file (PROTOCOL.md: Files, 0.9.5).</summary>
public sealed record FileChunk(byte[] Data, long Size, DateTimeOffset Modified, bool Eof);

/// <summary>
/// The signed-in user's folders for the phone (PROTOCOL.md: Files, 0.9.5): list and read inside the allowed roots,
/// receive files into <c>Downloads\PC Link</c> only. Runs as the logged-on user, so Windows ACLs apply too.
/// </summary>
public interface IPcFiles
{
    FileListResult List(string root, string path);
    FileChunk Read(string root, string path, long offset, int length);
    /// <summary>Appends a chunk. 0.10.0: <paramref name="sha256"/> is checked first; a repeated chunk is answered without writing.</summary>
    /// <remarks>0.10.1: <paramref name="dir"/> is a folder inside Downloads\PC Link ("/" separated), created when missing.</remarks>
    FileWriteResult Write(string uploadId, string name, long offset, byte[] data, bool last, string? sha256 = null, string? dir = null);

    /// <summary>The full path of a file directly in Downloads\PC Link (0.10.1, clipboard pictures); NOT_FOUND otherwise.</summary>
    string InboxFile(string name);

    /// <summary>A new, unused path directly in Downloads\PC Link for <paramref name="name"/> (never overwriting).</summary>
    string NewInboxPath(string name);
}

public sealed class LocalFiles : IPcFiles
{
    /// <summary>A FILE_LIST result stays under the server's 64 KiB result limit.</summary>
    public const int MaxListChars = 56 * 1024;
    public const string PartSuffix = ".pclink-part";
    /// <summary>Space left on the disk after a received chunk.</summary>
    public const long FreeSpaceMargin = 200L * 1024 * 1024;

    private readonly Func<string, string?> _roots;
    private readonly string _inbox;
    private readonly Func<string, long> _freeSpace;
    private readonly Dictionary<string, (string Part, long Written)> _uploads = [];
    /// <summary>The last chunk of each upload (0.10.0): where it started, its hash and the answer, to answer a retry.</summary>
    private readonly Dictionary<string, (long Offset, string Hash, FileWriteResult Result, DateTime At)> _lastChunk = [];

    public static string Sha256Hex(byte[] data) => Convert.ToHexStringLower(System.Security.Cryptography.SHA256.HashData(data));
    private readonly Lock _gate = new();

    /// <param name="roots">Root name (DESKTOP, …) to folder, or null when the root does not exist.</param>
    /// <param name="inbox">Where received files go (<c>Downloads\PC Link</c>).</param>
    public LocalFiles(Func<string, string?> roots, string inbox, Func<string, long>? freeSpace = null)
    {
        _roots = roots;
        _inbox = inbox;
        _freeSpace = freeSpace ?? (dir => new DriveInfo(Path.GetPathRoot(dir)!).AvailableFreeSpace);
    }

    /// <summary>The real folders of the signed-in user.</summary>
    public static LocalFiles ForCurrentUser()
    {
        string downloads = KnownDownloads();
        return new LocalFiles(root => root switch
        {
            "DESKTOP" => Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
            "DOCUMENTS" => Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
            "DOWNLOADS" => downloads,
            "PICTURES" => Environment.GetFolderPath(Environment.SpecialFolder.MyPictures),
            "MUSIC" => Environment.GetFolderPath(Environment.SpecialFolder.MyMusic),
            "VIDEOS" => Environment.GetFolderPath(Environment.SpecialFolder.MyVideos),
            _ => null,
        }, Path.Combine(downloads, "PC Link"));
    }

    public FileListResult List(string root, string path)
    {
        var dir = new DirectoryInfo(Resolve(root, path));
        if (!dir.Exists) throw new CommandFailedException(ErrorCodes.NotFound, "Folder not found.");
        List<FileSystemInfo> items;
        try
        {
            items = dir.EnumerateFileSystemInfos()
                .Where(i => (i.Attributes & (FileAttributes.Hidden | FileAttributes.System)) == 0 && i.LinkTarget is null)
                .OrderBy(i => i is FileInfo).ThenBy(i => i.Name, StringComparer.CurrentCultureIgnoreCase)
                .ToList();
        }
        catch (UnauthorizedAccessException) { throw new CommandFailedException("ACCESS_DENIED", "Windows does not allow reading this folder."); }

        var entries = new List<FileEntryDto>();
        int chars = 64;
        foreach (var i in items)
        {
            var e = new FileEntryDto(i.Name, i is DirectoryInfo, i is FileInfo f ? f.Length : null,
                new DateTimeOffset(i.LastWriteTimeUtc, TimeSpan.Zero));
            chars += JsonSerializer.Serialize(e, PcLinkJson.Options).Length + 1;
            if (chars > MaxListChars) return new FileListResult(entries, true);
            entries.Add(e);
        }
        return new FileListResult(entries, false);
    }

    public FileChunk Read(string root, string path, long offset, int length)
    {
        string full = Resolve(root, path);
        if (!File.Exists(full)) throw new CommandFailedException(ErrorCodes.NotFound, "File not found.");
        try
        {
            using var fs = new FileStream(full, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            long size = fs.Length;
            var modified = new DateTimeOffset(File.GetLastWriteTimeUtc(full), TimeSpan.Zero);
            if (offset >= size) return new FileChunk([], size, modified, true);
            fs.Seek(offset, SeekOrigin.Begin);
            var buffer = new byte[(int)Math.Min(length, size - offset)];
            int n = 0;
            while (n < buffer.Length)
            {
                int r = fs.Read(buffer, n, buffer.Length - n);
                if (r == 0) break;
                n += r;
            }
            if (n < buffer.Length) Array.Resize(ref buffer, n);
            return new FileChunk(buffer, size, modified, offset + n >= size);
        }
        catch (UnauthorizedAccessException) { throw new CommandFailedException("ACCESS_DENIED", "Windows does not allow reading this file."); }
        catch (IOException ex) when (ex is not FileNotFoundException) { throw new CommandFailedException("FILE_BUSY", "The file is in use by another app."); }
    }

    public FileWriteResult Write(string uploadId, string name, long offset, byte[] data, bool last, string? sha256 = null, string? dir = null)
    {
        if (!IsSafeName(name)) throw new CommandFailedException(ErrorCodes.ValidationFailed, "Invalid file name.");
        string[] folders = dir is null ? [] : dir.Split('/');
        if (dir is not null && (dir.Length > 400 || folders.Length > 8 || !folders.All(IsSafeName)))
            throw new CommandFailedException(ErrorCodes.ValidationFailed, "Invalid folder.");
        string hash = Sha256Hex(data);
        if (sha256 is not null && !string.Equals(sha256, hash, StringComparison.OrdinalIgnoreCase))
            throw new CommandFailedException("CHECKSUM_MISMATCH", "The chunk arrived damaged; send it again.");
        lock (_gate)
        {
            // A retry of the chunk just written (its answer was lost on the way): same answer, nothing written twice.
            foreach (var stale in _lastChunk.Where(e => e.Value.At < DateTime.UtcNow.AddMinutes(-10)).Select(e => e.Key).ToList())
                _lastChunk.Remove(stale);
            if (_lastChunk.TryGetValue(uploadId, out var prev) && prev.Offset == offset && prev.Hash == hash)
                return prev.Result;
            var result = WriteLocked(uploadId, name, offset, data, last, folders);
            _lastChunk[uploadId] = (offset, hash, result, DateTime.UtcNow);
            return result;
        }
    }

    private FileWriteResult WriteLocked(string uploadId, string name, long offset, byte[] data, bool last, string[] folders)
    {
        {
            Directory.CreateDirectory(_inbox);
            string part;
            long written;
            if (offset == 0)
            {
                CleanStaleParts();
                if (_uploads.Remove(uploadId, out var old)) TryDelete(old.Part);
                part = Path.Combine(_inbox, $"{name}.{uploadId[..Math.Min(8, uploadId.Length)]}{PartSuffix}");
                File.Create(part).Dispose();
                written = 0;
            }
            else if (_uploads.TryGetValue(uploadId, out var u) && u.Written == offset && File.Exists(u.Part))
            {
                (part, written) = u;
            }
            else throw new CommandFailedException("OFFSET_MISMATCH", "This upload is unknown here or out of order; start it over.");

            if (_freeSpace(_inbox) < data.Length + FreeSpaceMargin)
            {
                _uploads.Remove(uploadId);
                TryDelete(part);
                throw new CommandFailedException("DISK_FULL", "Not enough free space on this PC.");
            }
            using (var fs = new FileStream(part, FileMode.Append, FileAccess.Write, FileShare.None))
                fs.Write(data);
            written += data.Length;
            if (!last)
            {
                _uploads[uploadId] = (part, written);
                return new FileWriteResult(written, null);
            }
            _uploads.Remove(uploadId);
            string final = UniquePath(InboxFolder(folders), name);
            File.Move(part, final);
            return new FileWriteResult(written, Path.GetFileName(final));
        }
    }

    /// <summary>Downloads\PC Link plus <paramref name="folders"/>, created when missing; never through a link or junction.</summary>
    private string InboxFolder(string[] folders)
    {
        string cur = _inbox;
        foreach (string f in folders)
        {
            cur = Path.Combine(cur, f);
            if (File.Exists(cur)) throw new CommandFailedException("ACCESS_DENIED", "A file has that folder's name.");
            var info = new DirectoryInfo(cur);
            if (info.Exists && info.LinkTarget is not null) throw new CommandFailedException("ACCESS_DENIED", "Links and junctions are not followed.");
            if (!info.Exists) info.Create();
        }
        return cur;
    }

    public string InboxFile(string name)
    {
        if (!IsSafeName(name)) throw new CommandFailedException(ErrorCodes.ValidationFailed, "Invalid file name.");
        var info = new FileInfo(Path.Combine(_inbox, name));
        if (!info.Exists || info.LinkTarget is not null) throw new CommandFailedException(ErrorCodes.NotFound, "File not found.");
        return info.FullName;
    }

    public string NewInboxPath(string name)
    {
        if (!IsSafeName(name)) throw new CommandFailedException(ErrorCodes.ValidationFailed, "Invalid file name.");
        Directory.CreateDirectory(_inbox);
        return UniquePath(_inbox, name);
    }

    /// <summary>A full path inside the root: canonical, never leaving it, never through a link or junction.</summary>
    internal string Resolve(string root, string path)
    {
        string? baseDir = _roots(root);
        if (string.IsNullOrEmpty(baseDir) || !Directory.Exists(baseDir))
            throw new CommandFailedException(ErrorCodes.NotFound, "This folder does not exist on this PC.");
        baseDir = Path.TrimEndingDirectorySeparator(Path.GetFullPath(baseDir));
        var parts = path.Split(['/', '\\'], StringSplitOptions.RemoveEmptyEntries);
        if (parts.Any(p => p is "." or ".." || p.Contains(':') || p.Any(char.IsControl)))
            throw new CommandFailedException("ACCESS_DENIED", "Path outside the allowed folders.");
        string full = Path.GetFullPath(Path.Combine([baseDir, .. parts]));
        if (!full.Equals(baseDir, StringComparison.OrdinalIgnoreCase) &&
            !full.StartsWith(baseDir + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
            throw new CommandFailedException("ACCESS_DENIED", "Path outside the allowed folders.");
        string cur = baseDir;
        foreach (string p in parts)
        {
            cur = Path.Combine(cur, p);
            FileSystemInfo info = Directory.Exists(cur) ? new DirectoryInfo(cur) : new FileInfo(cur);
            if (!info.Exists) break;
            if (info.LinkTarget is not null)
                throw new CommandFailedException("ACCESS_DENIED", "Links and junctions are not followed.");
            if ((info.Attributes & (FileAttributes.Hidden | FileAttributes.System)) != 0)
                throw new CommandFailedException(ErrorCodes.NotFound, "Not found.");
        }
        return full;
    }

    internal static bool IsSafeName(string name) =>
        name.Length is > 0 and <= 200 && name.Trim().Length > 0 && Path.GetFileName(name) == name &&
        name.IndexOfAny(['\\', '/', ':', '*', '?', '"', '<', '>', '|']) < 0 && !name.Any(char.IsControl) &&
        !name.EndsWith('.') && !name.EndsWith(' ') && !IsReservedName(name);

    private static bool IsReservedName(string name)
    {
        string stem = name.Split('.')[0].ToUpperInvariant();
        return stem is "CON" or "PRN" or "AUX" or "NUL" ||
            (stem.Length == 4 && (stem.StartsWith("COM") || stem.StartsWith("LPT")) && char.IsDigit(stem[3]));
    }

    /// <summary>Never overwrites: <c>name.ext</c>, then <c>name (2).ext</c>, <c>name (3).ext</c>, …</summary>
    internal static string UniquePath(string dir, string name)
    {
        string candidate = Path.Combine(dir, name);
        string stem = Path.GetFileNameWithoutExtension(name), ext = Path.GetExtension(name);
        for (int i = 2; File.Exists(candidate) || Directory.Exists(candidate); i++)
            candidate = Path.Combine(dir, $"{stem} ({i}){ext}");
        return candidate;
    }

    /// <summary>Unfinished uploads older than a day (the phone gave up or the agent restarted).</summary>
    private void CleanStaleParts()
    {
        var active = _uploads.Values.Select(u => u.Part).ToHashSet(StringComparer.OrdinalIgnoreCase);
        foreach (var f in new DirectoryInfo(_inbox).EnumerateFiles("*" + PartSuffix))
            if (!active.Contains(f.FullName) && f.LastWriteTimeUtc < DateTime.UtcNow.AddDays(-1)) TryDelete(f.FullName);
    }

    private static void TryDelete(string path)
    {
        try { File.Delete(path); } catch (IOException) { } catch (UnauthorizedAccessException) { }
    }

    private static string KnownDownloads()
    {
        var id = new Guid("374DE290-123F-4565-9164-39C4925E467B");
        if (SHGetKnownFolderPath(ref id, 0, IntPtr.Zero, out IntPtr p) == 0)
        {
            try { return Marshal.PtrToStringUni(p)!; }
            finally { Marshal.FreeCoTaskMem(p); }
        }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }

    [DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath(ref Guid id, uint flags, IntPtr token, out IntPtr path);
}
