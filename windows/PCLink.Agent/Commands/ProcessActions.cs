using System.Diagnostics;
using PCLink.Agent.Interop;
using PCLink.Core.Protocol;
using PCLink.Security;

namespace PCLink.Agent.Commands;

/// <summary>
/// Process list/kill restricted to the interactive console session (the user's own apps). Services and system
/// processes are never listed as killable; the protected list is always enforced.
/// </summary>
internal static class ProcessActions
{
    public const int MaxListed = 250;

    public static async Task<ProcessListResult> ListAsync(CancellationToken ct)
    {
        uint session = UserSession.ConsoleSessionId;
        var procs = Process.GetProcesses().Where(p => SafeSession(p) == session).ToList();
        var t0 = procs.ToDictionary(p => p.Id, CpuTime);
        var sw = Stopwatch.StartNew();
        await Task.Delay(500, ct).ConfigureAwait(false);
        double elapsedMs = sw.Elapsed.TotalMilliseconds;
        var list = new List<ProcessInfoDto>();
        foreach (var p in procs)
        {
            using (p)
            {
                double? cpu = null;
                var c1 = CpuTime(p);
                if (t0[p.Id] is { } a && c1 is { } b && b >= a)
                    cpu = Math.Round((b - a).TotalMilliseconds / (elapsedMs * Environment.ProcessorCount) * 100.0, 1);
                long? mem = null;
                try { if (!p.HasExited) mem = p.WorkingSet64; } catch (Exception ex) when (ex is InvalidOperationException or System.ComponentModel.Win32Exception) { }
                string name = p.ProcessName;
                list.Add(new ProcessInfoDto(p.Id, name, cpu, mem, "running", ProtectedProcesses.IsProtected(p.Id, name)));
            }
        }
        var ordered = list.OrderByDescending(x => x.CpuPercent ?? 0).ThenByDescending(x => x.MemoryBytes ?? 0).ToList();
        return new ProcessListResult(ordered.Take(MaxListed).ToList(), ordered.Count > MaxListed);
    }

    public static void Kill(ProcessKillParams p)
    {
        if (ProtectedProcesses.IsProtected(p.Pid, p.Name)) throw new CommandFailedException("PROCESS_PROTECTED", "This process is protected and cannot be terminated.");
        Process proc;
        try { proc = Process.GetProcessById(p.Pid); }
        catch (ArgumentException) { throw new CommandFailedException(ErrorCodes.NotFound, "Process not found."); }
        using (proc)
        {
            if (!string.Equals(ProtectedProcesses.Normalize(proc.ProcessName), ProtectedProcesses.Normalize(p.Name), StringComparison.OrdinalIgnoreCase))
                throw new CommandFailedException(ErrorCodes.Conflict, "Process name no longer matches the pid.");
            if (ProtectedProcesses.IsProtected(proc.Id, proc.ProcessName)) throw new CommandFailedException("PROCESS_PROTECTED", "This process is protected.");
            if (SafeSession(proc) != UserSession.ConsoleSessionId)
                throw new CommandFailedException(ErrorCodes.PermissionDenied, "Only processes in the interactive user session can be terminated.");
            proc.Kill(entireProcessTree: false);
            if (!proc.WaitForExit(5000)) throw new CommandFailedException("TIMEOUT", "Process did not exit within 5 s.");
        }
    }

    private static TimeSpan? CpuTime(Process p)
    {
        try { return p.TotalProcessorTime; } catch (Exception) { return null; }
    }

    private static uint SafeSession(Process p)
    {
        try { return (uint)p.SessionId; } catch (Exception) { return uint.MaxValue; }
    }
}

internal sealed class CommandFailedException(string code, string message) : Exception(message)
{
    public string Code { get; } = code;
}
