using Microsoft.Win32;
using PCLink.Core.Protocol;

namespace PCLink.Hardware;

/// <summary>Hardware facts that do not change while the process runs; read once (WMI is slow).</summary>
internal sealed class StaticInfo
{
    public string? CpuName, CpuVendor;
    public int? Cores, Threads;
    public double? CpuMaxClockMhz;
    public List<MemoryModule>? Modules;
    public int? MemorySpeedMhz;
    public string? OsVersion, Manufacturer, Model, Motherboard, Bios;

    public static StaticInfo Load()
    {
        var s = new StaticInfo();
        var cpus = Wmi.Query("SELECT Name, Manufacturer, NumberOfCores, NumberOfLogicalProcessors, MaxClockSpeed FROM Win32_Processor");
        if (cpus.Count > 0)
        {
            s.CpuName = Wmi.Str(cpus[0], "Name");
            s.CpuVendor = Wmi.Str(cpus[0], "Manufacturer");
            s.Cores = SumOrNull(cpus.Select(c => Wmi.Long(c, "NumberOfCores")));
            s.Threads = SumOrNull(cpus.Select(c => Wmi.Long(c, "NumberOfLogicalProcessors")));
            s.CpuMaxClockMhz = Wmi.Long(cpus[0], "MaxClockSpeed") is > 0 and var mhz ? mhz : null;
        }
        s.Threads ??= Environment.ProcessorCount;

        var mods = Wmi.Query("SELECT Capacity, Speed, ConfiguredClockSpeed, Manufacturer FROM Win32_PhysicalMemory");
        if (mods.Count > 0)
        {
            s.Modules = mods.Select(m => new MemoryModule
            {
                CapacityBytes = Wmi.Long(m, "Capacity"),
                SpeedMhz = Speed(m),
                Manufacturer = Wmi.Clean(Wmi.Str(m, "Manufacturer")),
            }).ToList();
            s.MemorySpeedMhz = s.Modules.Select(m => m.SpeedMhz).Where(v => v is > 0).Max();
        }

        var os = Wmi.Query("SELECT Caption FROM Win32_OperatingSystem");
        string? caption = os.Count > 0 ? Wmi.Str(os[0], "Caption") : null;
        s.OsVersion = BuildOsVersion(caption);

        var cs = Wmi.Query("SELECT Manufacturer, Model FROM Win32_ComputerSystem");
        if (cs.Count > 0) { s.Manufacturer = Wmi.Clean(Wmi.Str(cs[0], "Manufacturer")); s.Model = Wmi.Clean(Wmi.Str(cs[0], "Model")); }

        var bb = Wmi.Query("SELECT Manufacturer, Product FROM Win32_BaseBoard");
        if (bb.Count > 0) s.Motherboard = Join(Wmi.Clean(Wmi.Str(bb[0], "Manufacturer")), Wmi.Clean(Wmi.Str(bb[0], "Product")));

        var bios = Wmi.Query("SELECT Manufacturer, SMBIOSBIOSVersion, ReleaseDate FROM Win32_BIOS");
        if (bios.Count > 0) s.Bios = Join(Wmi.Clean(Wmi.Str(bios[0], "Manufacturer")), Wmi.Clean(Wmi.Str(bios[0], "SMBIOSBIOSVersion")));
        return s;
    }

    private static string? BuildOsVersion(string? caption)
    {
        try
        {
            using var k = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion");
            string? display = k?.GetValue("DisplayVersion") as string;
            string? build = k?.GetValue("CurrentBuild") as string;
            object? ubr = k?.GetValue("UBR");
            caption ??= k?.GetValue("ProductName") as string;
            if (caption is null) return null;
            if (caption.StartsWith("Microsoft ", StringComparison.Ordinal)) caption = caption["Microsoft ".Length..];
            string ver = build is null ? "" : ubr is int u ? $" ({build}.{u})" : $" ({build})";
            return $"{caption}{(display is null ? "" : " " + display)}{ver}";
        }
        catch (Exception) { return caption; }
    }

    private static int? Speed(System.Management.ManagementBaseObject m)
    {
        long? c = Wmi.Long(m, "ConfiguredClockSpeed");
        if (c is > 0) return (int)c.Value;
        long? s = Wmi.Long(m, "Speed");
        return s is > 0 ? (int)s.Value : null;
    }

    private static int? SumOrNull(IEnumerable<long?> values)
    {
        var l = values.Where(v => v is > 0).ToList();
        return l.Count == 0 ? null : (int)l.Sum()!.Value;
    }

    private static string? Join(string? a, string? b) => (a, b) switch
    {
        (null, null) => null,
        (null, _) => b,
        (_, null) => a,
        _ => $"{a} {b}",
    };
}
