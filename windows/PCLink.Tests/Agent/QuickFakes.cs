using PCLink.Agent.Commands;
using PCLink.Agent.Services;
using PCLink.Core.Protocol;

namespace PCLink.Tests.Agent;

internal sealed class FakeQuick : IQuickActions
{
    public readonly List<string> Calls = [];
    public Exception? CaptureThrows;
    public Exception? KillThrows;

    public void MediaKey(MediaKey key) => Calls.Add($"key:{key}");
    public void SetVolume(int level) => Calls.Add($"volume:{level}");

    public Task<MediaInfoResult> MediaInfoAsync(CancellationToken ct)
    {
        Calls.Add("info");
        return Task.FromResult(new MediaInfoResult("Song", "Artist", "Spotify", true, 40, false, ["Speakers"]));
    }

    public Task<ProcessListResult> ListProcessesAsync(CancellationToken ct)
    {
        Calls.Add("list");
        return Task.FromResult(new ProcessListResult([new ProcessInfoDto(10, "notepad", 1.5, 1000, "running", false)], false));
    }

    public void KillProcess(ProcessKillParams p)
    {
        if (KillThrows is not null) throw KillThrows;
        Calls.Add($"kill:{p.Pid}:{p.Name}");
    }

    public MonitorListResult ListMonitors()
    {
        Calls.Add("monitors");
        return new MonitorListResult([new MonitorDto(0, "DISPLAY1", 2560, 1440, true)]);
    }

    public int FramesCaptured;
    /// <summary>True: every capture returns the same bytes (the screen did not change).</summary>
    public bool SameFrames;
    public int LastMaxSide;
    public long LastQuality;
    public CapturedImage CaptureFrame(int monitorIndex, int maxSide, long quality)
    {
        if (CaptureThrows is not null) throw CaptureThrows;
        int n = Interlocked.Increment(ref FramesCaptured);
        LastMaxSide = maxSide;
        LastQuality = quality;
        return new CapturedImage([0xFF, 0xD8, 0xFF, SameFrames ? (byte)0 : (byte)n, 0xD9], 1280, 720);
    }

    public CapturedImage Capture(int monitorIndex)
    {
        if (CaptureThrows is not null) throw CaptureThrows;
        Calls.Add($"capture:{monitorIndex}");
        return new CapturedImage([0xFF, 0xD8, 0xFF, 0xD9], 1920, 1080);
    }
}

internal sealed class FakeSink : IScreenshotSink
{
    public readonly List<(string CommandId, int Bytes)> Uploads = [];
    public readonly List<(string CommandId, string Text)> Clipboard = [];

    public Task UploadClipboardAsync(string commandId, string text, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        Clipboard.Add((commandId, text));
        return Task.CompletedTask;
    }
    public Exception? Throws;
    public readonly List<(string CommandId, byte[] Data)> FileUploads = [];
    /// <summary>What the phone sent for a FILE_WRITE command.</summary>
    public readonly Dictionary<string, byte[]> PhoneChunks = [];

    public Task UploadFileChunkAsync(string commandId, byte[] data, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        FileUploads.Add((commandId, data));
        return Task.CompletedTask;
    }

    public Task<byte[]> DownloadFileChunkAsync(string commandId, CancellationToken ct) =>
        PhoneChunks.Remove(commandId, out var d) ? Task.FromResult(d) : throw new InvalidOperationException("no chunk");

    public Task UploadAsync(string commandId, byte[] jpeg, CancellationToken ct)
    {
        if (Throws is not null) throw Throws;
        Uploads.Add((commandId, jpeg.Length));
        return Task.CompletedTask;
    }
}

internal sealed class FakeNotifier : IUserNotifier
{
    public readonly List<string> Notices = [];
    public void Notify(string title, string text) => Notices.Add(text);
}

internal sealed class FakeClipboard : IPcClipboard
{
    public string? Text;
    public Exception? Throws;
    public string? GetText() => Throws is not null ? throw Throws : Text;
    public void SetText(string text)
    {
        if (Throws is not null) throw Throws;
        Text = text;
    }
    /// <summary>The file put on the clipboard (0.10.1); a non-PNG name stands for "not a picture".</summary>
    public string? ImagePath;
    /// <summary>What a copied picture saves as, or null when none is copied.</summary>
    public byte[]? CopiedPng;
    public void SetImage(string path)
    {
        if (!path.EndsWith(".png", StringComparison.OrdinalIgnoreCase)) throw new CommandFailedException("NOT_AN_IMAGE", "Not a picture.");
        ImagePath = path;
    }
    public bool SaveImagePng(string path)
    {
        if (CopiedPng is null) return false;
        File.WriteAllBytes(path, CopiedPng);
        return true;
    }
}
