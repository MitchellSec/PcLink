using System.ComponentModel;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Commands;

/// <summary>A captured monitor, already encoded as JPEG.</summary>
public sealed record CapturedImage(byte[] Jpeg, int Width, int Height);

/// <summary>
/// The 0.4.0 quick controls, behind an interface so command handling is testable without touching the real PC.
/// Everything runs in the signed-in user's session (the agent runs as that user).
/// </summary>
public interface IQuickActions
{
    void MediaKey(MediaKey key);
    void SetVolume(int level);
    Task<MediaInfoResult> MediaInfoAsync(CancellationToken ct);
    Task<ProcessListResult> ListProcessesAsync(CancellationToken ct);
    void KillProcess(ProcessKillParams p);
    MonitorListResult ListMonitors();
    CapturedImage Capture(int monitorIndex);
    /// <summary>One frame of the live screen view: smaller and lighter than a screenshot.</summary>
    CapturedImage CaptureFrame(int monitorIndex, int maxSide, long quality);
}

public sealed partial class WindowsQuickActions : IQuickActions
{
    /// <summary>Longest side of a screenshot; keeps a 4K monitor's JPEG well under the 4 MiB limit.</summary>
    public const int MaxScreenshotSide = 1920;
    public const int MaxScreenshotBytes = 4 * 1024 * 1024;

    // ---------- media ----------

    /// <summary>Presses one media key (the same keys as a keyboard's media row; no other key can be sent).</summary>
    public void MediaKey(MediaKey key)
    {
        ushort vk = key switch
        {
            Core.Protocol.MediaKey.PlayPause => 0xB3,
            Core.Protocol.MediaKey.Next => 0xB0,
            Core.Protocol.MediaKey.Previous => 0xB1,
            Core.Protocol.MediaKey.Stop => 0xB2,
            Core.Protocol.MediaKey.VolumeUp => 0xAF,
            Core.Protocol.MediaKey.VolumeDown => 0xAE,
            Core.Protocol.MediaKey.Mute => 0xAD,
            _ => throw new ArgumentOutOfRangeException(nameof(key)),
        };
        Span<Input> inputs = stackalloc Input[2];
        inputs[0] = Input.Key(vk, up: false);
        inputs[1] = Input.Key(vk, up: true);
        uint sent;
        unsafe { fixed (Input* p = inputs) sent = SendInput(2, p, sizeof(Input)); }
        if (sent != 2) throw new Win32Exception(Marshal.GetLastPInvokeError(), "The media key could not be sent (is the PC locked?).");
    }

    public void SetVolume(int level) => Interop.CoreAudio.SetVolume(level);

    public async Task<MediaInfoResult> MediaInfoAsync(CancellationToken ct)
    {
        var volume = Interop.CoreAudio.GetVolume();
        var devices = Interop.CoreAudio.OutputDevices();
        string? title = null, artist = null, app = null;
        bool playing = false;
        try
        {
            var manager = await Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager.RequestAsync().AsTask(ct).ConfigureAwait(false);
            var session = manager.GetCurrentSession();
            if (session is not null)
            {
                app = AppName(session.SourceAppUserModelId);
                playing = session.GetPlaybackInfo()?.PlaybackStatus ==
                          Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
                var props = await session.TryGetMediaPropertiesAsync().AsTask(ct).ConfigureAwait(false);
                title = Blank(props?.Title);
                artist = Blank(props?.Artist);
            }
        }
        catch (Exception ex) when (ex is COMException or InvalidOperationException or UnauthorizedAccessException)
        {
            // No media session API (e.g. Windows N without Media Feature Pack): report what is known, nothing invented.
        }
        return new MediaInfoResult(title, artist, app, playing, volume?.Volume, volume?.Muted, devices);
    }

    /// <summary>"Spotify.exe" → "Spotify"; "Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic" → "Microsoft.ZuneMusic".</summary>
    internal static string? AppName(string? aumid)
    {
        if (string.IsNullOrWhiteSpace(aumid)) return null;
        string s = aumid.Split('!')[0];
        int us = s.IndexOf('_');
        if (us > 0 && s.Contains('.')) s = s[..us];
        if (s.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) s = s[..^4];
        return s.Length > 64 ? s[..64] : s;
    }

    private static string? Blank(string? s) => string.IsNullOrWhiteSpace(s) ? null : (s.Length > 200 ? s[..200] : s);

    // ---------- processes ----------

    public Task<ProcessListResult> ListProcessesAsync(CancellationToken ct) => ProcessActions.ListAsync(ct);

    public void KillProcess(ProcessKillParams p) => ProcessActions.Kill(p);

    // ---------- monitors & screenshots ----------

    private sealed record Monitor(int Index, string Name, Rectangle Bounds, bool Primary);

    public MonitorListResult ListMonitors() =>
        WithPhysicalPixels(() => new MonitorListResult(EnumMonitors()
            .Select(m => new MonitorDto(m.Index, m.Name, m.Bounds.Width, m.Bounds.Height, m.Primary)).ToList()));

    public CapturedImage Capture(int monitorIndex) => Grab(monitorIndex, MaxScreenshotSide, [75, 60, 45], MaxScreenshotBytes);

    public CapturedImage CaptureFrame(int monitorIndex, int maxSide, long quality) =>
        Grab(monitorIndex, maxSide, [quality, Math.Max(20, quality - 20)], 2 * 1024 * 1024);

    private static CapturedImage Grab(int monitorIndex, int maxSide, long[] qualities, int maxBytes) => WithPhysicalPixels(() =>
    {
        var monitors = EnumMonitors();
        var m = monitors.FirstOrDefault(x => x.Index == monitorIndex)
                ?? throw new CommandFailedException(ErrorCodes.NotFound, $"There is no monitor {monitorIndex + 1}.");
        using var full = new Bitmap(m.Bounds.Width, m.Bounds.Height, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(full))
        {
            try { g.CopyFromScreen(m.Bounds.Left, m.Bounds.Top, 0, 0, m.Bounds.Size, CopyPixelOperation.SourceCopy); }
            catch (Win32Exception ex)
            {
                // The lock screen / UAC secure desktop cannot (and must not) be captured.
                throw new CommandFailedException("SCREEN_UNAVAILABLE", "The screen cannot be captured right now (locked or a secure prompt is open). " + ex.Message);
            }
        }
        var (w, h) = Fit(full.Width, full.Height, maxSide);
        using var scaled = w == full.Width ? (Bitmap)full.Clone() : Resize(full, w, h);
        foreach (long quality in qualities)
        {
            byte[] jpeg = Jpeg(scaled, quality);
            if (jpeg.Length <= maxBytes) return new CapturedImage(jpeg, w, h);
        }
        throw new CommandFailedException("TOO_LARGE", "The image is too large.");
    });

    /// <summary>The monitor's bounds in physical pixels, same numbering as the capture; null when it does not exist.</summary>
    internal static Rectangle? MonitorBounds(int index) =>
        WithPhysicalPixels(() => EnumMonitors().FirstOrDefault(m => m.Index == index)?.Bounds);

    /// <summary>Scales (w, h) down so the longest side is at most <paramref name="max"/>, keeping the aspect ratio.</summary>
    internal static (int W, int H) Fit(int w, int h, int max)
    {
        int longest = Math.Max(w, h);
        if (longest <= max) return (w, h);
        double f = (double)max / longest;
        return (Math.Max(1, (int)Math.Round(w * f)), Math.Max(1, (int)Math.Round(h * f)));
    }

    private static Bitmap Resize(Bitmap src, int w, int h)
    {
        var dst = new Bitmap(w, h, PixelFormat.Format24bppRgb);
        using var g = Graphics.FromImage(dst);
        g.InterpolationMode = InterpolationMode.HighQualityBicubic;
        g.PixelOffsetMode = PixelOffsetMode.HighQuality;
        g.DrawImage(src, 0, 0, w, h);
        return dst;
    }

    private static byte[] Jpeg(Bitmap bmp, long quality)
    {
        var codec = ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == ImageFormat.Jpeg.Guid);
        using var p = new EncoderParameters(1);
        p.Param[0] = new EncoderParameter(Encoder.Quality, quality);
        using var ms = new MemoryStream();
        bmp.Save(ms, codec, p);
        return ms.ToArray();
    }

    /// <summary>
    /// Runs <paramref name="f"/> with per-monitor DPI awareness on this thread, so monitor sizes and the capture are in
    /// real pixels (the agent process itself is not DPI aware, which would scale and crop on 125–200 % displays).
    /// </summary>
    internal static T WithPhysicalPixels<T>(Func<T> f)
    {
        IntPtr previous = SetThreadDpiAwarenessContext(DpiAwarenessContextPerMonitorAwareV2);
        try { return f(); }
        finally { if (previous != IntPtr.Zero) SetThreadDpiAwarenessContext(previous); }
    }

    [ThreadStatic] private static List<Monitor>? _enumTarget;

    private static unsafe List<Monitor> EnumMonitors()
    {
        var list = new List<Monitor>();
        _enumTarget = list;
        try
        {
            if (!EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, &OnMonitor, IntPtr.Zero))
                throw new Win32Exception(Marshal.GetLastPInvokeError());
        }
        finally { _enumTarget = null; }
        // Primary first, then left to right: index 0 is what people call "the main screen".
        var ordered = list.OrderByDescending(m => m.Primary).ThenBy(m => m.Bounds.Left).ThenBy(m => m.Bounds.Top).ToList();
        return ordered.Select((m, i) => m with { Index = i }).ToList();
    }

    [UnmanagedCallersOnly]
    private static unsafe int OnMonitor(IntPtr monitor, IntPtr hdc, Rect* clip, IntPtr data)
    {
        var info = new MonitorInfoEx { Size = (uint)sizeof(MonitorInfoEx) };
        if (GetMonitorInfoW(monitor, &info) && _enumTarget is { } target && target.Count < 32)
        {
            var r = info.Monitor;
            string device = new string(info.Device).TrimEnd('\0');
            string name = device.StartsWith(@"\\.\", StringComparison.Ordinal) ? device[4..] : device;
            target.Add(new Monitor(target.Count, name, Rectangle.FromLTRB(r.Left, r.Top, r.Right, r.Bottom), (info.Flags & 1) != 0));
        }
        return 1;
    }

    // ---------- interop ----------

    private static readonly IntPtr DpiAwarenessContextPerMonitorAwareV2 = new(-4);

    [StructLayout(LayoutKind.Sequential)]
    private struct Rect { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private unsafe struct MonitorInfoEx
    {
        public uint Size;
        public Rect Monitor;
        public Rect Work;
        public uint Flags;
        public fixed char Device[32];
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KeybdInput
    {
        public ushort Vk;
        public ushort Scan;
        public uint Flags;
        public uint Time;
        public IntPtr ExtraInfo;
    }

    /// <summary>INPUT with the keyboard member; sized like the native union (40 bytes on x64).</summary>
    [StructLayout(LayoutKind.Explicit, Size = 40)]
    private struct Input
    {
        [FieldOffset(0)] public uint Type;
        [FieldOffset(8)] public KeybdInput Keyboard;

        public static Input Key(ushort vk, bool up) => new()
        {
            Type = 1, // INPUT_KEYBOARD
            Keyboard = new KeybdInput { Vk = vk, Flags = 0x0001 /* EXTENDEDKEY */ | (up ? 0x0002u /* KEYUP */ : 0) },
        };
    }

    [LibraryImport("user32.dll", SetLastError = true)]
    private static unsafe partial uint SendInput(uint count, Input* inputs, int size);

    [LibraryImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static unsafe partial bool EnumDisplayMonitors(IntPtr hdc, IntPtr clip,
        delegate* unmanaged<IntPtr, IntPtr, Rect*, IntPtr, int> callback, IntPtr data);

    [LibraryImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static unsafe partial bool GetMonitorInfoW(IntPtr monitor, MonitorInfoEx* info);

    [LibraryImport("user32.dll")]
    private static partial IntPtr SetThreadDpiAwarenessContext(IntPtr context);
}
