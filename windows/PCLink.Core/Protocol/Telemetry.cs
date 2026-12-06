namespace PCLink.Core.Protocol;

// TelemetrySample (PROTOCOL.md §2). Every nullable member is null when the hardware does not expose it.

public sealed class TelemetrySample
{
    public string? DeviceId { get; set; }
    public DateTimeOffset Ts { get; set; }
    public CpuInfo Cpu { get; set; } = new();
    public List<GpuInfo> Gpus { get; set; } = [];
    public MemoryInfo Memory { get; set; } = new();
    public List<DiskInfo> Disks { get; set; } = [];
    public List<NetworkInfo> Network { get; set; } = [];
    public SystemInfo System { get; set; } = new();
}

public sealed class CpuInfo
{
    public string? Name { get; set; }
    public string? Vendor { get; set; }
    public int? Cores { get; set; }
    public int? Threads { get; set; }
    public double? ClockMhz { get; set; }
    public double? UsagePercent { get; set; }
    public List<double>? PerCore { get; set; }
    public double? TemperatureC { get; set; }
    /// <summary>Where TemperatureC came from: "SENSOR" (CPU die sensor, elevated) or "ACPI" (board thermal zone). Null with no reading.</summary>
    public string? TemperatureSource { get; set; }
}

public sealed class GpuInfo
{
    public string? Name { get; set; }
    public string? Vendor { get; set; }
    public GpuKind? Kind { get; set; }
    public double? UsagePercent { get; set; }
    public long? DedicatedMemoryBytes { get; set; }
    public long? SharedMemoryBytes { get; set; }
    public long? DedicatedUsedBytes { get; set; }
    public double? TemperatureC { get; set; }
    public double? ClockMhz { get; set; }
}

public sealed class MemoryInfo
{
    public long? TotalBytes { get; set; }
    public long? UsedBytes { get; set; }
    public long? AvailableBytes { get; set; }
    public double? UsagePercent { get; set; }
    public int? SpeedMhz { get; set; }
    public List<MemoryModule>? Modules { get; set; }
}

public sealed class MemoryModule
{
    public long? CapacityBytes { get; set; }
    public int? SpeedMhz { get; set; }
    public string? Manufacturer { get; set; }
}

public sealed class DiskInfo
{
    public string Name { get; set; } = "";
    public string? Label { get; set; }
    public string? MediaType { get; set; }
    public long? TotalBytes { get; set; }
    public long? FreeBytes { get; set; }
    public double? ReadBytesPerSec { get; set; }
    public double? WriteBytesPerSec { get; set; }
    public double? TemperatureC { get; set; }
    public DiskHealth Health { get; set; } = DiskHealth.Unknown;
}

public sealed class NetworkInfo
{
    public string Name { get; set; } = "";
    public List<string> Ipv4 { get; set; } = [];
    public bool Up { get; set; }
    public long? LinkSpeedMbps { get; set; }
    public double? RxBytesPerSec { get; set; }
    public double? TxBytesPerSec { get; set; }
}

public sealed class SystemInfo
{
    public string? Hostname { get; set; }
    public string? OsVersion { get; set; }
    public long? UptimeSeconds { get; set; }
    public string? Manufacturer { get; set; }
    public string? Model { get; set; }
    public string? Motherboard { get; set; }
    public string? Bios { get; set; }
    public BatteryInfo? Battery { get; set; }
}

public sealed class BatteryInfo
{
    public bool Present { get; set; }
    public int? ChargePercent { get; set; }
    public bool? Charging { get; set; }
}
