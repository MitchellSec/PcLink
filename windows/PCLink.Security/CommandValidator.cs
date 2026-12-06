using System.Text.Json;
using System.Text.RegularExpressions;
using PCLink.Core.Protocol;

namespace PCLink.Security;

public sealed record CommandValidation(bool Ok, CommandType? Type, string? ErrorCode, string? Error)
{
    public static CommandValidation Success(CommandType t) => new(true, t, null, null);
    public static CommandValidation Fail(string code, string message, CommandType? t = null) => new(false, t, code, message);
}

/// <summary>
/// Agent-side re-validation of a <c>command.execute</c>: type allow-list, strict params schema, 60 s expiry,
/// replay cache by command id, and (optionally) the locally known permission snapshot.
/// </summary>
public sealed partial class CommandValidator
{
    public static readonly TimeSpan MaxAge = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan ClockSkew = TimeSpan.FromSeconds(30);
    private readonly ReplayCache _replay = new(TimeSpan.FromMinutes(10));

    private static readonly Dictionary<CommandType, string[]> AllowedParams = new()
    {
        [CommandType.PowerShutdown] = ["delaySeconds"],
        [CommandType.PowerRestart] = ["delaySeconds"],
        [CommandType.PowerSleep] = [],
        [CommandType.PowerLock] = [],
        // macAddresses/macAddress are filled in by the backend when it routes the command to the relay PC.
        [CommandType.WakeOnLan] = ["relayDeviceId", "macAddresses", "macAddress"],
        [CommandType.ProcessList] = [],
        [CommandType.ProcessKill] = ["pid", "name"],
        [CommandType.AppList] = [],
        [CommandType.AppLaunch] = ["appId"],
        [CommandType.MediaKey] = ["key"],
        [CommandType.MediaSetVolume] = ["level"],
        [CommandType.MediaInfo] = [],
        [CommandType.Screenshot] = ["monitorIndex"],
        [CommandType.MonitorList] = [],
        [CommandType.ClipboardSet] = ["text", "imageFile"],
        [CommandType.ClipboardGet] = ["image"],
        [CommandType.FileList] = ["root", "path"],
        [CommandType.FileRead] = ["root", "path", "offset", "length"],
        [CommandType.FileWrite] = ["uploadId", "name", "offset", "length", "last", "sha256", "dir"],
    };

    /// <summary>Longest text a phone may put on this PC's clipboard (same limit as the backend).</summary>
    public const int MaxClipboardSetChars = 10_000;
    /// <summary>Largest file chunk in either direction (PROTOCOL.md: Files, 0.9.5).</summary>
    public const int MaxFileChunkBytes = 4 * 1024 * 1024;
    public static readonly HashSet<string> FileRoots = ["DESKTOP", "DOCUMENTS", "DOWNLOADS", "PICTURES", "MUSIC", "VIDEOS"];

    /// <summary>Relative, at most 1024 chars, no "..", ".", colon, leading separator or control characters.</summary>
    public static bool IsSafeRelativePath(string p) =>
        p.Length <= 1024 && !p.StartsWith('/') && !p.StartsWith('\\') && !p.Contains(':') && !p.Any(char.IsControl) &&
        !p.Split('/', '\\').Any(s => s is ".." or ".");

    public static bool IsSafeFileName(string n) =>
        n.Length is > 0 and <= 200 && n.Trim().Length > 0 && n.IndexOfAny(['\\', '/', ':', '*', '?', '"', '<', '>', '|']) < 0 &&
        !n.Any(char.IsControl) && n is not ("." or "..") && !n.EndsWith('.') && !n.EndsWith(' ') && !ReservedNameRegex().IsMatch(n);

    [GeneratedRegex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?$", RegexOptions.IgnoreCase)]
    private static partial Regex ReservedNameRegex();

    public static bool TryParseType(string? raw, out CommandType type)
    {
        type = default;
        if (string.IsNullOrEmpty(raw)) return false;
        try { type = JsonSerializer.Deserialize<CommandType>(JsonSerializer.Serialize(raw), PcLinkJson.Options); return true; }
        catch (JsonException) { return false; }
    }

    /// <param name="grantedPermissions">Locally known permissions, or null when the backend has not sent a snapshot.</param>
    public CommandValidation Validate(CommandDto cmd, DateTimeOffset now, IReadOnlySet<Permission>? grantedPermissions = null)
    {
        if (!Guid.TryParse(cmd.Id, out _)) return CommandValidation.Fail(ErrorCodes.ValidationFailed, "Command id must be a UUID.");
        if (!TryParseType(cmd.Type, out var type)) return CommandValidation.Fail(ErrorCodes.ValidationFailed, $"Unknown command type '{Truncate(cmd.Type)}'.");

        if (cmd.CreatedAt is null && cmd.ExpiresAt is null) return CommandValidation.Fail(ErrorCodes.ValidationFailed, "Command has no timestamps.", type);
        if (cmd.ExpiresAt is { } exp && now > exp) return CommandValidation.Fail("EXPIRED", "Command expired.", type);
        if (cmd.CreatedAt is { } created)
        {
            if (now - created > MaxAge) return CommandValidation.Fail("EXPIRED", "Command older than 60 s.", type);
            if (created - now > ClockSkew) return CommandValidation.Fail(ErrorCodes.ValidationFailed, "Command timestamp is in the future.", type);
        }
        if (cmd.ExpiresAt is { } e2 && e2 - now > MaxAge + ClockSkew) return CommandValidation.Fail(ErrorCodes.ValidationFailed, "Command expiry exceeds 60 s.", type);

        var paramError = ValidateParams(type, cmd.Params);
        if (paramError is not null) return CommandValidation.Fail(ErrorCodes.ValidationFailed, paramError, type);

        if (grantedPermissions is not null && !grantedPermissions.Contains(CommandPermissions.Required(type)))
            return CommandValidation.Fail(ErrorCodes.PermissionDenied, $"Permission {CommandPermissions.Required(type)} not granted.", type);
        // 0.10.1: clipboard pictures travel as files in Downloads\PC Link, so they also need FILES.
        if (grantedPermissions is not null && NeedsFiles(type, cmd.Params) && !grantedPermissions.Contains(Permission.Files))
            return CommandValidation.Fail(ErrorCodes.PermissionDenied, "Permission Files not granted.", type);

        // Replay check last so a rejected-but-valid id can't be used to poison the cache.
        if (!_replay.TryAdd(cmd.Id, now)) return CommandValidation.Fail(ErrorCodes.ReplayDetected, "Command id already processed.", type);
        return CommandValidation.Success(type);
    }

    public static string? ValidateParams(CommandType type, JsonElement p)
    {
        if (p.ValueKind is JsonValueKind.Undefined or JsonValueKind.Null)
            p = JsonDocument.Parse("{}").RootElement;
        if (p.ValueKind != JsonValueKind.Object) return "params must be an object.";
        var allowed = AllowedParams[type];
        foreach (var prop in p.EnumerateObject())
            if (!allowed.Contains(prop.Name)) return $"Unexpected parameter '{Truncate(prop.Name)}'.";

        switch (type)
        {
            case CommandType.PowerShutdown or CommandType.PowerRestart:
                if (p.TryGetProperty("delaySeconds", out var d) && d.ValueKind != JsonValueKind.Null && !IsIntInRange(d, 0, 600))
                    return "delaySeconds must be an integer 0..600.";
                break;
            case CommandType.WakeOnLan:
                if (p.TryGetProperty("relayDeviceId", out var r) && r.ValueKind != JsonValueKind.Null &&
                    (r.ValueKind != JsonValueKind.String || !Guid.TryParse(r.GetString(), out _)))
                    return "relayDeviceId must be a UUID.";
                var macs = new List<string>();
                if (p.TryGetProperty("macAddress", out var m) && m.ValueKind != JsonValueKind.Null)
                {
                    if (m.ValueKind != JsonValueKind.String) return "macAddress must be a string.";
                    macs.Add(m.GetString()!);
                }
                if (p.TryGetProperty("macAddresses", out var ms) && ms.ValueKind != JsonValueKind.Null)
                {
                    if (ms.ValueKind != JsonValueKind.Array || ms.GetArrayLength() > 16) return "macAddresses must be an array (max 16).";
                    foreach (var x in ms.EnumerateArray())
                    {
                        if (x.ValueKind != JsonValueKind.String) return "macAddresses must contain strings.";
                        macs.Add(x.GetString()!);
                    }
                }
                if (macs.Any(x => !MacRegex().IsMatch(x))) return "Invalid MAC address.";
                break;
            case CommandType.ProcessKill:
                if (!p.TryGetProperty("pid", out var pid) || !IsIntInRange(pid, 1, int.MaxValue)) return "pid must be a positive integer.";
                if (!p.TryGetProperty("name", out var n) || n.ValueKind != JsonValueKind.String ||
                    string.IsNullOrWhiteSpace(n.GetString()) || n.GetString()!.Length > 260)
                    return "name is required (max 260 chars).";
                break;
            case CommandType.AppLaunch:
                if (!p.TryGetProperty("appId", out var a) || a.ValueKind != JsonValueKind.String || !AppIdRegex().IsMatch(a.GetString()!))
                    return "appId is invalid.";
                break;
            case CommandType.MediaKey:
                if (!p.TryGetProperty("key", out var k) || k.ValueKind != JsonValueKind.String) return "key is required.";
                try { JsonSerializer.Deserialize<MediaKey>(k.GetRawText(), PcLinkJson.Options); }
                catch (JsonException) { return "key is not a supported media key."; }
                break;
            case CommandType.MediaSetVolume:
                if (!p.TryGetProperty("level", out var l) || !IsIntInRange(l, 0, 100)) return "level must be an integer 0..100.";
                break;
            case CommandType.ClipboardSet:
                if (p.TryGetProperty("imageFile", out var img))
                {
                    // 0.10.1: a picture the phone just sent to Downloads\PC Link (a plain file name).
                    if (p.TryGetProperty("text", out _)) return "Send text or imageFile, not both.";
                    if (img.ValueKind != JsonValueKind.String || !IsSafeFileName(img.GetString()!) || !IsImageName(img.GetString()!))
                        return "imageFile must be a .png, .jpg, .jpeg, .bmp or .gif file name.";
                    break;
                }
                if (!p.TryGetProperty("text", out var tx) || tx.ValueKind != JsonValueKind.String ||
                    tx.GetString()!.Length is 0 or > MaxClipboardSetChars)
                    return "text is required (1..10000 chars).";
                break;
            case CommandType.ClipboardGet:
                if (p.TryGetProperty("image", out var wants) && wants.ValueKind is not (JsonValueKind.True or JsonValueKind.False))
                    return "image must be true or false.";
                break;
            case CommandType.FileList or CommandType.FileRead:
                if (!p.TryGetProperty("root", out var root) || root.ValueKind != JsonValueKind.String || !FileRoots.Contains(root.GetString()!))
                    return "root is not an allowed folder.";
                if (!p.TryGetProperty("path", out var path) || path.ValueKind != JsonValueKind.String || !IsSafeRelativePath(path.GetString()!) ||
                    (type == CommandType.FileRead && path.GetString()!.Length == 0))
                    return "path must be a relative path inside the folder.";
                if (type == CommandType.FileRead)
                {
                    if (!p.TryGetProperty("offset", out var off) || !IsIntInRange(off, 0, long.MaxValue)) return "offset must be a non-negative integer.";
                    if (!p.TryGetProperty("length", out var len) || !IsIntInRange(len, 1, MaxFileChunkBytes)) return "length must be 1..4194304.";
                }
                break;
            case CommandType.FileWrite:
                if (!p.TryGetProperty("uploadId", out var up) || up.ValueKind != JsonValueKind.String || !Guid.TryParse(up.GetString(), out _))
                    return "uploadId must be a UUID.";
                if (!p.TryGetProperty("name", out var nm) || nm.ValueKind != JsonValueKind.String || !IsSafeFileName(nm.GetString()!))
                    return "name is not a valid file name.";
                if (!p.TryGetProperty("offset", out var wo) || !IsIntInRange(wo, 0, long.MaxValue)) return "offset must be a non-negative integer.";
                if (!p.TryGetProperty("length", out var wl) || !IsIntInRange(wl, 1, MaxFileChunkBytes)) return "length must be 1..4194304.";
                if (!p.TryGetProperty("last", out var last) || last.ValueKind is not (JsonValueKind.True or JsonValueKind.False)) return "last must be true or false.";
                // 0.10.0: optional SHA-256 of the chunk, re-checked here like every other parameter.
                if (p.TryGetProperty("sha256", out var sh) && (sh.ValueKind != JsonValueKind.String || !IsSha256Hex(sh.GetString()!)))
                    return "sha256 must be 64 lowercase hex characters.";
                // 0.10.1: an optional folder inside Downloads\PC Link.
                if (p.TryGetProperty("dir", out var dir) && (dir.ValueKind != JsonValueKind.String || !IsSafeDir(dir.GetString()!)))
                    return "dir must be 1..8 folder names separated by /.";
                break;
            case CommandType.Screenshot:
                if (!p.TryGetProperty("monitorIndex", out var mi) || !IsIntInRange(mi, 0, 31)) return "monitorIndex must be an integer 0..31.";
                break;
        }
        return null;
    }

    /// <summary>CLIPBOARD_SET with a picture or CLIPBOARD_GET asking for one (0.10.1).</summary>
    public static bool NeedsFiles(CommandType type, JsonElement p) =>
        p.ValueKind == JsonValueKind.Object &&
        ((type == CommandType.ClipboardSet && p.TryGetProperty("imageFile", out _)) ||
         (type == CommandType.ClipboardGet && p.TryGetProperty("image", out var i) && i.ValueKind == JsonValueKind.True));

    public static bool IsImageName(string n) =>
        Path.GetExtension(n).ToLowerInvariant() is ".png" or ".jpg" or ".jpeg" or ".bmp" or ".gif" && n.Length > Path.GetExtension(n).Length;

    /// <summary>1..8 valid names separated by "/", at most 400 characters.</summary>
    public static bool IsSafeDir(string d)
    {
        if (d.Length is 0 or > 400) return false;
        var parts = d.Split('/');
        return parts.Length <= 8 && parts.All(IsSafeFileName);
    }

    private static bool IsSha256Hex(string s) => s.Length == 64 && s.All(c => c is (>= '0' and <= '9') or (>= 'a' and <= 'f'));

    private static bool IsIntInRange(JsonElement e, long min, long max) =>
        e.ValueKind == JsonValueKind.Number && e.TryGetInt64(out var v) && v >= min && v <= max;

    private static string Truncate(string? s) => s is null ? "" : s.Length <= 64 ? s : s[..64];

    [GeneratedRegex("^[0-9A-Fa-f]{2}([-:]?[0-9A-Fa-f]{2}){5}$")]
    private static partial Regex MacRegex();

    [GeneratedRegex("^[A-Za-z0-9_-]{1,128}$")]
    private static partial Regex AppIdRegex();
}
