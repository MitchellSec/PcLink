using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Principal;

namespace PCLink.Security;

/// <summary>
/// ECDSA P-256 device identity key. The PKCS#8 private key is protected with DPAPI (LocalMachine scope) and stored in
/// a file whose DACL only grants SYSTEM and Administrators (inheritance removed).
/// </summary>
public sealed class DeviceKeyStore(string path, bool restrictAcl = true)
{
    private static readonly byte[] Entropy = "PCLink.DeviceKey.v1"u8.ToArray();

    public string Path { get; } = path;

    public bool Exists => File.Exists(Path);

    public ECDsa LoadOrCreate()
    {
        if (File.Exists(Path)) return Load();
        var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        Save(key);
        return key;
    }

    public ECDsa Load()
    {
        byte[] protectedBytes = File.ReadAllBytes(Path);
        byte[] pkcs8 = ProtectedData.Unprotect(protectedBytes, Entropy, DataProtectionScope.LocalMachine);
        try
        {
            var key = ECDsa.Create();
            key.ImportPkcs8PrivateKey(pkcs8, out _);
            if (key.KeySize != 256) throw new CryptographicException("Device key is not P-256.");
            return key;
        }
        finally { CryptographicOperations.ZeroMemory(pkcs8); }
    }

    public void Save(ECDsa key)
    {
        Directory.CreateDirectory(System.IO.Path.GetDirectoryName(System.IO.Path.GetFullPath(Path))!);
        byte[] pkcs8 = key.ExportPkcs8PrivateKey();
        try
        {
            byte[] blob = ProtectedData.Protect(pkcs8, Entropy, DataProtectionScope.LocalMachine);
            string tmp = Path + ".tmp";
            File.WriteAllBytes(tmp, blob);
            if (restrictAcl) ApplyRestrictiveAcl(tmp);
            File.Move(tmp, Path, overwrite: true);
        }
        finally { CryptographicOperations.ZeroMemory(pkcs8); }
    }

    /// <summary>Removes the key (used when the backend revokes the device).</summary>
    public void Delete()
    {
        if (File.Exists(Path)) File.Delete(Path);
    }

    public static void ApplyRestrictiveAcl(string file)
    {
        var security = new FileSecurity();
        security.SetAccessRuleProtection(isProtected: true, preserveInheritance: false);
        var system = new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null);
        var admins = new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null);
        security.AddAccessRule(new FileSystemAccessRule(system, FileSystemRights.FullControl, AccessControlType.Allow));
        security.AddAccessRule(new FileSystemAccessRule(admins, FileSystemRights.FullControl, AccessControlType.Allow));
        new FileInfo(file).SetAccessControl(security);
    }

    public static byte[] ExportSpki(ECDsa key) => key.ExportSubjectPublicKeyInfo();

    public static string ExportSpkiBase64(ECDsa key) => Convert.ToBase64String(ExportSpki(key));
}
