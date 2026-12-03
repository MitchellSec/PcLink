using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace PCLink.Agent.Commands;

public static class WakeOnLan
{
    /// <summary>Magic packet: 6 x 0xFF followed by the MAC repeated 16 times (102 bytes).</summary>
    public static byte[] BuildMagicPacket(string mac)
    {
        string hex = new(mac.Where(Uri.IsHexDigit).ToArray());
        if (hex.Length != 12 || mac.Count(c => !Uri.IsHexDigit(c) && c != ':' && c != '-') > 0)
            throw new FormatException("Invalid MAC address.");
        byte[] macBytes = Convert.FromHexString(hex);
        var packet = new byte[6 + 16 * 6];
        for (int i = 0; i < 6; i++) packet[i] = 0xFF;
        for (int r = 0; r < 16; r++) macBytes.CopyTo(packet, 6 + r * 6);
        return packet;
    }

    /// <summary>Sends to the limited broadcast and to each up IPv4 interface's directed broadcast, UDP port 9.</summary>
    public static async Task<int> SendAsync(IEnumerable<string> macs, CancellationToken ct)
    {
        var targets = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (nic.OperationalStatus != OperationalStatus.Up || nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            foreach (var ua in nic.GetIPProperties().UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask is null) continue;
                byte[] ip = ua.Address.GetAddressBytes(), mask = ua.IPv4Mask.GetAddressBytes();
                targets.Add(new IPAddress(ip.Select((b, i) => (byte)(b | ~mask[i])).ToArray()));
            }
        }
        using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        int sent = 0;
        foreach (var mac in macs)
        {
            byte[] packet = BuildMagicPacket(mac);
            foreach (var t in targets)
            {
                try { await udp.SendAsync(packet, new IPEndPoint(t, 9), ct).ConfigureAwait(false); sent++; }
                catch (SocketException) { }
            }
        }
        return sent;
    }
}
