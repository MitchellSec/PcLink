using System.Text.RegularExpressions;

namespace PCLink.Security;

/// <summary>
/// Confines file paths to a set of allowed roots. Rejects: device/UNC/extended paths, alternate data streams,
/// reserved DOS device names, traversal outside the roots and reparse points (junctions/symlinks) whose final
/// target lies outside the root that contains them.
/// </summary>
public sealed partial class PathSandbox
{
    private readonly List<string> _roots;

    public PathSandbox(IEnumerable<string> roots)
    {
        _roots = roots.Select(r => EnsureTrailingSeparator(Path.GetFullPath(r))).Distinct(StringComparer.OrdinalIgnoreCase).ToList();
        if (_roots.Count == 0) throw new ArgumentException("At least one root is required.", nameof(roots));
    }

    public IReadOnlyList<string> Roots => _roots;

    public bool TryResolve(string? path, out string fullPath, out string? error)
    {
        fullPath = "";
        error = Check(path, out var resolved);
        if (error is null) fullPath = resolved!;
        return error is null;
    }

    /// <summary>Returns the canonical path or throws <see cref="UnauthorizedAccessException"/>.</summary>
    public string Resolve(string path) =>
        TryResolve(path, out var full, out var error) ? full : throw new UnauthorizedAccessException(error);

    private string? Check(string? path, out string? resolved)
    {
        resolved = null;
        if (string.IsNullOrWhiteSpace(path)) return "Path is empty.";
        if (path.Length > 32_000) return "Path too long.";
        if (path.IndexOf('\0') >= 0 || path.Any(c => c < 0x20)) return "Path contains control characters.";
        string p = path.Replace('/', '\\');
        if (p.StartsWith(@"\\", StringComparison.Ordinal)) return "UNC, device and extended-length paths are not allowed.";
        // A colon is only legal as the drive separator at index 1 ("C:\..."); anything else is an ADS or device syntax.
        int colon = p.IndexOf(':');
        if (colon >= 0 && (colon != 1 || !char.IsAsciiLetter(p[0]) || p.IndexOf(':', 2) >= 0)) return "Alternate data streams are not allowed.";
        if (colon == 1 && (p.Length < 3 || p[2] != '\\')) return "Drive-relative paths are not allowed.";

        foreach (var segment in p.Split('\\', StringSplitOptions.RemoveEmptyEntries))
        {
            if (ReservedName().IsMatch(segment)) return "Reserved device names are not allowed.";
            if (segment.EndsWith('.') && segment != "." && segment != "..") return "Trailing dots are not allowed.";
            if (segment.EndsWith(' ')) return "Trailing spaces are not allowed.";
        }

        string full;
        try { full = Path.GetFullPath(p); }
        catch (Exception ex) when (ex is ArgumentException or NotSupportedException or PathTooLongException) { return "Invalid path."; }

        string? root = _roots.FirstOrDefault(r => IsUnder(full, r));
        if (root is null) return "Path is outside the allowed roots.";

        // Walk every existing component below the root; any reparse point must resolve back inside the same root.
        string current = root.TrimEnd('\\');
        string relative = full.Length > root.Length ? full[root.Length..] : "";
        foreach (var part in relative.Split('\\', StringSplitOptions.RemoveEmptyEntries))
        {
            current = Path.Combine(current, part);
            FileSystemInfo info = Directory.Exists(current) ? new DirectoryInfo(current) : new FileInfo(current);
            if (!info.Exists) break; // nothing further exists; a new file/dir would be created inside the root
            if (info.Attributes.HasFlag(FileAttributes.ReparsePoint))
            {
                FileSystemInfo? target;
                try { target = info.ResolveLinkTarget(returnFinalTarget: true); }
                catch (IOException) { return "Unresolvable reparse point."; }
                if (target is null) return "Unsupported reparse point.";
                if (!IsUnder(EnsureTrailingSeparator(Path.GetFullPath(target.FullName)), root))
                    return "Reparse point escapes the allowed root.";
            }
        }

        resolved = full;
        return null;
    }

    private static bool IsUnder(string full, string rootWithSeparator) =>
        EnsureTrailingSeparator(full).StartsWith(rootWithSeparator, StringComparison.OrdinalIgnoreCase);

    private static string EnsureTrailingSeparator(string p) => p.EndsWith('\\') ? p : p + "\\";

    [GeneratedRegex(@"^(CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|COM[0-9¹²³]|LPT[0-9¹²³])(\..*)?$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant)]
    private static partial Regex ReservedName();
}
