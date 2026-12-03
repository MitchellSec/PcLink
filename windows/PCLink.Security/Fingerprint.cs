using System.Security.Cryptography;
using System.Text;

namespace PCLink.Security;

/// <summary>PROTOCOL.md: first 16 bytes of SHA-256(SPKI DER), upper-case hex, 8 groups of 4 joined by '-'.</summary>
public static class Fingerprint
{
    public static string Compute(ReadOnlySpan<byte> spkiDer)
    {
        Span<byte> hash = stackalloc byte[32];
        SHA256.HashData(spkiDer, hash);
        string hex = Convert.ToHexString(hash[..16]);
        var sb = new StringBuilder(39);
        for (int i = 0; i < 32; i += 4)
        {
            if (i > 0) sb.Append('-');
            sb.Append(hex, i, 4);
        }
        return sb.ToString();
    }
}
