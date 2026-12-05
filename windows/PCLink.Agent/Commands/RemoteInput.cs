using System.Drawing;
using PCLink.Core.Protocol;
using PCLink.Input;

namespace PCLink.Agent.Commands;

/// <summary>Applies validated phone input to the PC. Behind an interface so routing is testable without moving the real mouse.</summary>
public interface IRemoteInput
{
    /// <returns>false when Windows refused it (secure desktop, UAC prompt, lock screen) or the monitor is gone.</returns>
    bool Apply(int monitorIndex, SessionInputPayload e);
}

/// <summary>What the phone may send (PROTOCOL.md: Live screen view → Control). Anything else is dropped.</summary>
public static class InputRules
{
    public const int MaxText = 256;
    public const int MaxWheel = 1200;
    public static readonly IReadOnlySet<string> Mods = new HashSet<string> { "CTRL", "SHIFT", "ALT" };

    private static readonly Dictionary<string, ushort> Named = new()
    {
        ["ENTER"] = 0x0D, ["BACKSPACE"] = 0x08, ["TAB"] = 0x09, ["ESCAPE"] = 0x1B, ["DELETE"] = 0x2E, ["SPACE"] = 0x20,
        ["LEFT"] = 0x25, ["UP"] = 0x26, ["RIGHT"] = 0x27, ["DOWN"] = 0x28, ["HOME"] = 0x24, ["END"] = 0x23,
        ["PAGE_UP"] = 0x21, ["PAGE_DOWN"] = 0x22, ["WIN"] = 0x5B,
    };

    /// <summary>Windows virtual-key code for an allowed key name, else null.</summary>
    public static ushort? Vk(string? key)
    {
        if (key is null) return null;
        if (Named.TryGetValue(key, out var vk)) return vk;
        if (key.Length == 1 && key[0] is >= 'A' and <= 'Z' or >= '0' and <= '9') return key[0];
        if (key.Length is 2 or 3 && key[0] == 'F' && int.TryParse(key.AsSpan(1), out int f) && f is >= 1 and <= 12) return (ushort)(0x6F + f);
        return null;
    }

    public static ushort ModVk(string mod) => mod switch { "CTRL" => 0x11, "SHIFT" => 0x10, _ => 0x12 };

    public static MouseButton? ButtonOf(string? b) => b switch
    {
        null or "left" => MouseButton.Left,
        "right" => MouseButton.Right,
        "middle" => MouseButton.Middle,
        _ => null,
    };

    private static bool Coord(double? v) => v is { } d && !double.IsNaN(d) && d is >= 0 and <= 1;

    public static bool Valid(SessionInputPayload e) => e.T switch
    {
        "mouse.move" => Coord(e.X) && Coord(e.Y),
        "mouse.click" => Coord(e.X) && Coord(e.Y) && ButtonOf(e.Button) is not null,
        "mouse.button" => ButtonOf(e.Button) is not null && e.Down is not null,
        "mouse.wheel" => e.Dy is { } dy && dy != 0 && Math.Abs(dy) <= MaxWheel,
        "key" => Vk(e.Key) is not null && (e.Mods ?? []).All(Mods.Contains) && (e.Mods?.Count ?? 0) <= 3,
        "text" => !string.IsNullOrEmpty(e.Text) && e.Text.Length <= MaxText,
        _ => false,
    };
}

/// <summary>SendInput on the chosen monitor, in physical pixels (the same coordinates the capture uses).</summary>
public sealed class WindowsRemoteInput : IRemoteInput
{
    public bool Apply(int monitorIndex, SessionInputPayload e) => WindowsQuickActions.WithPhysicalPixels(() =>
    {
        Rectangle? b = WindowsQuickActions.MonitorBounds(monitorIndex);
        if (b is not { } r) return false;
        var bounds = new ScreenRect(r.Left, r.Top, r.Width, r.Height);
        switch (e.T)
        {
            case "mouse.move":
                return InputInjector.MoveAbsolute(e.X!.Value, e.Y!.Value, bounds).Success;
            case "mouse.click":
            {
                var button = InputRules.ButtonOf(e.Button)!.Value;
                bool ok = InputInjector.MoveAbsolute(e.X!.Value, e.Y!.Value, bounds).Success;
                for (int i = 0; ok && i < (e.Double == true ? 2 : 1); i++)
                    ok = InputInjector.Button(button, true).Success && InputInjector.Button(button, false).Success;
                return ok;
            }
            case "mouse.button":
                return InputInjector.Button(InputRules.ButtonOf(e.Button)!.Value, e.Down!.Value).Success;
            case "mouse.wheel":
                return InputInjector.Wheel(0, e.Dy!.Value).Success;
            case "key":
            {
                var mods = (e.Mods ?? []).Distinct().Select(InputRules.ModVk).ToList();
                bool ok = true;
                foreach (var m in mods) ok &= InputInjector.Key(m, true).Success;
                ok &= InputInjector.KeyPress(InputRules.Vk(e.Key)!.Value).Success;
                foreach (var m in Enumerable.Reverse(mods)) InputInjector.Key(m, false); // always release
                return ok;
            }
            case "text":
                return InputInjector.Text(e.Text!).Success;
            default:
                return false;
        }
    });
}
