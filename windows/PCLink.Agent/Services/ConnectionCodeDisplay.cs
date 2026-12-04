using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

/// <summary>An IPv4 address the phone can use to reach this PC's server.</summary>
public sealed record LocalAddress(IPAddress Address, bool IsTailscale);

/// <summary>
/// Shows the connection code(s) in the visible PC Link window: one per address the phone may use (home Wi-Fi /
/// Tailscale). Only written when the agent runs in an interactive console; as a service there is no window.
/// </summary>
public static class ConnectionCodeDisplay
{
    private static readonly object Gate = new();

    /// <summary>IPv4 addresses on interfaces that are up: LAN ones (with a default gateway) and Tailscale (100.64.0.0/10).</summary>
    public static IReadOnlyList<LocalAddress> Addresses()
    {
        var result = new List<LocalAddress>();
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up || nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
            IPInterfaceProperties props;
            try { props = nic.GetIPProperties(); } catch (NetworkInformationException) { continue; }
            bool hasGateway = props.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any));
            foreach (var ua in props.UnicastAddresses)
            {
                var ip = ua.Address;
                if (ip.AddressFamily != AddressFamily.InterNetwork || IPAddress.IsLoopback(ip)) continue;
                bool tailscale = IsTailscale(ip);
                if (tailscale || hasGateway) result.Add(new LocalAddress(ip, tailscale));
            }
        }
        return result.DistinctBy(a => a.Address).OrderBy(a => a.IsTailscale).ToList();
    }

    public static bool IsTailscale(IPAddress ip)
    {
        byte[] b = ip.GetAddressBytes();
        return b.Length == 4 && b[0] == 100 && (b[1] & 0xC0) == 64;
    }

    private static string? _pageUrl;

    /// <summary>The PC Link page is up: the codes are shown there, the console only says where to find them.</summary>
    public static void UsePage(string url)
    {
        lock (Gate) _pageUrl = url;
        if (!Environment.UserInteractive || Console.IsOutputRedirected) return;
        bool pt = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";
        lock (Gate)
        {
            var previous = Console.ForegroundColor;
            Console.ForegroundColor = ConsoleColor.Green;
            Console.WriteLine();
            Console.WriteLine(pt
                ? "  O código de conexão aparece na página do PC Link. Para abrir de novo, clique no ícone PC Link."
                : "  The connection code is on the PC Link page. To open it again, click the PC Link icon.");
            Console.ForegroundColor = previous;
            Console.WriteLine();
        }
    }

    public static void Show(string code, DateTimeOffset expiresAt, string fingerprint, IReadOnlyList<LocalAddress> addresses)
    {
        if (!Environment.UserInteractive || Console.IsOutputRedirected) return;
        bool pt = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "pt";
        lock (Gate)
        {
            if (_pageUrl is not null) return;
            var previous = Console.ForegroundColor;
            try
            {
                Console.WriteLine();
                Console.ForegroundColor = ConsoleColor.Green;
                Console.WriteLine(pt ? "  CÓDIGO DE CONEXÃO — digite no app PC Link do celular:" : "  CONNECTION CODE — type it in the PC Link phone app:");
                if (addresses.Count == 0)
                {
                    Console.ForegroundColor = ConsoleColor.Yellow;
                    Console.WriteLine(pt ? "      (sem rede: conecte o PC ao Wi-Fi e reabra o PC Link)" : "      (no network: connect the PC to Wi-Fi and reopen PC Link)");
                }
                foreach (var a in addresses)
                {
                    Console.ForegroundColor = ConsoleColor.White;
                    Console.Write("      " + ConnectionCode.Encode(a.Address, code));
                    Console.ForegroundColor = ConsoleColor.DarkGray;
                    Console.WriteLine(a.IsTailscale
                        ? (pt ? "   (qualquer rede, com Tailscale)" : "   (any network, with Tailscale)")
                        : (pt ? $"   (mesma rede Wi-Fi, {a.Address})" : $"   (same Wi-Fi, {a.Address})"));
                }
                Console.ForegroundColor = ConsoleColor.Gray;
                string until = expiresAt.ToLocalTime().ToString("HH:mm", CultureInfo.CurrentCulture);
                Console.WriteLine(pt
                    ? $"  Vale até {until} e uma única vez; um novo aparece sozinho. Impressão digital: {fingerprint}"
                    : $"  Valid until {until}, once; a new one appears by itself. Fingerprint: {fingerprint}");
                Console.WriteLine();
            }
            finally { Console.ForegroundColor = previous; }
        }
    }
}
