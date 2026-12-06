using Microsoft.Extensions.Logging;

namespace PCLink.Agent.Services;

/// <summary>Visible notices for the person at the PC (e.g. "a screenshot was sent to your phone").</summary>
public interface IUserNotifier
{
    void Notify(string title, string text);
}

/// <summary>
/// Shows notices through the tray icon (a Windows notification). Every notice is also written to the log, so it is
/// on record even when the tray is not running (Windows service mode).
/// </summary>
public sealed class UserNotifier(ILogger<UserNotifier> log) : IUserNotifier
{
    private volatile Action<string, string>? _show;

    /// <summary>Set by <see cref="TrayIcon"/> once its icon exists; null again when it closes.</summary>
    internal void Attach(Action<string, string>? show) => _show = show;

    public void Notify(string title, string text)
    {
        log.LogInformation("Notice shown to the PC's user: {Title} — {Text}", title, text);
        _show?.Invoke(title, text);
    }
}

/// <summary>Where a captured screenshot goes: the backend's screenshot path for the command.</summary>
public interface IScreenshotSink
{
    Task UploadAsync(string commandId, byte[] jpeg, CancellationToken ct);
    /// <summary>CLIPBOARD_GET text (0.9.4), same single-download path as screenshots.</summary>
    Task UploadClipboardAsync(string commandId, string text, CancellationToken ct);
    /// <summary>FILE_READ chunk (0.9.5).</summary>
    Task UploadFileChunkAsync(string commandId, byte[] data, CancellationToken ct);
    /// <summary>FILE_WRITE chunk the phone sent (0.9.5), taken once.</summary>
    Task<byte[]> DownloadFileChunkAsync(string commandId, CancellationToken ct);
}

public sealed class BackendScreenshotSink(BackendClient backend, DeviceTokenProvider tokens) : IScreenshotSink
{
    public async Task UploadAsync(string commandId, byte[] jpeg, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadScreenshotAsync(token, commandId, jpeg, ct).ConfigureAwait(false);
    }

    public async Task UploadClipboardAsync(string commandId, string text, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadClipboardAsync(token, commandId, text, ct).ConfigureAwait(false);
    }

    public async Task UploadFileChunkAsync(string commandId, byte[] data, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        await backend.UploadFileChunkAsync(token, commandId, data, ct).ConfigureAwait(false);
    }

    public async Task<byte[]> DownloadFileChunkAsync(string commandId, CancellationToken ct)
    {
        string token = await tokens.GetTokenAsync(ct).ConfigureAwait(false);
        return await backend.DownloadFileChunkAsync(token, commandId, ct).ConfigureAwait(false);
    }
}
