using PCLink.Core.Protocol;
using Vortice.DXGI;

namespace PCLink.Hardware;

internal sealed record GpuAdapter(string Name, string? Vendor, uint VendorId, string LuidKey, long DedicatedBytes, long SharedBytes, GpuKind? Kind);

internal static class GpuAdapters
{
    /// <summary>Enumerates hardware adapters via DXGI (LUID lets us join the "GPU Engine" perf counters). Falls back to WMI.</summary>
    public static List<GpuAdapter> Enumerate()
    {
        var list = new List<GpuAdapter>();
        try
        {
            using var factory = DXGI.CreateDXGIFactory1<IDXGIFactory1>();
            for (uint i = 0; factory.EnumAdapters1(i, out var adapter).Success; i++)
            {
                using (adapter)
                {
                    var d = adapter.Description1;
                    if ((d.Flags & AdapterFlags.Software) != 0) continue;
                    string key = LuidKey((uint)d.Luid.HighPart, d.Luid.LowPart);
                    if (list.Any(a => a.LuidKey == key)) continue; // same adapter seen through several outputs
                    // Via nuint: the implicit PointerUSize → long conversion goes through uint and overflowed with > 4 GB shared memory,
                    // which threw, dropped every adapter to the WMI fallback (no LUID) and left GPU usage null.
                    long dedicated = (long)(nuint)d.DedicatedVideoMemory, shared = (long)(nuint)d.SharedSystemMemory;
                    list.Add(new GpuAdapter(d.Description.Trim(), VendorName(d.VendorId), d.VendorId, key, dedicated, shared,
                        Classify(d.VendorId, d.Description, dedicated)));
                }
            }
        }
        catch (Exception) { /* DXGI unavailable (e.g. Session 0 without a display driver) */ }

        if (list.Count == 0)
        {
            foreach (var vc in Wmi.Query("SELECT Name, AdapterCompatibility, PNPDeviceID FROM Win32_VideoController"))
            {
                string? name = Wmi.Str(vc, "Name");
                if (name is null || name.Contains("Basic Render", StringComparison.OrdinalIgnoreCase)) continue;
                list.Add(new GpuAdapter(name, Wmi.Str(vc, "AdapterCompatibility"), 0, "", 0, 0, null));
            }
        }
        return list;
    }

    public static string LuidKey(uint high, uint low) => $"luid_0x{high:X8}_0x{low:X8}";

    public static string? VendorName(uint id) => id switch
    {
        0x10DE => "NVIDIA",
        0x1002 or 0x1022 => "AMD",
        0x8086 => "Intel",
        0x1414 => "Microsoft",
        0x5143 => "Qualcomm",
        0x13B5 => "ARM",
        _ => null,
    };

    /// <summary>
    /// Integrated vs dedicated classification by vendor and description (as Task Manager does); null when not certain.
    /// </summary>
    public static GpuKind? Classify(uint vendorId, string description, long dedicatedBytes)
    {
        const long MiB = 1024 * 1024;
        switch (vendorId)
        {
            case 0x8086:
                return description.Contains("Arc", StringComparison.OrdinalIgnoreCase) && dedicatedBytes >= 2048 * MiB
                    ? GpuKind.Dedicated : GpuKind.Integrated;
            case 0x10DE:
                return GpuKind.Dedicated;
            case 0x1002 or 0x1022:
                if (description.Contains("Radeon(TM) Graphics", StringComparison.OrdinalIgnoreCase) ||
                    description.Equals("AMD Radeon Graphics", StringComparison.OrdinalIgnoreCase) ||
                    description.Contains("Vega 8", StringComparison.OrdinalIgnoreCase) ||
                    description.Contains("Vega 6", StringComparison.OrdinalIgnoreCase) ||
                    description.Contains("780M", StringComparison.OrdinalIgnoreCase) || description.Contains("760M", StringComparison.OrdinalIgnoreCase) ||
                    description.Contains("680M", StringComparison.OrdinalIgnoreCase) || description.Contains("660M", StringComparison.OrdinalIgnoreCase) ||
                    description.Contains("890M", StringComparison.OrdinalIgnoreCase) || description.Contains("880M", StringComparison.OrdinalIgnoreCase))
                    return GpuKind.Integrated;
                return dedicatedBytes >= 2048 * MiB ? GpuKind.Dedicated : null;
            case 0x5143 or 0x13B5:
                return GpuKind.Integrated;
            default:
                return null;
        }
    }
}
