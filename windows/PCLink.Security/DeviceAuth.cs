using System.Security.Cryptography;
using System.Text;

namespace PCLink.Security;

/// <summary>Device challenge signature: base64 DER ECDSA-SHA256 over UTF-8 "pclink-device-auth:v1:{deviceId}:{challenge}".</summary>
public static class DeviceAuth
{
    public static byte[] BuildMessage(string deviceId, string challenge) =>
        Encoding.UTF8.GetBytes($"pclink-device-auth:v1:{deviceId}:{challenge}");

    public static string Sign(ECDsa key, string deviceId, string challenge) =>
        Convert.ToBase64String(key.SignData(BuildMessage(deviceId, challenge), HashAlgorithmName.SHA256,
            DSASignatureFormat.Rfc3279DerSequence));

    public static bool Verify(ReadOnlySpan<byte> spki, string deviceId, string challenge, string signatureBase64)
    {
        using var pub = ECDsa.Create();
        pub.ImportSubjectPublicKeyInfo(spki, out _);
        return pub.VerifyData(BuildMessage(deviceId, challenge), Convert.FromBase64String(signatureBase64),
            HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
    }
}
