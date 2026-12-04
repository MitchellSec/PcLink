using System.Net;
using System.Net.Sockets;
using System.Text;

namespace PCLink.Core.Protocol;

/// <summary>
/// The connection code shown in the PC Link window (PROTOCOL.md "Connect by code"): 15 symbols of the pairing
/// alphabet, <c>XXXXX-XXXXX-XXXXX</c>. Symbols 1–7 carry the PC's IPv4 address (unsigned 32-bit, base 31, most
/// significant first); symbols 8–15 are the pairing or link code. The phone derives the server address from it.
/// </summary>
public static class ConnectionCode
{
    public const string Alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    public const int AddressLength = 7;
    public const int CodeLength = 8;
    public const int ServerPort = 18080;

    public static string Encode(IPAddress address, string code)
    {
        ArgumentNullException.ThrowIfNull(address);
        if (address.AddressFamily != AddressFamily.InterNetwork)
            throw new ArgumentException("Only IPv4 addresses fit in a connection code.", nameof(address));
        if (code is null || code.Length != CodeLength || code.Any(c => Alphabet.IndexOf(c) < 0))
            throw new ArgumentException("Not a pairing/link code.", nameof(code));

        byte[] b = address.GetAddressBytes();
        ulong n = ((ulong)b[0] << 24) | ((ulong)b[1] << 16) | ((ulong)b[2] << 8) | b[3];
        var digits = new char[AddressLength];
        for (int i = AddressLength - 1; i >= 0; i--)
        {
            digits[i] = Alphabet[(int)(n % (ulong)Alphabet.Length)];
            n /= (ulong)Alphabet.Length;
        }
        string raw = new string(digits) + code;
        return $"{raw[..5]}-{raw[5..10]}-{raw[10..]}";
    }

    /// <summary>Parses a typed code (dashes, spaces and case ignored). Returns false for anything malformed.</summary>
    public static bool TryDecode(string? text, out IPAddress? address, out string? code)
    {
        address = null;
        code = null;
        if (text is null) return false;
        var sb = new StringBuilder();
        foreach (char c in text.ToUpperInvariant())
            if (char.IsLetterOrDigit(c)) sb.Append(c);
        string raw = sb.ToString();
        if (raw.Length != AddressLength + CodeLength || raw.Any(c => Alphabet.IndexOf(c) < 0)) return false;

        ulong n = 0;
        foreach (char c in raw[..AddressLength]) n = n * (ulong)Alphabet.Length + (ulong)Alphabet.IndexOf(c);
        if (n > uint.MaxValue) return false;
        address = new IPAddress(new[] { (byte)(n >> 24), (byte)(n >> 16), (byte)(n >> 8), (byte)n });
        code = raw[AddressLength..];
        return true;
    }
}
