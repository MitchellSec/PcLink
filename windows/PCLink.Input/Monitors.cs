using System.Runtime.InteropServices;

namespace PCLink.Input;

public readonly record struct ScreenRect(int Left, int Top, int Width, int Height);

public sealed record MonitorInfo(int Index, string DeviceName, string FriendlyName, ScreenRect Bounds, bool Primary);

/// <summary>Display topology of the current session (call from the user session; Session 0 only sees a virtual display).</summary>
public static partial class Monitors
{
    public static ScreenRect VirtualScreen => new(GetSystemMetrics(76), GetSystemMetrics(77), GetSystemMetrics(78), GetSystemMetrics(79));

    /// <summary>Monitors ordered primary first, then left-to-right, top-to-bottom; Index is that order.</summary>
    public static List<MonitorInfo> Enumerate()
    {
        var raw = new List<(string Dev, ScreenRect R, bool Primary)>();
        EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, (h, _, _, _) =>
        {
            var mi = new MONITORINFOEX { cbSize = Marshal.SizeOf<MONITORINFOEX>() };
            if (GetMonitorInfoW(h, ref mi))
            {
                var r = new ScreenRect(mi.rcMonitor.left, mi.rcMonitor.top, mi.rcMonitor.right - mi.rcMonitor.left, mi.rcMonitor.bottom - mi.rcMonitor.top);
                raw.Add((mi.szDevice, r, (mi.dwFlags & 1) != 0));
            }
            return true;
        }, IntPtr.Zero);

        return raw.OrderByDescending(m => m.Primary).ThenBy(m => m.R.Left).ThenBy(m => m.R.Top)
            .Select((m, i) => new MonitorInfo(i, m.Dev, FriendlyName(m.Dev) ?? m.Dev, m.R, m.Primary)).ToList();
    }

    private static string? FriendlyName(string deviceName)
    {
        var dd = new DISPLAY_DEVICE { cb = Marshal.SizeOf<DISPLAY_DEVICE>() };
        return EnumDisplayDevicesW(deviceName, 0, ref dd, 0) && !string.IsNullOrWhiteSpace(dd.DeviceString) ? dd.DeviceString.Trim() : null;
    }

    private delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdc, IntPtr rect, IntPtr data);

    [StructLayout(LayoutKind.Sequential)] private struct RECT { public int left, top, right, bottom; }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct MONITORINFOEX
    {
        public int cbSize; public RECT rcMonitor; public RECT rcWork; public uint dwFlags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string szDevice;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct DISPLAY_DEVICE
    {
        public int cb;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string DeviceName;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceString;
        public uint StateFlags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceID;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceKey;
    }

    [DllImport("user32.dll")] private static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr clip, MonitorEnumProc proc, IntPtr data);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern bool GetMonitorInfoW(IntPtr hMonitor, ref MONITORINFOEX info);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern bool EnumDisplayDevicesW(string device, uint devNum, ref DISPLAY_DEVICE dd, uint flags);
    [LibraryImport("user32.dll")] private static partial int GetSystemMetrics(int index);
}
