using System.Security.Cryptography;
using System.Text;
using PCLink.Security;

namespace PCLink.Tests.Security;

public class DeviceAuthTests
{
    private const string DeviceId = "6f1c2b9e-1c1a-4d7e-9a43-1f0c6f3a9b11";
    private const string Challenge = "q3x9Zk1Lw0b2";

    [Fact]
    public void MessageFormatMatchesProtocol()
    {
        Assert.Equal($"pclink-device-auth:v1:{DeviceId}:{Challenge}",
            Encoding.UTF8.GetString(DeviceAuth.BuildMessage(DeviceId, Challenge)));
    }

    [Fact]
    public void SignatureVerifiesWithMatchingSpki()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        string sig = DeviceAuth.Sign(key, DeviceId, Challenge);
        Assert.True(DeviceAuth.Verify(key.ExportSubjectPublicKeyInfo(), DeviceId, Challenge, sig));
    }

    [Fact]
    public void SignatureIsDerEncoded()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        byte[] sig = Convert.FromBase64String(DeviceAuth.Sign(key, DeviceId, Challenge));
        Assert.Equal(0x30, sig[0]); // ASN.1 SEQUENCE, what the Java backend expects
    }

    [Theory]
    [InlineData("other-device", Challenge)]
    [InlineData(DeviceId, "other-challenge")]
    public void SignatureDoesNotVerifyForOtherDeviceOrChallenge(string deviceId, string challenge)
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        string sig = DeviceAuth.Sign(key, DeviceId, Challenge);
        Assert.False(DeviceAuth.Verify(key.ExportSubjectPublicKeyInfo(), deviceId, challenge, sig));
    }

    [Fact]
    public void SignatureDoesNotVerifyWithAnotherKey()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        using var other = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        string sig = DeviceAuth.Sign(key, DeviceId, Challenge);
        Assert.False(DeviceAuth.Verify(other.ExportSubjectPublicKeyInfo(), DeviceId, Challenge, sig));
    }
}

public class FingerprintTests
{
    [Fact]
    public void FormatIsEightUpperHexGroups()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        string fp = Fingerprint.Compute(key.ExportSubjectPublicKeyInfo());
        Assert.Matches("^[0-9A-F]{4}(-[0-9A-F]{4}){7}$", fp);
    }

    [Fact]
    public void IsFirst16BytesOfSha256()
    {
        byte[] spki = Encoding.ASCII.GetBytes("abc");
        // SHA-256("abc") = ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad
        Assert.Equal("BA78-16BF-8F01-CFEA-4141-40DE-5DAE-2223", Fingerprint.Compute(spki));
    }
}

public class DeviceKeyStoreTests
{
    [Fact]
    public void LoadOrCreatePersistsTheSameKey()
    {
        using var dir = new TempDir();
        var store = new DeviceKeyStore(dir.Combine("device.key"), restrictAcl: false);
        Assert.False(store.Exists);
        using var created = store.LoadOrCreate();
        Assert.True(store.Exists);
        using var loaded = store.LoadOrCreate();
        Assert.Equal(created.ExportSubjectPublicKeyInfo(), loaded.ExportSubjectPublicKeyInfo());
        Assert.Equal(256, loaded.KeySize);
    }

    [Fact]
    public void FileIsNotPlainPkcs8()
    {
        using var dir = new TempDir();
        var store = new DeviceKeyStore(dir.Combine("device.key"), restrictAcl: false);
        using var key = store.LoadOrCreate();
        byte[] pkcs8 = key.ExportPkcs8PrivateKey();
        byte[] onDisk = File.ReadAllBytes(store.Path);
        Assert.NotEqual(pkcs8, onDisk);
        Assert.Equal(-1, IndexOf(onDisk, pkcs8[^32..])); // the raw private scalar never appears on disk
    }

    [Fact]
    public void DeleteRemovesKeyAndNextCreateIsDifferent()
    {
        using var dir = new TempDir();
        var store = new DeviceKeyStore(dir.Combine("device.key"), restrictAcl: false);
        byte[] first;
        using (var k = store.LoadOrCreate()) first = k.ExportSubjectPublicKeyInfo();
        store.Delete();
        Assert.False(store.Exists);
        using var second = store.LoadOrCreate();
        Assert.NotEqual(first, second.ExportSubjectPublicKeyInfo());
    }

    [Fact]
    public void TamperedFileFailsToLoad()
    {
        using var dir = new TempDir();
        var store = new DeviceKeyStore(dir.Combine("device.key"), restrictAcl: false);
        store.LoadOrCreate().Dispose();
        byte[] blob = File.ReadAllBytes(store.Path);
        blob[^1] ^= 0xFF;
        File.WriteAllBytes(store.Path, blob);
        Assert.ThrowsAny<CryptographicException>(() => store.Load());
    }

    private static int IndexOf(byte[] haystack, byte[] needle)
    {
        for (int i = 0; i <= haystack.Length - needle.Length; i++)
            if (haystack.AsSpan(i, needle.Length).SequenceEqual(needle)) return i;
        return -1;
    }
}
