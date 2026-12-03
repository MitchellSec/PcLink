using System.Runtime.InteropServices;

namespace PCLink.Hardware;

/// <summary>
/// Minimal PDH wrapper. Uses PdhAddEnglishCounter so counter paths work on localized Windows (e.g. pt-BR), and
/// wildcard instances so per-core / per-GPU-engine / per-volume values are read in one collection.
/// </summary>
internal sealed partial class PdhQuery : IDisposable
{
    private const uint PDH_FMT_DOUBLE = 0x00000200;
    private const uint PDH_FMT_NOCAP100 = 0x00008000;
    private const uint PDH_MORE_DATA = 0x800007D2;
    private IntPtr _query;
    private readonly Dictionary<string, IntPtr> _counters = new(StringComparer.OrdinalIgnoreCase);

    public PdhQuery()
    {
        uint s = PdhOpenQueryW(null, IntPtr.Zero, out _query);
        if (s != 0) throw new InvalidOperationException($"PdhOpenQuery failed 0x{s:X8}");
    }

    /// <summary>Adds a counter; returns false (and the value later reads as null) when the counter does not exist.</summary>
    public bool Add(string englishPath)
    {
        if (_counters.ContainsKey(englishPath)) return true;
        uint s = PdhAddEnglishCounterW(_query, englishPath, IntPtr.Zero, out var counter);
        if (s != 0) return false;
        _counters[englishPath] = counter;
        return true;
    }

    public bool Collect() => PdhCollectQueryData(_query) == 0;

    public double? Value(string englishPath)
    {
        if (!_counters.TryGetValue(englishPath, out var c)) return null;
        uint s = PdhGetFormattedCounterValue(c, PDH_FMT_DOUBLE | PDH_FMT_NOCAP100, out _, out var v);
        if (s != 0 || v.CStatus > 1) return null;
        return v.DoubleValue;
    }

    public Dictionary<string, double>? Array(string englishPath)
    {
        if (!_counters.TryGetValue(englishPath, out var c)) return null;
        uint size = 0;
        uint s = PdhGetFormattedCounterArrayW(c, PDH_FMT_DOUBLE | PDH_FMT_NOCAP100, ref size, out uint count, IntPtr.Zero);
        if (s != PDH_MORE_DATA) return s == 0 ? new() : null;
        IntPtr buffer = Marshal.AllocHGlobal((int)size);
        try
        {
            s = PdhGetFormattedCounterArrayW(c, PDH_FMT_DOUBLE | PDH_FMT_NOCAP100, ref size, out count, buffer);
            if (s != 0) return null;
            var result = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
            int itemSize = Marshal.SizeOf<PDH_FMT_COUNTERVALUE_ITEM>();
            for (int i = 0; i < count; i++)
            {
                var item = Marshal.PtrToStructure<PDH_FMT_COUNTERVALUE_ITEM>(buffer + i * itemSize);
                if (item.Value.CStatus > 1) continue;
                string name = Marshal.PtrToStringUni(item.Name) ?? "";
                // Duplicate instance names (e.g. "svchost#1") are summed; callers only use unique names.
                result[name] = result.TryGetValue(name, out var prev) ? prev + item.Value.DoubleValue : item.Value.DoubleValue;
            }
            return result;
        }
        finally { Marshal.FreeHGlobal(buffer); }
    }

    public void Dispose()
    {
        if (_query != IntPtr.Zero) { PdhCloseQuery(_query); _query = IntPtr.Zero; }
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct PDH_FMT_COUNTERVALUE
    {
        [FieldOffset(0)] public uint CStatus;
        [FieldOffset(8)] public double DoubleValue;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PDH_FMT_COUNTERVALUE_ITEM
    {
        public IntPtr Name;
        public PDH_FMT_COUNTERVALUE Value;
    }

    [LibraryImport("pdh.dll", StringMarshalling = StringMarshalling.Utf16)]
    private static partial uint PdhOpenQueryW(string? dataSource, IntPtr userData, out IntPtr query);
    [LibraryImport("pdh.dll", StringMarshalling = StringMarshalling.Utf16)]
    private static partial uint PdhAddEnglishCounterW(IntPtr query, string path, IntPtr userData, out IntPtr counter);
    [LibraryImport("pdh.dll")]
    private static partial uint PdhCollectQueryData(IntPtr query);
    [LibraryImport("pdh.dll")]
    private static partial uint PdhGetFormattedCounterValue(IntPtr counter, uint format, out uint type, out PDH_FMT_COUNTERVALUE value);
    [LibraryImport("pdh.dll")]
    private static partial uint PdhGetFormattedCounterArrayW(IntPtr counter, uint format, ref uint bufferSize, out uint itemCount, IntPtr buffer);
    [LibraryImport("pdh.dll")]
    private static partial uint PdhCloseQuery(IntPtr query);
}
