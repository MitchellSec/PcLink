using System.Text.Json;
using System.Text.Json.Serialization;

namespace PCLink.Core.Protocol;

/// <summary>WebSocket envelope (PROTOCOL.md §2). Max message 64 KiB.</summary>
public sealed class WsEnvelope
{
    public const int MaxMessageBytes = 64 * 1024;

    public int V { get; set; } = 1;
    public string Id { get; set; } = Guid.NewGuid().ToString();
    public string Type { get; set; } = "";
    public DateTimeOffset Ts { get; set; } = DateTimeOffset.UtcNow;
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? SessionId { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? DeviceId { get; set; }
    public JsonElement Payload { get; set; }

    public static WsEnvelope Create<T>(string type, T payload, string? deviceId = null, string? sessionId = null) => new()
    {
        Type = type,
        Payload = PcLinkJson.ToElement(payload),
        DeviceId = deviceId,
        SessionId = sessionId,
        Ts = DateTimeOffset.UtcNow,
    };

    public T? PayloadAs<T>() => Payload.ValueKind is JsonValueKind.Undefined or JsonValueKind.Null ? default : PcLinkJson.Deserialize<T>(Payload);
}

public static class WsTypes
{
    public const string Hello = "hello";
    public const string Error = "error";
    public const string DeviceStatus = "device.status";
    public const string DeviceRevoked = "device.revoked";
    public const string DevicePermissions = "device.permissions";
    public const string DeviceLinkCodeUsed = "device.linkCodeUsed";
    public const string DeviceState = "device.state";
    public const string TelemetrySubscribe = "telemetry.subscribe";
    public const string TelemetryUnsubscribe = "telemetry.unsubscribe";
    public const string TelemetrySample = "telemetry.sample";
    public const string SessionRequest = "session.request";
    public const string SessionAccept = "session.accept";
    public const string SessionReject = "session.reject";
    public const string SessionAccepted = "session.accepted";
    public const string SessionRejected = "session.rejected";
    public const string SessionEnded = "session.ended";
    public const string SessionEnd = "session.end";
    public const string SessionInput = "session.input";
    public const string SessionQuality = "session.quality";
    public const string SignalOffer = "signal.offer";
    public const string SignalAnswer = "signal.answer";
    public const string SignalIce = "signal.ice";
    public const string CommandExecute = "command.execute";
    public const string CommandUpdate = "command.update";
    public const string PhoneScreenStarted = "phone.screen.started";
    public const string PhoneScreenEnded = "phone.screen.ended";
}

public sealed record HelloPayload(int ProtocolVersion, string Principal, DateTimeOffset? ServerTime);
public sealed record ErrorPayload(string Code, string? Message, string? RefId);
public sealed record DevicePermissionsPayload(string UserId, List<Permission> Permissions, bool UnattendedAccess);
/// <summary><c>device.state</c> (0.5.0): whether the person at the PC paused remote access from the tray. 0.9.9: lock
/// screen, LAN addresses and Tailscale (null = not known).</summary>
public sealed record DeviceStatePayload(bool Paused, bool? Locked = null, IReadOnlyList<string>? Addresses = null,
    TailscaleState? Tailscale = null);

/// <summary>The PC's Tailscale (0.9.9): RUNNING, STOPPED, NEEDS_LOGIN or NOT_INSTALLED.</summary>
public sealed record TailscaleState(string State, string? Ip = null, string? Account = null, string? Tailnet = null);
public sealed record TelemetrySubscriptionPayload(string? DeviceId);
public sealed record IceServerDto(List<string> Urls, string? Username, string? Credential);
public sealed record SessionRequestPayload(string SessionId, string? UserId, SessionKind Kind, ConnectionMethod ConnectionMethod,
    List<Permission>? Permissions, List<IceServerDto>? IceServers, int? MonitorIndex = null, List<string>? Video = null, List<string>? Audio = null);
public sealed record SessionDecisionPayload(string SessionId, [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Reason,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Video = null,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Audio = null);
public sealed record SessionEndPayload(string SessionId, string? Reason);
/// <summary>Mouse / keyboard from the phone for a RELAY session (PROTOCOL.md: Live screen view → Control, 0.7.0).</summary>
/// <summary><c>session.quality</c> (0.8.0): AUTO, SHARP or FAST for a RELAY live screen.</summary>
public sealed record SessionQualityPayload(string SessionId, string Quality);
/// <summary><c>phone.screen.started</c> (0.11.0): the owner's phone shows its screen on this PC.</summary>
public sealed record PhoneScreenStartedPayload(string SessionId, string PhoneName);

public sealed record SessionInputPayload(string SessionId, string T, double? X = null, double? Y = null, string? Button = null,
    bool? Down = null, bool? Double = null, int? Dy = null, string? Key = null, List<string>? Mods = null, string? Text = null);
