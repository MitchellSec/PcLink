using System.ComponentModel;
using System.Runtime.InteropServices;
using Microsoft.Extensions.Logging;
using System.Text.Json;
using PCLink.Agent.Commands;
using PCLink.Core.Protocol;
using PCLink.Security;

namespace PCLink.Agent.Services;

/// <summary>The PC's power actions, behind an interface so command handling is testable without turning the PC off.</summary>
public interface IPowerActions
{
    void Lock();
    void Sleep();
    /// <summary>Schedules a shutdown or restart with a visible Windows notice; open apps may still ask to save.</summary>
    void Shutdown(bool restart, int graceSeconds, string message);
}

/// <summary>
/// Runs <c>command.execute</c> messages. Everything is re-validated here (type allow-list, params, 60 s expiry, replay)
/// against this PC's own copy of the issuing user's permissions; without a copy the command is denied.
/// </summary>
public sealed class CommandExecutor(AgentConfigStore config, IPowerActions power, IQuickActions quick,
    IScreenshotSink screenshots, IUserNotifier notifier, ILogger<CommandExecutor> log, IPcClipboard? clipboard = null, IPcFiles? files = null)
{
    /// <summary>Longest clipboard text sent to the phone (the upload stays under the server's 1 MiB).</summary>
    public const int MaxClipboardGetChars = 262_144;
    private readonly IPcClipboard _clipboard = clipboard ?? new WindowsClipboard();
    private readonly Lazy<IPcFiles> _files = new(() => files ?? LocalFiles.ForCurrentUser());
    /// <summary>Shutdown/restart always give the person at the PC this long to see the notice and save their work.</summary>
    public const int MinimumNoticeSeconds = 10;
    public const string PausedError = "DEVICE_PAUSED";
    private readonly CommandValidator _validator = new();

    private static readonly HashSet<CommandType> Supported =
    [
        CommandType.PowerLock, CommandType.PowerSleep, CommandType.PowerShutdown, CommandType.PowerRestart,
        CommandType.MediaKey, CommandType.MediaSetVolume, CommandType.MediaInfo, CommandType.ProcessList,
        CommandType.ProcessKill, CommandType.MonitorList, CommandType.Screenshot, CommandType.ClipboardSet,
        CommandType.ClipboardGet, CommandType.FileList, CommandType.FileRead, CommandType.FileWrite,
    ];

    public async Task ExecuteAsync(CommandDto cmd, Func<CommandUpdatePayload, Task> send, DateTimeOffset? now = null,
        CancellationToken ct = default)
    {
        var granted = Granted(cmd.UserId);
        var v = _validator.Validate(cmd, now ?? DateTimeOffset.UtcNow, granted);
        if (!v.Ok)
        {
            log.LogWarning("Refused command {Type}: {Code} {Error}", cmd.Type, v.ErrorCode, v.Error);
            var status = v.ErrorCode == "EXPIRED" ? CommandStatus.Expired : CommandStatus.Failed;
            await send(new CommandUpdatePayload { CommandId = cmd.Id, Status = status, Error = $"{v.ErrorCode}: {v.Error}" }).ConfigureAwait(false);
            return;
        }
        var type = v.Type!.Value;
        if (config.Current.RemoteAccessPaused)
        {
            // The person at the PC paused remote access from the tray: nothing runs until they resume it.
            log.LogInformation("Refused {Type}: remote access is paused on this PC", type);
            await Fail(cmd, send, $"{PausedError}: Remote access is paused on this PC.").ConfigureAwait(false);
            return;
        }
        if (!Supported.Contains(type))
        {
            await Fail(cmd, send, "Not supported by this PC Link version yet.").ConfigureAwait(false);
            return;
        }

        // File chunks arrive many per second during a transfer: one log line per transfer, not per chunk.
        if (!IsFollowUpChunk(type, cmd)) log.LogInformation("Running {Type} requested from the owner's phone", type);
        await send(new CommandUpdatePayload { CommandId = cmd.Id, Status = CommandStatus.Running }).ConfigureAwait(false);
        try
        {
            switch (type)
            {
                case CommandType.PowerLock:
                    power.Lock();
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.PowerShutdown or CommandType.PowerRestart:
                    bool restart = type == CommandType.PowerRestart;
                    int grace = Math.Max(MinimumNoticeSeconds, DelaySeconds(cmd));
                    power.Shutdown(restart, grace, Notice(restart));
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.PowerSleep:
                    // Report first: once asleep the PC cannot answer.
                    await Succeed(cmd, send).ConfigureAwait(false);
                    await Task.Delay(TimeSpan.FromSeconds(1), ct).ConfigureAwait(false);
                    power.Sleep();
                    break;
                case CommandType.MediaKey:
                    quick.MediaKey(Params<MediaKeyParams>(cmd).Key);
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.MediaSetVolume:
                    quick.SetVolume(Params<MediaSetVolumeParams>(cmd).Level);
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.MediaInfo:
                    await Succeed(cmd, send, await quick.MediaInfoAsync(ct).ConfigureAwait(false)).ConfigureAwait(false);
                    break;
                case CommandType.ProcessList:
                    await Succeed(cmd, send, await quick.ListProcessesAsync(ct).ConfigureAwait(false)).ConfigureAwait(false);
                    break;
                case CommandType.ProcessKill:
                    var kill = Params<ProcessKillParams>(cmd);
                    quick.KillProcess(kill);
                    log.LogInformation("Ended process {Name} ({Pid}) at the owner's request", kill.Name, kill.Pid);
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.MonitorList:
                    await Succeed(cmd, send, quick.ListMonitors()).ConfigureAwait(false);
                    break;
                case CommandType.Screenshot:
                    var image = await Task.Run(() => quick.Capture(Params<ScreenshotParams>(cmd).MonitorIndex), ct).ConfigureAwait(false);
                    // Never a hidden capture: the person at the PC is told every time.
                    var (title, text) = ScreenshotNotice();
                    notifier.Notify(title, text);
                    await screenshots.UploadAsync(cmd.Id, image.Jpeg, ct).ConfigureAwait(false);
                    await Succeed(cmd, send, new ScreenshotInfoResult("image/jpeg", image.Width, image.Height)).ConfigureAwait(false);
                    break;
                case CommandType.ClipboardSet:
                    var cs = Params<ClipboardSetParams>(cmd);
                    if (cs.ImageFile is { } imageFile)
                    {
                        // 0.10.1: a picture the phone just sent to Downloads\PC Link.
                        _clipboard.SetImage(_files.Value.InboxFile(imageFile));
                        notifier.Notify("PC Link", Pt
                            ? "O celular do dono copiou uma imagem para a área de transferência deste PC."
                            : "The owner's phone copied a picture to this PC's clipboard.");
                        await Succeed(cmd, send).ConfigureAwait(false);
                        break;
                    }
                    _clipboard.SetText(cs.Text!);
                    notifier.Notify("PC Link", Pt
                        ? "O celular do dono copiou um texto para a área de transferência deste PC."
                        : "The owner's phone copied text to this PC's clipboard.");
                    await Succeed(cmd, send).ConfigureAwait(false);
                    break;
                case CommandType.ClipboardGet:
                    // 0.10.1: a copied picture is saved as PNG in Downloads\PC Link; the phone then reads it as a file.
                    string? savedImage = null;
                    if (Params<ClipboardGetParams>(cmd).Image == true)
                    {
                        string target = _files.Value.NewInboxPath($"clipboard-{DateTime.Now:yyyyMMdd-HHmmss}.png");
                        if (_clipboard.SaveImagePng(target)) savedImage = Path.GetFileName(target);
                    }
                    string? clip = _clipboard.GetText();
                    // Never a hidden read: the person at the PC is told every time.
                    notifier.Notify("PC Link", Pt
                        ? "O celular do dono leu o texto da área de transferência deste PC."
                        : "The owner's phone read the text on this PC's clipboard.");
                    if (string.IsNullOrEmpty(clip))
                    {
                        await Succeed(cmd, send, new ClipboardGetResult(0, false, savedImage)).ConfigureAwait(false);
                        break;
                    }
                    bool cut = clip.Length > MaxClipboardGetChars;
                    if (cut) clip = clip[..MaxClipboardGetChars];
                    await screenshots.UploadClipboardAsync(cmd.Id, clip, ct).ConfigureAwait(false);
                    await Succeed(cmd, send, new ClipboardGetResult(clip.Length, cut, savedImage)).ConfigureAwait(false);
                    break;
                case CommandType.FileList:
                    var lp = Params<FileListParams>(cmd);
                    await Succeed(cmd, send, _files.Value.List(lp.Root, lp.Path)).ConfigureAwait(false);
                    break;
                case CommandType.FileRead:
                    var rp = Params<FileReadParams>(cmd);
                    var chunk = _files.Value.Read(rp.Root, rp.Path, rp.Offset, rp.Length);
                    // Never a hidden transfer: the person at the PC is told when a download starts.
                    if (rp.Offset == 0)
                        notifier.Notify("PC Link", Pt
                            ? $"O celular do dono está baixando “{Path.GetFileName(rp.Path)}” deste PC."
                            : $"The owner's phone is downloading “{Path.GetFileName(rp.Path)}” from this PC.");
                    if (chunk.Data.Length > 0) await screenshots.UploadFileChunkAsync(cmd.Id, chunk.Data, ct).ConfigureAwait(false);
                    await Succeed(cmd, send, new FileReadResult(chunk.Size, chunk.Data.Length, chunk.Modified, chunk.Eof, LocalFiles.Sha256Hex(chunk.Data))).ConfigureAwait(false);
                    break;
                case CommandType.FileWrite:
                    var wp = Params<FileWriteParams>(cmd);
                    byte[] data = await screenshots.DownloadFileChunkAsync(cmd.Id, ct).ConfigureAwait(false);
                    if (data.Length != wp.Length) throw new CommandFailedException(ErrorCodes.ValidationFailed, "Chunk length does not match.");
                    if (wp.Offset == 0 && !wp.Last)
                        notifier.Notify("PC Link", Pt
                            ? $"O celular do dono está enviando “{wp.Name}” para Downloads\\PC Link."
                            : $"The owner's phone is sending “{wp.Name}” to Downloads\\PC Link.");
                    var written = _files.Value.Write(wp.UploadId, wp.Name, wp.Offset, data, wp.Last, wp.Sha256, wp.Dir);
                    if (written.SavedAs is not null)
                    {
                        notifier.Notify("PC Link", Pt
                            ? $"“{written.SavedAs}” chegou do celular do dono em Downloads\\PC Link."
                            : $"“{written.SavedAs}” arrived from the owner's phone in Downloads\\PC Link.");
                        log.LogInformation("Saved a file from the owner's phone ({Bytes} bytes)", written.Written);
                    }
                    await Succeed(cmd, send, written).ConfigureAwait(false);
                    break;
            }
        }
        catch (CommandFailedException ex)

        {
            log.LogWarning("{Type} failed: {Code} {Message}", type, ex.Code, ex.Message);
            await Fail(cmd, send, $"{ex.Code}: {ex.Message}").ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            log.LogWarning("{Type} failed: {Message}", type, ex.Message);
            await Fail(cmd, send, ex.Message).ConfigureAwait(false);
        }
    }

    private static bool IsFollowUpChunk(CommandType type, CommandDto cmd) =>
        type is CommandType.FileRead or CommandType.FileWrite && cmd.Params.ValueKind == JsonValueKind.Object &&
        cmd.Params.TryGetProperty("offset", out var o) && o.TryGetInt64(out long off) && off > 0;

    private static bool Pt => System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";

    private static T Params<T>(CommandDto cmd) =>
        cmd.Params.Deserialize<T>(PcLinkJson.Options) ?? throw new CommandFailedException(ErrorCodes.ValidationFailed, "Missing params.");

    private static (string Title, string Text) ScreenshotNotice() =>
        System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt"
            ? ("PC Link", "Uma captura da tela foi enviada para o celular do dono.")
            : ("PC Link", "A screenshot of this screen was sent to the owner's phone.");

    /// <summary>The issuing user's permissions as last sent by the backend; an empty set when unknown.</summary>
    private IReadOnlySet<Permission> Granted(string? userId)
    {
        var snapshot = userId is null ? null : config.Current.Permissions.FirstOrDefault(p => p.UserId == userId);
        return snapshot is null ? new HashSet<Permission>() : snapshot.Permissions.ToHashSet();
    }

    private static int DelaySeconds(CommandDto cmd) =>
        cmd.Params.ValueKind == System.Text.Json.JsonValueKind.Object &&
        cmd.Params.TryGetProperty("delaySeconds", out var d) && d.TryGetInt32(out int s) ? s : 0;

    private static string Notice(bool restart)
    {
        bool pt = System.Globalization.CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";
        return (restart, pt) switch
        {
            (true, true) => "O PC Link vai reiniciar este PC a pedido do celular do dono. Salve o seu trabalho.",
            (false, true) => "O PC Link vai desligar este PC a pedido do celular do dono. Salve o seu trabalho.",
            (true, false) => "PC Link will restart this PC at the owner's phone's request. Save your work.",
            _ => "PC Link will shut down this PC at the owner's phone's request. Save your work.",
        };
    }

    private static Task Succeed(CommandDto cmd, Func<CommandUpdatePayload, Task> send, object? result = null) =>
        send(new CommandUpdatePayload { CommandId = cmd.Id, Status = CommandStatus.Succeeded, Result = PcLinkJson.ToElement(result ?? new EmptyResult()) });

    private static Task Fail(CommandDto cmd, Func<CommandUpdatePayload, Task> send, string error) =>
        send(new CommandUpdatePayload { CommandId = cmd.Id, Status = CommandStatus.Failed, Error = error });
}

/// <summary>Win32 power actions for the signed-in user's session (the agent runs as that user).</summary>
public sealed partial class WindowsPowerActions : IPowerActions
{
    public void Lock()
    {
        if (!Environment.UserInteractive) throw new InvalidOperationException("No interactive session to lock.");
        if (!LockWorkStation()) throw new Win32Exception(Marshal.GetLastWin32Error());
    }

    public void Sleep()
    {
        EnableShutdownPrivilege();
        if (!SetSuspendState(false, false, false)) throw new Win32Exception(Marshal.GetLastWin32Error());
    }

    public void Shutdown(bool restart, int graceSeconds, string message)
    {
        EnableShutdownPrivilege();
        uint flags = ShutdownFlags(restart, FastStartupEnabled());
        uint reason = ShtdnReasonMajorOther | ShtdnReasonMinorOther | ShtdnReasonFlagPlanned;
        uint err = InitiateShutdownW(null, message, (uint)graceSeconds, flags, reason);
        if (err != 0) throw new Win32Exception((int)err);
    }

    /// <summary>
    /// Flags for InitiateShutdown. No SHUTDOWN_FORCE_*: apps with unsaved work can still ask the person at the PC.
    /// A shutdown uses fast startup (SHUTDOWN_HYBRID) when Windows has it on, the same as Start → Shut down (0.9.8):
    /// the full shutdown used before went through every driver and hung on a PC where the Start menu worked.
    /// A restart is always a full one, as in Windows.
    /// </summary>
    public static uint ShutdownFlags(bool restart, bool fastStartup) =>
        (restart ? ShutdownRestart | ShutdownRestartApps : ShutdownPowerOff | (fastStartup ? ShutdownHybrid : 0)) | ShutdownGraceOverride;

    private static bool FastStartupEnabled()
    {
        try
        {
            using var key = Microsoft.Win32.Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Control\Session Manager\Power");
            return key?.GetValue("HiberbootEnabled") is int v && v == 1;
        }
        catch (Exception) { return false; }
    }

    private static void EnableShutdownPrivilege()
    {
        if (!OpenProcessToken(GetCurrentProcess(), TokenAdjustPrivileges | TokenQuery, out var token))
            throw new Win32Exception(Marshal.GetLastWin32Error());
        try
        {
            if (!LookupPrivilegeValueW(null, "SeShutdownPrivilege", out long luid)) throw new Win32Exception(Marshal.GetLastWin32Error());
            var tp = new TokenPrivileges { PrivilegeCount = 1, Luid = luid, Attributes = SePrivilegeEnabled };
            if (!AdjustTokenPrivileges(token, false, ref tp, 0, IntPtr.Zero, IntPtr.Zero) || Marshal.GetLastWin32Error() != 0)
                throw new Win32Exception(Marshal.GetLastWin32Error());
        }
        finally { CloseHandle(token); }
    }

    private const uint ShutdownRestart = 0x00000004, ShutdownPowerOff = 0x00000008, ShutdownGraceOverride = 0x00000020,
        ShutdownRestartApps = 0x00000080, ShutdownHybrid = 0x00000200;
    private const uint ShtdnReasonMajorOther = 0x00000000, ShtdnReasonMinorOther = 0x00000000, ShtdnReasonFlagPlanned = 0x80000000;
    private const uint TokenAdjustPrivileges = 0x0020, TokenQuery = 0x0008, SePrivilegeEnabled = 0x00000002;

    [StructLayout(LayoutKind.Sequential, Pack = 4)]
    private struct TokenPrivileges
    {
        public uint PrivilegeCount;
        public long Luid;
        public uint Attributes;
    }

    [LibraryImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool LockWorkStation();

    [LibraryImport("powrprof.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool SetSuspendState([MarshalAs(UnmanagedType.Bool)] bool hibernate,
        [MarshalAs(UnmanagedType.Bool)] bool forceCritical, [MarshalAs(UnmanagedType.Bool)] bool disableWakeEvent);

    [LibraryImport("advapi32.dll", StringMarshalling = StringMarshalling.Utf16)]
    private static partial uint InitiateShutdownW(string? machineName, string? message, uint gracePeriod, uint flags, uint reason);

    [LibraryImport("advapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool OpenProcessToken(IntPtr process, uint access, out IntPtr token);

    [LibraryImport("advapi32.dll", SetLastError = true, StringMarshalling = StringMarshalling.Utf16)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool LookupPrivilegeValueW(string? systemName, string name, out long luid);

    [LibraryImport("advapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool AdjustTokenPrivileges(IntPtr token, [MarshalAs(UnmanagedType.Bool)] bool disableAll,
        ref TokenPrivileges newState, uint bufferLength, IntPtr previousState, IntPtr returnLength);

    [LibraryImport("kernel32.dll")]
    private static partial IntPtr GetCurrentProcess();

    [LibraryImport("kernel32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool CloseHandle(IntPtr handle);
}
