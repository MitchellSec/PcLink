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

    /// <summary>The PC's Tailscale, read from its own command line (<c>tailscale status --json</c>); null when unknown.</summary>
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
            string? ip = null, account = null, tailnet = null;
            if (root.TryGetProperty("Self", out var self) && self.ValueKind == JsonValueKind.Object)
            {
                if (self.TryGetProperty("TailscaleIPs", out var ips) && ips.ValueKind == JsonValueKind.Array)
                    ip = ips.EnumerateArray().Select(e => e.GetString()).FirstOrDefault(s => s is not null && s.Contains('.') && !s.Contains(':'));
                if (self.TryGetProperty("UserID", out var uid) && root.TryGetProperty("User", out var users)
                    && users.ValueKind == JsonValueKind.Object && users.TryGetProperty(uid.GetRawText(), out var user)
                    && user.TryGetProperty("LoginName", out var login) && login.ValueKind == JsonValueKind.String)
                    account = login.GetString();
            }
            if (root.TryGetProperty("CurrentTailnet", out var tn) && tn.ValueKind == JsonValueKind.Object
                && tn.TryGetProperty("Name", out var name) && name.ValueKind == JsonValueKind.String)
                tailnet = name.GetString();
            return state == "RUNNING" ? new TailscaleState(state, ip, account, tailnet) : new TailscaleState(state, null, account, tailnet);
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
