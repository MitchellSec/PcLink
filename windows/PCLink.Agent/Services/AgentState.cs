using System.Collections.Concurrent;
using PCLink.Core.Ipc;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

public static class ConnectionStates
{
    public const string NotPaired = "NOT_PAIRED", Pairing = "PAIRING", Connecting = "CONNECTING", Connected = "CONNECTED",
        Disconnected = "DISCONNECTED", Error = "ERROR";
}

/// <param name="Code">8-symbol pairing or link code (no address); <paramref name="Paired"/> tells which one.</param>
public sealed record CurrentCode(string Code, DateTimeOffset ExpiresAt, string Fingerprint, bool Paired);

/// <summary>Runtime state shared between the backend connection, the Desktop IPC server and the telemetry loop.</summary>
public sealed class AgentState
{
    public volatile string ConnectionState = ConnectionStates.Disconnected;
    public volatile string? LastError;
    public volatile PairingInfoDto? Pairing;
    public volatile TelemetrySample? LatestSample;
    public volatile bool SensorsAvailable;
    public string? Fingerprint { get; set; }
    /// <summary>The code currently offered to the phone (pairing or link code), shown on the local PC Link page.</summary>
    public volatile CurrentCode? Code;
    /// <summary>The owner's signed-in phones (null until the backend answered), shown on the PC Link page.</summary>
    public volatile IReadOnlyList<OwnerSessionDto>? Phones;
    public ConcurrentDictionary<string, ActiveSessionDto> Sessions { get; } = new();

    public void SetError(string? error) { LastError = error; }
}
