using System.Runtime.InteropServices;
using System.Text;

namespace PCLink.Hardware;

/// <summary>
/// NVIDIA GPU temperature and core clock through NVML (nvml.dll, installed with the NVIDIA driver). Works without
/// elevation, unlike LibreHardwareMonitor. No NVIDIA driver → <see cref="Available"/> is false and nothing is read.
/// </summary>
internal sealed class NvmlReader : IDisposable
{
    private const string Dll = "nvml.dll";
    private readonly List<(string Name, IntPtr Handle)> _devices = [];
    public bool Available { get; }

    public NvmlReader()
    {
        try
        {
            if (nvmlInit_v2() != 0) return;
            if (nvmlDeviceGetCount_v2(out uint count) != 0) { nvmlShutdown(); return; }
            for (uint i = 0; i < count; i++)
            {
                if (nvmlDeviceGetHandleByIndex_v2(i, out var h) != 0) continue;
                var name = new StringBuilder(96);
                if (nvmlDeviceGetName(h, name, (uint)name.Capacity) != 0) continue;
                _devices.Add((name.ToString(), h));
            }
            Available = _devices.Count > 0;
            if (!Available) nvmlShutdown();
        }
        catch (Exception ex) when (ex is DllNotFoundException or EntryPointNotFoundException or BadImageFormatException) { }
    }

    public List<(string Name, double? Temp, double? ClockMhz)> Read()
    {
        var list = new List<(string, double?, double?)>();
        if (!Available) return list;
        foreach (var (name, h) in _devices)
        {
            double? temp = nvmlDeviceGetTemperature(h, 0 /* NVML_TEMPERATURE_GPU */, out uint t) == 0 ? ValidTemp(t) : null;
            double? clock = nvmlDeviceGetClockInfo(h, 0 /* NVML_CLOCK_GRAPHICS */, out uint c) == 0 && c is > 0 and < 10000 ? c : null;
            list.Add((name, temp, clock));
        }
        return list;
    }

    internal static double? ValidTemp(uint c) => c is > 1 and < 150 ? c : null;

    public void Dispose()
    {
        if (Available) try { nvmlShutdown(); } catch { /* ignore */ }
    }

    [DllImport(Dll)] private static extern int nvmlInit_v2();
    [DllImport(Dll)] private static extern int nvmlShutdown();
    [DllImport(Dll)] private static extern int nvmlDeviceGetCount_v2(out uint count);
    [DllImport(Dll)] private static extern int nvmlDeviceGetHandleByIndex_v2(uint index, out IntPtr device);
    [DllImport(Dll, CharSet = CharSet.Ansi)] private static extern int nvmlDeviceGetName(IntPtr device, StringBuilder name, uint length);
    [DllImport(Dll)] private static extern int nvmlDeviceGetTemperature(IntPtr device, int sensor, out uint temp);
    [DllImport(Dll)] private static extern int nvmlDeviceGetClockInfo(IntPtr device, int type, out uint clockMhz);
}

/// <summary>
/// ACPI thermal zones (\_TZ.*) through the "Thermal Zone Information" perf class: readable without elevation. It is a
/// motherboard/firmware zone near the CPU, not the CPU die sensor, so it is reported with source "ACPI".
/// </summary>
internal static class ThermalZones
{
    private static DateTime _at = DateTime.MinValue;
    private static double? _last;

    public static double? Read()
    {
        if (DateTime.UtcNow - _at < TimeSpan.FromSeconds(4)) return _last;
        _at = DateTime.UtcNow;
        var tenthsK = Wmi.Query("SELECT HighPrecisionTemperature, Temperature FROM Win32_PerfFormattedData_Counters_ThermalZoneInformation")
            .Select(z => Wmi.Long(z, "HighPrecisionTemperature") is { } hp and > 0 ? hp : Wmi.Long(z, "Temperature") * 10);
        _last = Hottest(tenthsK);
        return _last;
    }

    /// <summary>Hottest valid zone in °C from tenths of a kelvin; firmware placeholders (≤ 1 °C, ≥ 150 °C) are ignored.</summary>
    internal static double? Hottest(IEnumerable<long?> tenthsKelvin) =>
        tenthsKelvin.Select(t => t is { } v ? Math.Round(v / 10.0 - 273.15, 1) : (double?)null)
            .Where(c => c is > 1 and < 150).Max();
}
