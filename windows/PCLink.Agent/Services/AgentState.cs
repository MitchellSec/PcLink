using System.Collections.Concurrent;
using PCLink.Core.Ipc;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

public static class ConnectionStates
{
    public const string NotPaired = "NOT_PAIRED", Pairing = "PAIRING", Connecting = "CONNECTING", Connected = "CONNECTED",
        Disconnected = "DISCONNECTED", Error = "ERROR";
}

/// <summary>Runtime state shared between the backend connection, the Desktop IPC server and the telemetry loop.</summary>
public sealed class AgentState
{
    public volatile string ConnectionState = ConnectionStates.Disconnected;
    public volatile string? LastError;
    public volatile PairingInfoDto? Pairing;
    public volatile TelemetrySample? LatestSample;
    public volatile bool SensorsAvailable;
    public string? Fingerprint { get; set; }
    public ConcurrentDictionary<string, ActiveSessionDto> Sessions { get; } = new();

    public void SetError(string? error) { LastError = error; }
}
