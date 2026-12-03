using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using PCLink.Core.Protocol;

namespace PCLink.Core.Ipc;

/// <summary>
/// Generic IPC message. Requests carry <see cref="Op"/>, responses carry <see cref="Ok"/> and the request <see cref="Id"/>.
/// The first frame on the SessionHost pipe must be <c>{"t":"auth","token":"..."}</c>.
/// </summary>
public sealed class IpcMessage
{
    [JsonPropertyName("t")] public string T { get; set; } = "";
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Id { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Op { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Token { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public bool? Ok { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Error { get; set; }
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public JsonElement? Payload { get; set; }

    public static IpcMessage Request(string op, object? payload = null) => new()
    {
        T = IpcTypes.Request, Id = Guid.NewGuid().ToString("N"), Op = op,
        Payload = payload is null ? null : PcLinkJson.ToElement(payload),
    };

    public static IpcMessage Response(string? id, object? payload) => new()
    {
        T = IpcTypes.Response, Id = id, Ok = true, Payload = payload is null ? null : PcLinkJson.ToElement(payload),
    };

    public static IpcMessage Failure(string? id, string error) => new() { T = IpcTypes.Response, Id = id, Ok = false, Error = error };

    public T? PayloadAs<T>() => Payload is { } p && p.ValueKind != JsonValueKind.Null ? PcLinkJson.Deserialize<T>(p) : default;
}

public static class IpcTypes
{
    public const string Auth = "auth";
    public const string AuthOk = "auth.ok";
    public const string Request = "req";
    public const string Response = "res";
}

public static class IpcChannel
{
    public static async Task SendAsync(Stream s, IpcMessage m, CancellationToken ct = default) =>
        await IpcFraming.WriteFrameAsync(s, PcLinkJson.SerializeToUtf8(m), ct).ConfigureAwait(false);

    public static async Task<IpcMessage?> ReceiveAsync(Stream s, CancellationToken ct = default)
    {
        var frame = await IpcFraming.ReadFrameAsync(s, ct).ConfigureAwait(false);
        if (frame is null) return null;
        try { return PcLinkJson.Deserialize<IpcMessage>(frame) ?? throw new IpcFrameException("Empty IPC message."); }
        catch (JsonException ex) { throw new IpcFrameException("Malformed IPC JSON: " + ex.Message); }
    }

    /// <summary>Constant-time token comparison for the per-launch SessionHost token.</summary>
    public static bool TokensEqual(string? expected, string? presented)
    {
        if (expected is null || presented is null) return false;
        return CryptographicOperations.FixedTimeEquals(
            SHA256.HashData(Encoding.UTF8.GetBytes(expected)), SHA256.HashData(Encoding.UTF8.GetBytes(presented)));
    }
}

/// <summary>Operation names exchanged on the agent pipes.</summary>
public static class IpcOps
{
    // Agent -> SessionHost
    public const string Lock = "lock";
    public const string MediaKey = "media.key";
    public const string MediaSetVolume = "media.setVolume";
    public const string MediaInfo = "media.info";
    public const string AppList = "app.list";
    public const string AppLaunch = "app.launch";
    public const string Screenshot = "screenshot";
    public const string MonitorList = "monitor.list";
    public const string Ping = "ping";

    // Desktop -> Agent
    public const string StatusGet = "status.get";
    public const string PairingGet = "pairing.get";
    public const string TelemetryGet = "telemetry.get";
    public const string PolicySet = "policy.set";
    public const string SessionsEnd = "sessions.end";
}

public sealed record ScreenshotIpcRequest(int MonitorIndex, int MaxBytes);

public sealed record AgentStatusDto(
    string AgentVersion,
    string? BackendUrl,
    bool Paired,
    string? DeviceId,
    string? Fingerprint,
    string ConnectionState,
    string? LastError,
    bool RemoteAccessPaused,
    bool AllowUnattended,
    bool TelemetryViewersActive,
    bool SensorsAvailable,
    bool SessionHostRunning,
    List<ActiveSessionDto> ActiveSessions,
    List<DevicePermissionsPayload> Permissions);

public sealed record ActiveSessionDto(string SessionId, string? UserId, string Kind, DateTimeOffset StartedAt);

public sealed record PairingInfoDto(string Code, string Fingerprint, string QrPayload, DateTimeOffset ExpiresAt);

public sealed record PolicySetRequest(bool? RemoteAccessPaused, bool? AllowUnattended);

public sealed record SessionsEndRequest(string? SessionId);
