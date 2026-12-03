using PCLink.Core.Protocol;

namespace PCLink.Core.Config;

/// <summary>Agent configuration persisted in %ProgramData%\PCLink\agent.json. Contains no secrets.</summary>
public sealed class AgentConfig
{
    public string BackendUrl { get; set; } = "http://localhost:8080";
    /// <summary>Set once pairing is confirmed; null = not paired.</summary>
    public string? DeviceId { get; set; }
    /// <summary>Local owner policy: when true every session and command is refused.</summary>
    public bool RemoteAccessPaused { get; set; }
    /// <summary>Local owner policy: allow sessions without someone at the PC (also requires backend unattendedAccess).</summary>
    public bool AllowUnattended { get; set; } = true;
    public int TelemetryActiveIntervalSeconds { get; set; } = 2;
    public int TelemetryIdleIntervalSeconds { get; set; } = 60;
    /// <summary>LibreHardwareMonitor sensors (temperatures/clocks). Needs elevation; may load a kernel driver.</summary>
    public bool HardwareSensorsEnabled { get; set; } = true;
    /// <summary>Last permission snapshot pushed by the backend (device.permissions), re-checked locally.</summary>
    public List<DevicePermissionsPayload> Permissions { get; set; } = [];
}

public static class PcLinkPaths
{
    public static string DataDirectory =>
        Environment.GetEnvironmentVariable("PCLINK_DATA_DIR") is { Length: > 0 } d
            ? d
            : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "PCLink");

    public static string ConfigFile => Path.Combine(DataDirectory, "agent.json");
    public static string DeviceKeyFile => Path.Combine(DataDirectory, "device.key");
    public static string LogDirectory => Path.Combine(DataDirectory, "logs");

    public const string DesktopPipeName = "PCLink.Agent.Desktop";
    public const string ServiceName = "PCLinkAgent";
}
