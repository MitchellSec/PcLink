using System.Management;

namespace PCLink.Hardware;

internal static class Wmi
{
    public static List<ManagementBaseObject> Query(string wql, string scope = @"root\CIMV2")
    {
        var list = new List<ManagementBaseObject>();
        try
        {
            using var searcher = new ManagementObjectSearcher(new ManagementScope(scope), new ObjectQuery(wql),
                new System.Management.EnumerationOptions { ReturnImmediately = true, Rewindable = false, Timeout = TimeSpan.FromSeconds(10) });
            foreach (var o in searcher.Get()) list.Add(o);
        }
        catch (Exception ex) when (ex is ManagementException or UnauthorizedAccessException or System.Runtime.InteropServices.COMException) { }
        return list;
    }

    public static string? Str(ManagementBaseObject o, string prop)
    {
        try { var s = o[prop]?.ToString()?.Trim(); return string.IsNullOrEmpty(s) ? null : s; }
        catch (ManagementException) { return null; }
    }

    public static long? Long(ManagementBaseObject o, string prop)
    {
        try { var v = o[prop]; return v is null ? null : Convert.ToInt64(v); }
        catch (Exception ex) when (ex is ManagementException or FormatException or InvalidCastException or OverflowException) { return null; }
    }

    /// <summary>Filters OEM placeholder strings ("To Be Filled By O.E.M.", "Default string", ...) to null.</summary>
    public static string? Clean(string? s)
    {
        if (s is null) return null;
        string[] junk = ["To Be Filled By O.E.M.", "Default string", "System Product Name", "System manufacturer", "Not Applicable", "None", "Undefined", "0"];
        return junk.Any(j => string.Equals(j, s, StringComparison.OrdinalIgnoreCase)) ? null : s;
    }
}
