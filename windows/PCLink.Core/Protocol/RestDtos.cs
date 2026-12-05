using System.Text.Json.Serialization;

namespace PCLink.Core.Protocol;

public sealed record DeviceInfoDto(string Hostname, string OsVersion, string? Manufacturer, string? Model, string AgentVersion);

public sealed record PairingCodeRequest(string PublicKey, DeviceInfoDto DeviceInfo);

public sealed record PairingCodeResponse(string PairingId, string Code, string PollSecret, DateTimeOffset ExpiresAt, string Fingerprint);

public sealed record PairingStatusResponse(PairingStatus Status, string? DeviceId);

public sealed record DeviceChallengeRequest(string DeviceId);

public sealed record DeviceChallengeResponse(string Challenge, DateTimeOffset ExpiresAt);

public sealed record DeviceTokenRequest(string DeviceId, string Challenge, string Signature);

public sealed record DeviceTokenResponse(string AccessToken, DateTimeOffset ExpiresAt);

public sealed record WsTicketResponse(string Ticket, DateTimeOffset ExpiresAt);

/// <summary><c>POST /agent/link-code</c> (personal servers): a single-use code for an already paired PC.</summary>
public sealed record LinkCodeResponse(string Code, DateTimeOffset ExpiresAt);

/// <summary>One of the owner's signed-in apps (GET /agent/owner-sessions).</summary>
public sealed record OwnerSessionDto(string DeviceName, string Platform, DateTimeOffset SignedInAt, DateTimeOffset LastActiveAt,
    bool Online, bool Watching);

public sealed record OwnerSessionsResponse(IReadOnlyList<OwnerSessionDto> Sessions);

/// <summary>RFC 9457 problem details as emitted by the backend.</summary>
public sealed class ProblemDetailsDto
{
    public string? Type { get; set; }
    public string? Title { get; set; }
    public int? Status { get; set; }
    public string? Code { get; set; }
    public string? Detail { get; set; }
    [JsonPropertyName("errors")] public Dictionary<string, string>? Errors { get; set; }
}

public static class ErrorCodes
{
    public const string ValidationFailed = "VALIDATION_FAILED";
    public const string Unauthorized = "UNAUTHORIZED";
    public const string Forbidden = "FORBIDDEN";
    public const string NotFound = "NOT_FOUND";
    public const string Conflict = "CONFLICT";
    public const string RateLimited = "RATE_LIMITED";
    public const string TokenExpired = "TOKEN_EXPIRED";
    public const string PermissionDenied = "PERMISSION_DENIED";
    public const string ReplayDetected = "REPLAY_DETECTED";
    public const string DeviceOffline = "DEVICE_OFFLINE";
    public const string Internal = "INTERNAL";
}
