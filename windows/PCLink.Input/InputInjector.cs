using System.Runtime.InteropServices;

namespace PCLink.Input;

public enum MouseButton { Left, Right, Middle }

/// <summary>Outcome of a SendInput call. Blocked = Windows refused (UIPI, secure desktop/UAC prompt, locked session).</summary>
public readonly record struct InputResult(bool Success, uint Sent, uint Expected, int Win32Error)
{
    public bool Blocked => !Success;
    public override string ToString() => Success ? "ok" : $"blocked: {Sent}/{Expected} events injected, Win32 error {Win32Error}";
}

/// <summary>
/// Thin wrapper over SendInput (the only legitimate injection API). It cannot reach the secure desktop
/// (UAC prompts, Ctrl+Alt+Del, lock screen) and reports failure instead.
/// </summary>
public static partial class InputInjector
{
    private const uint INPUT_MOUSE = 0, INPUT_KEYBOARD = 1;
    private const uint MOUSEEVENTF_MOVE = 0x0001, MOUSEEVENTF_LEFTDOWN = 0x0002, MOUSEEVENTF_LEFTUP = 0x0004,
        MOUSEEVENTF_RIGHTDOWN = 0x0008, MOUSEEVENTF_RIGHTUP = 0x0010, MOUSEEVENTF_MIDDLEDOWN = 0x0020, MOUSEEVENTF_MIDDLEUP = 0x0040,
        MOUSEEVENTF_WHEEL = 0x0800, MOUSEEVENTF_HWHEEL = 0x1000, MOUSEEVENTF_VIRTUALDESK = 0x4000, MOUSEEVENTF_ABSOLUTE = 0x8000;
    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001, KEYEVENTF_KEYUP = 0x0002, KEYEVENTF_UNICODE = 0x0004;
    public const int MaxTextLength = 4096;

    /// <summary>Absolute move. x,y normalized 0..1 within <paramref name="bounds"/> (a monitor), or the whole virtual screen when null.</summary>
    public static InputResult MoveAbsolute(double x, double y, ScreenRect? bounds = null)
    {
        var (px, py) = MapNormalizedToPixel(x, y, bounds ?? Monitors.VirtualScreen);
        var (nx, ny) = PixelToVirtualDesk(px, py, Monitors.VirtualScreen);
        return Send([Mouse(nx, ny, 0, MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK)]);
    }

    /// <summary>Maps normalized coordinates into pixel coordinates inside a rectangle (clamped).</summary>
    public static (int X, int Y) MapNormalizedToPixel(double x, double y, ScreenRect r)
    {
        if (double.IsNaN(x) || double.IsNaN(y)) throw new ArgumentException("NaN coordinate.");
        x = Math.Clamp(x, 0, 1); y = Math.Clamp(y, 0, 1);
        return (r.Left + (int)Math.Round(x * Math.Max(0, r.Width - 1)), r.Top + (int)Math.Round(y * Math.Max(0, r.Height - 1)));
    }

    /// <summary>Converts a pixel to the 0..65535 range SendInput expects with MOUSEEVENTF_VIRTUALDESK.</summary>
    public static (int X, int Y) PixelToVirtualDesk(int px, int py, ScreenRect virtualScreen)
    {
        int nx = (int)Math.Round((px - virtualScreen.Left) * 65535.0 / Math.Max(1, virtualScreen.Width - 1));
        int ny = (int)Math.Round((py - virtualScreen.Top) * 65535.0 / Math.Max(1, virtualScreen.Height - 1));
        return (Math.Clamp(nx, 0, 65535), Math.Clamp(ny, 0, 65535));
    }

    public static InputResult MoveRelative(int dx, int dy) => Send([Mouse(Math.Clamp(dx, -10000, 10000), Math.Clamp(dy, -10000, 10000), 0, MOUSEEVENTF_MOVE)]);

    public static InputResult Button(MouseButton button, bool down) => Send([Mouse(0, 0, 0, button switch
    {
        MouseButton.Left => down ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_LEFTUP,
        MouseButton.Right => down ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_RIGHTUP,
        MouseButton.Middle => down ? MOUSEEVENTF_MIDDLEDOWN : MOUSEEVENTF_MIDDLEUP,
        _ => throw new ArgumentOutOfRangeException(nameof(button)),
    })]);

    /// <summary>Wheel in WHEEL_DELTA units (120 = one notch). dy &gt; 0 scrolls up, dx &gt; 0 scrolls right.</summary>
    public static InputResult Wheel(int dx, int dy)
    {
        var list = new List<INPUT>();
        if (dy != 0) list.Add(Mouse(0, 0, Math.Clamp(dy, -12000, 12000), MOUSEEVENTF_WHEEL));
        if (dx != 0) list.Add(Mouse(0, 0, Math.Clamp(dx, -12000, 12000), MOUSEEVENTF_HWHEEL));
        return list.Count == 0 ? new InputResult(true, 0, 0, 0) : Send(list.ToArray());
    }

    public static InputResult Key(ushort vk, bool down)
    {
        if (vk is 0 or > 0xFE) throw new ArgumentOutOfRangeException(nameof(vk));
        uint flags = (down ? 0 : KEYEVENTF_KEYUP) | (IsExtended(vk) ? KEYEVENTF_EXTENDEDKEY : 0);
        return Send([Keyboard(vk, 0, flags)]);
    }

    public static InputResult KeyPress(ushort vk)
    {
        uint ext = IsExtended(vk) ? KEYEVENTF_EXTENDEDKEY : 0;
        return Send([Keyboard(vk, 0, ext), Keyboard(vk, 0, ext | KEYEVENTF_KEYUP)]);
    }

    /// <summary>Types Unicode text with KEYEVENTF_UNICODE (UTF-16 units, surrogate pairs sent in order).</summary>
    public static InputResult Text(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        if (text.Length > MaxTextLength) throw new ArgumentException($"Text longer than {MaxTextLength} chars.", nameof(text));
        return Send(BuildTextInputs(text));
    }

    internal static INPUT[] BuildTextInputs(string text)
    {
        var inputs = new INPUT[text.Length * 2];
        for (int i = 0; i < text.Length; i++)
        {
            inputs[2 * i] = Keyboard(0, text[i], KEYEVENTF_UNICODE);
            inputs[2 * i + 1] = Keyboard(0, text[i], KEYEVENTF_UNICODE | KEYEVENTF_KEYUP);
        }
        return inputs;
    }

    public static int TextEventCount(string text) => BuildTextInputs(text).Length;

    private static bool IsExtended(ushort vk) => vk is
        0x21 or 0x22 or 0x23 or 0x24 or 0x25 or 0x26 or 0x27 or 0x28 or 0x2D or 0x2E // PgUp..Down, Ins, Del
        or 0x5B or 0x5C or 0x5D or 0x6F or 0x90 or 0xA3 or 0xA5 or 0x2C           // Win, Apps, Divide, NumLock, RCtrl, RAlt, PrintScreen
        or >= 0xA6 and <= 0xB7;                                                    // browser / volume / media keys

    private static InputResult Send(INPUT[] inputs)
    {
        uint sent = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
        int err = sent == inputs.Length ? 0 : Marshal.GetLastPInvokeError();
        return new InputResult(sent == inputs.Length, sent, (uint)inputs.Length, err);
    }

    private static INPUT Mouse(int dx, int dy, int data, uint flags) => new()
    {
        type = INPUT_MOUSE,
        U = new InputUnion { mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = unchecked((uint)data), dwFlags = flags } },
    };

    private static INPUT Keyboard(ushort vk, ushort scan, uint flags) => new()
    {
        type = INPUT_KEYBOARD,
        U = new InputUnion { ki = new KEYBDINPUT { wVk = vk, wScan = scan, dwFlags = flags } },
    };

    [StructLayout(LayoutKind.Sequential)]
    internal struct INPUT { public uint type; public InputUnion U; }

    [StructLayout(LayoutKind.Explicit)]
    internal struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct MOUSEINPUT { public int dx, dy; public uint mouseData, dwFlags, time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Sequential)]
    internal struct KEYBDINPUT { public ushort wVk, wScan; public uint dwFlags, time; public IntPtr dwExtraInfo; }

    [LibraryImport("user32.dll", SetLastError = true)]
    private static partial uint SendInput(uint count, [In] INPUT[] inputs, int size);
}

public static class VirtualKeys
{
    public const ushort VolumeMute = 0xAD, VolumeDown = 0xAE, VolumeUp = 0xAF;
    public const ushort MediaNext = 0xB0, MediaPrev = 0xB1, MediaStop = 0xB2, MediaPlayPause = 0xB3;
}
