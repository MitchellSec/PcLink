using System.Security.Cryptography;
using PCLink.Core.Config;
using PCLink.Security;

namespace PCLink.Agent.Services;

/// <summary>Device key pair (created on first use) and derived public identity.</summary>
public sealed class DeviceIdentity : IDisposable
{
    private readonly DeviceKeyStore _store;
    private readonly Lock _lock = new();
    private ECDsa? _key;

    public DeviceIdentity() : this(new DeviceKeyStore(PcLinkPaths.DeviceKeyFile, restrictAcl: Environment.IsPrivilegedProcess)) { }

    internal DeviceIdentity(DeviceKeyStore store) { _store = store; }

    internal bool KeyExists => _store.Exists;

    private ECDsa Key
    {
        get { lock (_lock) return _key ??= _store.LoadOrCreate(); }
    }

    public string PublicKeySpkiBase64 => DeviceKeyStore.ExportSpkiBase64(Key);
    public string Fingerprint => PCLink.Security.Fingerprint.Compute(DeviceKeyStore.ExportSpki(Key));
    public string Sign(string deviceId, string challenge) => DeviceAuth.Sign(Key, deviceId, challenge);

    /// <summary>Wipes the key (device revoked); a new one is generated for the next pairing.</summary>
    public void Reset()
    {
        lock (_lock) { _key?.Dispose(); _key = null; _store.Delete(); }
    }

    public void Dispose() { lock (_lock) _key?.Dispose(); }
}
