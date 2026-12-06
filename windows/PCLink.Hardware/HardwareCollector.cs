using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using PCLink.Core.Protocol;

namespace PCLink.Hardware;

public sealed class HardwareCollectorOptions
{
    public bool EnableSensors { get; set; } = true;
}

/// <summary>
/// Produces real <see cref="TelemetrySample"/>s from PDH counters, DXGI, WMI, Win32 and (when elevated)
/// LibreHardwareMonitor. Anything that cannot be read is null — values are never estimated.
/// </summary>
public sealed class HardwareCollector : IDisposable
{
    private const string CpuTotal = @"\Processor Information(_Total)\% Processor Utility";
    private const string CpuPerf = @"\Processor Information(_Total)\% Processor Performance";
    private const string CpuInstances = @"\Processor Information(*)\% Processor Utility";
    private const string GpuEngine = @"\GPU Engine(*)\Utilization Percentage";
    private const string GpuDedicatedUsage = @"\GPU Adapter Memory(*)\Dedicated Usage";
    private const string DiskRead = @"\LogicalDisk(*)\Disk Read Bytes/sec";
    private const string DiskWrite = @"\LogicalDisk(*)\Disk Write Bytes/sec";

    private readonly Lock _lock = new();
    private readonly PdhQuery? _pdh;
    private readonly StaticInfo _static;
    private readonly List<GpuAdapter> _gpus;
    private readonly SensorReader _sensors;
    private readonly NvmlReader _nvml;
    private readonly Dictionary<string, (long Rx, long Tx, long Ticks)> _netPrev = new();
    private Dictionary<string, (string? MediaType, DiskHealth Health, string? Model)> _diskMeta = new(StringComparer.OrdinalIgnoreCase);
    private DateTime _diskMetaAt = DateTime.MinValue;
    private bool _cpuPerfAvailable, _cpuUtilityAvailable;

    public HardwareCollector(HardwareCollectorOptions? options = null)
    {
        options ??= new();
        _static = StaticInfo.Load();
        _gpus = GpuAdapters.Enumerate();
        try
        {
            _pdh = new PdhQuery();
            _cpuUtilityAvailable = _pdh.Add(CpuTotal);
            if (!_cpuUtilityAvailable) _pdh.Add(@"\Processor(_Total)\% Processor Time");
            _cpuPerfAvailable = _pdh.Add(CpuPerf);
            if (!_pdh.Add(CpuInstances)) _pdh.Add(@"\Processor(*)\% Processor Time");
            _pdh.Add(GpuEngine);
            _pdh.Add(GpuDedicatedUsage);
            _pdh.Add(DiskRead);
            _pdh.Add(DiskWrite);
            _pdh.Collect(); // prime rate counters; the next Collect returns real deltas
        }
        catch (Exception) { _pdh = null; }
        _sensors = new SensorReader(options.EnableSensors);
        _nvml = new NvmlReader();
        SampleNetwork(); // prime byte counters
    }

    public bool SensorsAvailable => _sensors.Available;
    public string? SensorsFailureReason => _sensors.FailureReason;

    public TelemetrySample Collect(string? deviceId)
    {
        lock (_lock)
        {
            bool pdhOk = _pdh?.Collect() ?? false;
            var sensors = _sensors.Read();
            return new TelemetrySample
            {
                DeviceId = deviceId,
                Ts = DateTimeOffset.UtcNow,
                Cpu = CollectCpu(pdhOk, sensors),
                Gpus = CollectGpus(pdhOk, sensors),
                Memory = CollectMemory(),
                Disks = CollectDisks(pdhOk, sensors),
                Network = SampleNetwork(),
                System = CollectSystem(),
            };
        }
    }

    private CpuInfo CollectCpu(bool pdhOk, SensorReader.Snapshot? sensors)
    {
        var cpu = new CpuInfo
        {
            Name = _static.CpuName, Vendor = _static.CpuVendor, Cores = _static.Cores, Threads = _static.Threads,
            TemperatureC = sensors?.CpuTemp,
        };
        cpu.TemperatureSource = cpu.TemperatureC is null ? null : "SENSOR";
        if (cpu.TemperatureC is null && ThermalZones.Read() is { } zone) { cpu.TemperatureC = zone; cpu.TemperatureSource = "ACPI"; }
        if (!pdhOk || _pdh is null) return cpu;
        cpu.UsagePercent = Round(Clamp(_pdh.Value(_cpuUtilityAvailable ? CpuTotal : @"\Processor(_Total)\% Processor Time")));
        // Current clock = base clock * % Processor Performance (same source as Task Manager's "Speed").
        if (_cpuPerfAvailable && _static.CpuMaxClockMhz is { } max && _pdh.Value(CpuPerf) is { } perf && perf > 0)
            cpu.ClockMhz = Math.Round(max * perf / 100.0);
        var per = _pdh.Array(_cpuUtilityAvailable ? CpuInstances : @"\Processor(*)\% Processor Time");
        if (per is { Count: > 0 })
        {
            cpu.PerCore = per
                .Where(kv => !kv.Key.Contains("_Total", StringComparison.OrdinalIgnoreCase))
                .Select(kv => (Key: ParseCoreKey(kv.Key), kv.Value))
                .OrderBy(x => x.Key.Group).ThenBy(x => x.Key.Index)
                .Select(x => Round(Clamp(x.Value))!.Value).ToList();
            if (cpu.PerCore.Count == 0) cpu.PerCore = null;
        }
        return cpu;
    }

    private static (int Group, int Index) ParseCoreKey(string instance)
    {
        var parts = instance.Split(',');
        return parts.Length == 2 && int.TryParse(parts[0], out var g) && int.TryParse(parts[1], out var i) ? (g, i)
            : int.TryParse(instance, out var only) ? (0, only) : (int.MaxValue, 0);
    }

    private List<GpuInfo> CollectGpus(bool pdhOk, SensorReader.Snapshot? sensors)
    {
        Dictionary<string, double>? engines = pdhOk ? _pdh!.Array(GpuEngine) : null;
        Dictionary<string, double>? dedicated = pdhOk ? _pdh!.Array(GpuDedicatedUsage) : null;
        var nvml = _nvml.Read();
        var result = new List<GpuInfo>();
        foreach (var a in _gpus)
        {
            var info = new GpuInfo
            {
                Name = a.Name, Vendor = a.Vendor, Kind = a.Kind,
                DedicatedMemoryBytes = a.DedicatedBytes > 0 ? a.DedicatedBytes : null,
                SharedMemoryBytes = a.SharedBytes > 0 ? a.SharedBytes : null,
            };
            if (a.LuidKey.Length > 0 && engines is not null)
            {
                // Sum per physical engine across processes, then take the busiest engine (Task Manager semantics).
                var perEngine = new Dictionary<string, double>();
                foreach (var (inst, val) in engines)
                {
                    int l = inst.IndexOf(a.LuidKey, StringComparison.OrdinalIgnoreCase);
                    if (l < 0) continue;
                    int eng = inst.IndexOf("_eng_", l, StringComparison.OrdinalIgnoreCase);
                    int type = inst.IndexOf("_engtype_", l, StringComparison.OrdinalIgnoreCase);
                    if (eng < 0) continue;
                    string key = inst[l..(type > eng ? type : inst.Length)];
                    perEngine[key] = perEngine.GetValueOrDefault(key) + val;
                }
                info.UsagePercent = Round(Clamp(perEngine.Count > 0 ? perEngine.Values.Max() : 0));
            }
            if (a.LuidKey.Length > 0 && dedicated is not null)
            {
                var hits = dedicated.Where(kv => kv.Key.StartsWith(a.LuidKey, StringComparison.OrdinalIgnoreCase)).ToList();
                if (hits.Count > 0) info.DedicatedUsedBytes = (long)hits.Sum(kv => kv.Value);
            }
            if (sensors is not null)
            {
                var match = sensors.Gpus.FirstOrDefault(g => NamesMatch(g.Name, a.Name));
                if (match.Name is not null) { info.TemperatureC = match.Temp; info.ClockMhz = match.ClockMhz; }
            }
            if (info.TemperatureC is null && nvml.FirstOrDefault(g => NamesMatch(g.Name, a.Name)) is { Name: not null } nv)
            {
                info.TemperatureC = nv.Temp;
                info.ClockMhz ??= nv.ClockMhz;
            }
            result.Add(info);
        }
        return result;
    }

    private static MemoryInfo CollectMemory()
    {
        var m = new MemoryInfo();
        var st = new Native.MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf<Native.MEMORYSTATUSEX>() };
        if (Native.GlobalMemoryStatusEx(ref st))
        {
            m.TotalBytes = (long)st.ullTotalPhys;
            m.AvailableBytes = (long)st.ullAvailPhys;
            m.UsedBytes = m.TotalBytes - m.AvailableBytes;
            m.UsagePercent = Math.Round(100.0 * m.UsedBytes.Value / m.TotalBytes.Value, 1);
        }
        return m;
    }

    private List<DiskInfo> CollectDisks(bool pdhOk, SensorReader.Snapshot? sensors)
    {
        if (DateTime.UtcNow - _diskMetaAt > TimeSpan.FromMinutes(5)) { _diskMeta = LoadDiskMeta(); _diskMetaAt = DateTime.UtcNow; }
        var read = pdhOk ? _pdh!.Array(DiskRead) : null;
        var write = pdhOk ? _pdh!.Array(DiskWrite) : null;
        var list = new List<DiskInfo>();
        foreach (var d in DriveInfo.GetDrives())
        {
            if (d.DriveType != DriveType.Fixed) continue;
            try
            {
                if (!d.IsReady) continue;
                string name = d.Name.TrimEnd('\\');
                _diskMeta.TryGetValue(name, out var meta);
                var disk = new DiskInfo
                {
                    Name = name,
                    Label = string.IsNullOrWhiteSpace(d.VolumeLabel) ? null : d.VolumeLabel,
                    TotalBytes = d.TotalSize,
                    FreeBytes = d.AvailableFreeSpace,
                    MediaType = meta.MediaType,
                    Health = meta == default ? DiskHealth.Unknown : meta.Health,
                    ReadBytesPerSec = read is not null && read.TryGetValue(name, out var r) ? Math.Round(r) : null,
                    WriteBytesPerSec = write is not null && write.TryGetValue(name, out var w) ? Math.Round(w) : null,
                };
                if (sensors is not null && meta.Model is not null)
                {
                    var t = sensors.Disks.FirstOrDefault(s => NamesMatch(s.Name, meta.Model));
                    if (t.Name is not null) disk.TemperatureC = t.Temp;
                }
                list.Add(disk);
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
        }
        return list;
    }

    private static Dictionary<string, (string?, DiskHealth, string?)> LoadDiskMeta()
    {
        const string scope = @"root\Microsoft\Windows\Storage";
        var map = new Dictionary<string, (string?, DiskHealth, string?)>(StringComparer.OrdinalIgnoreCase);
        var physical = new Dictionary<string, (string?, DiskHealth, string?)>();
        foreach (var p in Wmi.Query("SELECT DeviceId, MediaType, HealthStatus, FriendlyName FROM MSFT_PhysicalDisk", scope))
        {
            string? id = Wmi.Str(p, "DeviceId");
            if (id is null) continue;
            string? media = Wmi.Long(p, "MediaType") switch { 3 => "HDD", 4 => "SSD", 5 => "SCM", _ => null };
            var health = Wmi.Long(p, "HealthStatus") switch { 0 => DiskHealth.Ok, 1 or 2 => DiskHealth.Warning, _ => DiskHealth.Unknown };
            physical[id] = (media, health, Wmi.Str(p, "FriendlyName"));
        }
        foreach (var part in Wmi.Query("SELECT DiskNumber, DriveLetter FROM MSFT_Partition", scope))
        {
            var letterObj = Wmi.Long(part, "DriveLetter");
            var disk = Wmi.Long(part, "DiskNumber");
            if (letterObj is null or 0 || disk is null) continue;
            string letter = ((char)letterObj.Value) + ":";
            if (physical.TryGetValue(disk.Value.ToString(), out var meta)) map[letter] = meta;
        }
        return map;
    }

    private List<NetworkInfo> SampleNetwork()
    {
        var list = new List<NetworkInfo>();
        long now = Stopwatch.GetTimestamp();
        NetworkInterface[] nics;
        try { nics = NetworkInterface.GetAllNetworkInterfaces(); } catch (NetworkInformationException) { return list; }
        foreach (var nic in nics)
        {
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            var info = new NetworkInfo { Name = nic.Name, Up = true, LinkSpeedMbps = nic.Speed > 0 ? nic.Speed / 1_000_000 : null };
            try
            {
                info.Ipv4 = nic.GetIPProperties().UnicastAddresses
                    .Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork).Select(a => a.Address.ToString()).ToList();
                var stats = nic.GetIPStatistics();
                if (_netPrev.TryGetValue(nic.Id, out var prev))
                {
                    double secs = (now - prev.Ticks) / (double)Stopwatch.Frequency;
                    if (secs > 0.2 && stats.BytesReceived >= prev.Rx && stats.BytesSent >= prev.Tx)
                    {
                        info.RxBytesPerSec = Math.Round((stats.BytesReceived - prev.Rx) / secs);
                        info.TxBytesPerSec = Math.Round((stats.BytesSent - prev.Tx) / secs);
                    }
                }
                _netPrev[nic.Id] = (stats.BytesReceived, stats.BytesSent, now);
            }
            catch (NetworkInformationException) { }
            list.Add(info);
        }
        return list;
    }

    private SystemInfo CollectSystem()
    {
        var s = new SystemInfo
        {
            Hostname = Environment.MachineName,
            OsVersion = _static.OsVersion,
            UptimeSeconds = Environment.TickCount64 / 1000,
            Manufacturer = _static.Manufacturer,
            Model = _static.Model,
            Motherboard = _static.Motherboard,
            Bios = _static.Bios,
        };
        if (Native.GetSystemPowerStatus(out var ps) && ps.BatteryFlag != 128 && ps.BatteryFlag != 255)
        {
            s.Battery = new BatteryInfo
            {
                Present = true,
                ChargePercent = ps.BatteryLifePercent <= 100 ? ps.BatteryLifePercent : null,
                Charging = (ps.BatteryFlag & 8) != 0 ? true : ps.ACLineStatus == 0 ? false : null,
            };
        }
        return s;
    }

    /// <summary>Static info useful for pairing (deviceInfo).</summary>
    public DeviceInfoDto GetDeviceInfo(string agentVersion) =>
        new(Environment.MachineName, _static.OsVersion ?? Environment.OSVersion.VersionString, _static.Manufacturer, _static.Model, agentVersion);

    private static bool NamesMatch(string a, string b)
    {
        static string N(string s) => new(s.Replace("(R)", "").Replace("(TM)", "").Where(char.IsLetterOrDigit).Select(char.ToLowerInvariant).ToArray());
        string na = N(a), nb = N(b);
        return na.Length > 0 && nb.Length > 0 && (na.Contains(nb) || nb.Contains(na));
    }

    private static double? Clamp(double? v) => v is null ? null : Math.Clamp(v.Value, 0, 100);
    private static double? Round(double? v) => v is null ? null : Math.Round(v.Value, 1);

    public void Dispose()
    {
        _pdh?.Dispose();
        _sensors.Dispose();
        _nvml.Dispose();
    }
}
