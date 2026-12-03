using LibreHardwareMonitor.Hardware;

namespace PCLink.Hardware;

/// <summary>
/// Temperatures and clocks through LibreHardwareMonitorLib (MPL-2.0). Only works elevated; every failure leaves values null.
/// </summary>
internal sealed class SensorReader : IDisposable
{
    private Computer? _computer;
    public bool Available { get; private set; }
    public string? FailureReason { get; private set; }

    public SensorReader(bool enabled)
    {
        if (!enabled) { FailureReason = "disabled by configuration"; return; }
        if (!Environment.IsPrivilegedProcess) { FailureReason = "requires elevation"; return; }
        try
        {
            _computer = new Computer { IsCpuEnabled = true, IsGpuEnabled = true, IsStorageEnabled = true };
            _computer.Open();
            Available = true;
        }
        catch (Exception ex)
        {
            FailureReason = ex.GetType().Name + ": " + ex.Message;
            try { _computer?.Close(); } catch { /* ignore */ }
            _computer = null;
        }
    }

    public sealed record Snapshot(double? CpuTemp, List<(string Name, double? Temp, double? ClockMhz)> Gpus, List<(string Name, double? Temp)> Disks);

    public Snapshot? Read()
    {
        if (_computer is null) return null;
        try
        {
            double? cpuTemp = null;
            var gpus = new List<(string, double?, double?)>();
            var disks = new List<(string, double?)>();
            foreach (var hw in _computer.Hardware)
            {
                hw.Update();
                foreach (var sub in hw.SubHardware) sub.Update();
                var sensors = hw.Sensors.Concat(hw.SubHardware.SelectMany(s => s.Sensors)).ToList();
                switch (hw.HardwareType)
                {
                    case HardwareType.Cpu:
                        cpuTemp ??= PickCpuTemp(sensors);
                        break;
                    case HardwareType.GpuNvidia or HardwareType.GpuAmd or HardwareType.GpuIntel:
                        gpus.Add((hw.Name,
                            Valid(sensors.FirstOrDefault(s => s.SensorType == SensorType.Temperature && s.Name.Contains("Core", StringComparison.OrdinalIgnoreCase))?.Value
                                  ?? sensors.FirstOrDefault(s => s.SensorType == SensorType.Temperature)?.Value),
                            ValidClock(sensors.FirstOrDefault(s => s.SensorType == SensorType.Clock && s.Name.Contains("Core", StringComparison.OrdinalIgnoreCase))?.Value)));
                        break;
                    case HardwareType.Storage:
                        disks.Add((hw.Name, Valid(sensors.FirstOrDefault(s => s.SensorType == SensorType.Temperature)?.Value)));
                        break;
                }
            }
            return new Snapshot(cpuTemp, gpus, disks);
        }
        catch (Exception) { return null; }
    }

    private static double? PickCpuTemp(List<ISensor> sensors)
    {
        var temps = sensors.Where(s => s.SensorType == SensorType.Temperature && s.Value is not null).ToList();
        string[] preferred = ["CPU Package", "Core (Tctl/Tdie)", "Core (Tdie)", "Tdie", "Core (Tctl)", "Tctl", "Core Average", "CPU Cores"];
        foreach (var p in preferred)
            if (temps.FirstOrDefault(s => s.Name.Equals(p, StringComparison.OrdinalIgnoreCase)) is { } hit) return Valid(hit.Value);
        var cores = temps.Where(s => s.Name.StartsWith("CPU Core #", StringComparison.OrdinalIgnoreCase) || s.Name.StartsWith("Core #", StringComparison.OrdinalIgnoreCase))
            .Select(s => Valid(s.Value)).Where(v => v is not null).ToList();
        return cores.Count > 0 ? cores.Max() : null;
    }

    // Reject sensor garbage (0, negative, absurd readings) rather than reporting it.
    private static double? Valid(float? v) => v is > 1f and < 150f ? Math.Round(v.Value, 1) : null;
    private static double? ValidClock(float? v) => v is > 1f and < 10000f ? Math.Round(v.Value) : null;

    public void Dispose()
    {
        try { _computer?.Close(); } catch { /* ignore */ }
        _computer = null;
    }
}
