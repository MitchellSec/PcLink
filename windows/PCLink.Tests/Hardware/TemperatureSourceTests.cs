using PCLink.Hardware;

namespace PCLink.Tests.Hardware;

public class TemperatureSourceTests
{
    [Fact]
    public void ThermalZonesReportTheHottestValidZoneInCelsius()
    {
        // 3372 tenths of a kelvin = 64.05 °C; 2982 = 25.05 °C.
        Assert.Equal(64.1, ThermalZones.Hottest([2982, 3372]));
        // Firmware placeholders (0 K, absurd values) and missing zones are not reported.
        Assert.Equal(25.1, ThermalZones.Hottest([0, 2982, null, 99999]));
        Assert.Null(ThermalZones.Hottest([0, null]));
        Assert.Null(ThermalZones.Hottest([]));
    }

    [Fact]
    public void NvmlTemperaturesOutsideTheSensorRangeAreDropped()
    {
        Assert.Equal(46, NvmlReader.ValidTemp(46));
        Assert.Null(NvmlReader.ValidTemp(0));
        Assert.Null(NvmlReader.ValidTemp(255));
    }

    [Fact]
    public void LuidKeyMatchesTheGpuEngineCounterInstanceFormat()
    {
        // As in "pid_1004_luid_0x00000000_0x00014a1e_phys_0_eng_0_engtype_3d" (matched case-insensitively).
        Assert.Equal("luid_0x00000000_0x00014A1E", GpuAdapters.LuidKey(0, 0x14A1E));
    }
}
