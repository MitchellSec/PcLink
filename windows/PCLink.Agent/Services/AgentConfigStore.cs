using System.Security.AccessControl;
using System.Security.Principal;
using System.Text.Json;
using PCLink.Core.Config;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Services;

/// <summary>Loads/saves agent.json atomically. Thread-safe; hands out a snapshot copy.</summary>
public sealed class AgentConfigStore
{
    private readonly Lock _lock = new();
    private readonly string _path;
    private AgentConfig _current;

    public AgentConfigStore(string? path = null)
    {
        _path = path ?? PcLinkPaths.ConfigFile;
        EnsureDataDirectory(Path.GetDirectoryName(_path)!);
        _current = Load();
    }

    public event Action? Changed;

    public AgentConfig Current { get { lock (_lock) return Clone(_current); } }

    public void Update(Action<AgentConfig> mutate)
    {
        lock (_lock)
        {
            var copy = Clone(_current);
            mutate(copy);
            Save(copy);
            _current = copy;
        }
        Changed?.Invoke();
    }

    private AgentConfig Load()
    {
        try
        {
            if (File.Exists(_path))
                return JsonSerializer.Deserialize<AgentConfig>(File.ReadAllText(_path), PcLinkJson.Options) ?? new AgentConfig();
        }
        catch (JsonException) { File.Copy(_path, _path + ".corrupt", overwrite: true); }
        var fresh = new AgentConfig();
        Save(fresh);
        return fresh;
    }

    private void Save(AgentConfig cfg)
    {
        string tmp = _path + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(cfg, PcLinkJson.Indented));
        File.Move(tmp, _path, overwrite: true);
    }

    private static AgentConfig Clone(AgentConfig c) =>
        JsonSerializer.Deserialize<AgentConfig>(JsonSerializer.SerializeToUtf8Bytes(c, PcLinkJson.Options), PcLinkJson.Options)!;

    /// <summary>%ProgramData%\PCLink: SYSTEM + Administrators full control, Users read (agent.json holds no secrets).</summary>
    private static void EnsureDataDirectory(string dir)
    {
        var di = Directory.CreateDirectory(dir);
        if (!Environment.IsPrivilegedProcess) return;
        try
        {
            var sec = new DirectorySecurity();
            sec.SetAccessRuleProtection(true, false);
            const InheritanceFlags inherit = InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit;
            sec.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.LocalSystemSid, null), FileSystemRights.FullControl, inherit, PropagationFlags.None, AccessControlType.Allow));
            sec.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null), FileSystemRights.FullControl, inherit, PropagationFlags.None, AccessControlType.Allow));
            sec.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(WellKnownSidType.BuiltinUsersSid, null), FileSystemRights.ReadAndExecute, inherit, PropagationFlags.None, AccessControlType.Allow));
            di.SetAccessControl(sec);
        }
        catch (UnauthorizedAccessException) { }
    }
}
