namespace PCLink.Security;

/// <summary>Processes that can never be killed remotely.</summary>
public static class ProtectedProcesses
{
    private static readonly HashSet<string> Names = new(StringComparer.OrdinalIgnoreCase)
    {
        "System", "Idle", "Registry", "Memory Compression", "Secure System",
        "smss", "csrss", "wininit", "winlogon", "lsass", "lsaiso", "services", "svchost",
        "fontdrvhost", "dwm", "LogonUI", "MsMpEng", "NisSrv", "SecurityHealthService", "sihost", "ctfmon", "explorer",
        "PCLink.Agent", "PCLink.SessionHost", "PCLink.Desktop",
    };

    public static IReadOnlyCollection<string> All => Names;

    public static string Normalize(string name)
    {
        name = name.Trim();
        return name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? name[..^4] : name;
    }

    public static bool IsProtected(int pid, string name) =>
        pid <= 4 || pid == Environment.ProcessId || Names.Contains(Normalize(name));
}
