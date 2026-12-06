using System.Text.Json;
using System.Text.Json.Serialization;

namespace PCLink.Core.Protocol;

/// <summary>CommandDto as delivered by <c>command.execute</c>.</summary>
public sealed class CommandDto
{
    public string Id { get; set; } = "";
    public string? DeviceId { get; set; }
    /// <summary>The user who issued it (added 2026-12-05); the agent checks that user's permission snapshot.</summary>
    public string? UserId { get; set; }
    /// <summary>Raw type string; parsed through the allow-list by the validator (unknown types are rejected, not crashed on).</summary>
    public string Type { get; set; } = "";
    public JsonElement Params { get; set; }
    public CommandStatus? Status { get; set; }
    public DateTimeOffset? CreatedAt { get; set; }
    public DateTimeOffset? ExpiresAt { get; set; }
}

public sealed class CommandUpdatePayload
{
    public string CommandId { get; set; } = "";
    public CommandStatus Status { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public JsonElement? Result { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Error { get; set; }
}

// ---- params ----
public sealed record PowerDelayParams(int? DelaySeconds);
public sealed record WakeOnLanParams(string? RelayDeviceId, List<string>? MacAddresses, string? MacAddress);
public sealed record ProcessKillParams(int Pid, string Name);
public sealed record AppLaunchParams(string AppId);
public sealed record MediaKeyParams(MediaKey Key);
public sealed record MediaSetVolumeParams(int Level);
public sealed record ScreenshotParams(int MonitorIndex);
/// <summary>CLIPBOARD_SET (0.9.4): text for this PC's clipboard, 1..10000 characters.</summary>
public sealed record ClipboardSetParams(string? Text = null, string? ImageFile = null);
/// <summary>CLIPBOARD_GET (0.10.1): <c>image: true</c> also saves a copied picture as PNG in Downloads\PC Link.</summary>
public sealed record ClipboardGetParams(bool? Image = null);
/// <summary>CLIPBOARD_GET (0.9.4): the text itself is uploaded, never put in the result.</summary>
public sealed record ClipboardGetResult(int Length, bool Truncated,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? ImageFile = null);
/// <summary>FILE_* (0.9.5, PROTOCOL.md: Files). Paths are relative to one of the user's folders.</summary>
public sealed record FileListParams(string Root, string Path);
public sealed record FileReadParams(string Root, string Path, long Offset, int Length);
/// <summary>FILE_WRITE as the PC gets it: the server replaced the phone's chunk id with the chunk's length.</summary>
public sealed record FileWriteParams(string UploadId, string Name, long Offset, int Length, bool Last, string? Sha256 = null, string? Dir = null);
public sealed record FileEntryDto(string Name, bool Dir, long? Size, DateTimeOffset Modified);
public sealed record FileListResult(List<FileEntryDto> Entries, bool Truncated);
public sealed record FileReadResult(long Size, int Length, DateTimeOffset Modified, bool Eof,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Sha256 = null);
public sealed record FileWriteResult(long Written, [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? SavedAs);

// ---- results ----
public sealed record EmptyResult;
public sealed record WakeOnLanResult(bool Sent);
public sealed record ProcessInfoDto(int Pid, string Name, double? CpuPercent, long? MemoryBytes, string Status, bool Protected);
public sealed record ProcessListResult(List<ProcessInfoDto> Processes,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingDefault)] bool Truncated = false);
public sealed record AppInfoDto(string AppId, string Name);
public sealed record AppListResult(List<AppInfoDto> Apps);
public sealed record AppLaunchResult(int? Pid);
public sealed record MediaInfoResult(string? Title, string? Artist, string? App, bool Playing, int? Volume, bool? Muted, List<string> OutputDevices);
public sealed record ScreenshotResult(string Mime, string DataBase64, int Width, int Height);
/// <summary>SCREENSHOT result since 0.4.0: the image itself goes through PUT /agent/commands/{id}/screenshot.</summary>
public sealed record ScreenshotInfoResult(string Mime, int Width, int Height);
public sealed record MonitorDto(int Index, string Name, int Width, int Height, bool Primary);
public sealed record MonitorListResult(List<MonitorDto> Monitors);
