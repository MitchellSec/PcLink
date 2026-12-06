using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

/// <summary>What the PC tells its owner about itself (0.9.9, PROTOCOL.md device.state): lock screen, LAN, Tailscale.</summary>
public interface IPcFacts
{
    /// <summary>True on the lock screen, false when unlocked, null when Windows does not say.</summary>
    bool? Locked();

    /// <summary>LAN IPv4 addresses (interfaces with a default gateway), at most 8.</summary>
    IReadOnlyList<string> LanAddresses();

    /// <summary>The PC's Tailscale state and IPv4, read from <c>tailscale status --json</c> (never the account); null when unknown.</summary>
    Task<TailscaleState?> TailscaleAsync(CancellationToken ct);
}

public sealed partial class WindowsPcFacts : IPcFacts
{
    public bool? Locked()
    {
        // WTSSessionInfoEx: WTSINFOEXW { DWORD Level; WTSINFOEX_LEVEL1_W Data } — Data holds LARGE_INTEGERs, so it starts at
        // offset 8: SessionId at 8, SessionState at 12, SessionFlags at 16 (checked on the dev PC: 1, 0, 1 = unlocked).
        if (!WTSQuerySessionInformationW(IntPtr.Zero, -1, WtsSessionInfoEx, out IntPtr buffer, out int bytes)) return null;
        try
        {
            if (bytes < 20 || Marshal.ReadInt32(buffer, 0) != 1) return null;
            int flags = Marshal.ReadInt32(buffer, 16);
            return flags switch { WtsSessionStateLock => true, WtsSessionStateUnlock => false, _ => null };
        }
        finally { WTSFreeMemory(buffer); }
    }

    public IReadOnlyList<string> LanAddresses() =>
        ConnectionCodeDisplay.Addresses().Where(a => !a.IsTailscale).Select(a => a.Address.ToString()).Take(8).ToList();

    public async Task<TailscaleState?> TailscaleAsync(CancellationToken ct)
    {
        string exe = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Tailscale", "tailscale.exe");
        if (!File.Exists(exe)) return new TailscaleState("NOT_INSTALLED");
        // A fixed, read-only query of the installed Tailscale: no input from the phone reaches this command line.
        var psi = new ProcessStartInfo(exe)
        {
            ArgumentList = { "status", "--json" },
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            UseShellExecute = false,
            CreateNoWindow = true,
        };
        using var p = Process.Start(psi);
        if (p is null) return null;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(5));
        try
        {
            Task<string> stdout = p.StandardOutput.ReadToEndAsync(timeout.Token);
            _ = p.StandardError.ReadToEndAsync(timeout.Token);
            await p.WaitForExitAsync(timeout.Token).ConfigureAwait(false);
            return ParseStatus(await stdout.ConfigureAwait(false));
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            try { p.Kill(); } catch (InvalidOperationException) { }
            return null;
        }
    }

    /// <summary>Reads <c>tailscale status --json</c>. Pure, so it is unit-tested.</summary>
    public static TailscaleState? ParseStatus(string json)
    {
        try
        {
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            string? backend = root.TryGetProperty("BackendState", out var b) && b.ValueKind == JsonValueKind.String ? b.GetString() : null;
            string? state = backend switch
            {
                "Running" => "RUNNING",
                "Stopped" => "STOPPED",
                "NeedsLogin" or "NeedsMachineAuth" => "NEEDS_LOGIN",
                _ => null, // NoState / Starting: nothing to say yet
            };
            if (state is null) return null;
            // 0.9.11: only the state and the IPv4 (to find the PC from another network). The Tailscale account and tailnet
            // are not read or sent: the phone never needs them and they are personal.
            string? ip = null;
            if (state == "RUNNING" && root.TryGetProperty("Self", out var self) && self.ValueKind == JsonValueKind.Object
                && self.TryGetProperty("TailscaleIPs", out var ips) && ips.ValueKind == JsonValueKind.Array)
                ip = ips.EnumerateArray().Select(e => e.GetString()).FirstOrDefault(s => s is not null && s.Contains('.') && !s.Contains(':'));
            return new TailscaleState(state, ip, null, null);
        }
        catch (JsonException) { return null; }
    }

    private const int WtsSessionInfoEx = 25, WtsSessionStateLock = 0, WtsSessionStateUnlock = 1;

    [LibraryImport("wtsapi32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool WTSQuerySessionInformationW(IntPtr server, int sessionId, int infoClass, out IntPtr buffer, out int bytes);

    [LibraryImport("wtsapi32.dll")]
    private static partial void WTSFreeMemory(IntPtr memory);
}
