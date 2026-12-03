using PCLink.Core.Config;
using PCLink.Core.Protocol;

namespace PCLink.Agent.Commands;

/// <summary>Local decision for <c>session.request</c>. Backend checks are re-done here and never trusted alone.</summary>
public static class SessionPolicy
{
    public const string ReasonPaused = "REMOTE_ACCESS_PAUSED";
    public const string ReasonNoPermission = "PERMISSION_DENIED";
    public const string ReasonUnattended = "UNATTENDED_NOT_ALLOWED";
    public const string ReasonStreaming = "STREAMING_NOT_AVAILABLE";

    public static (bool Accept, string? Reason) Decide(SessionRequestPayload req, AgentConfig cfg, bool streamingAvailable)
    {
        if (cfg.RemoteAccessPaused) return (false, ReasonPaused);
        if (req.Permissions is null || !req.Permissions.Contains(Permission.RemoteControl)) return (false, ReasonNoPermission);
        var known = cfg.Permissions.FirstOrDefault(p => p.UserId == req.UserId);
        if (known is null) return (false, ReasonUnattended); // no local snapshot for this user => cannot confirm unattended access
        if (!known.Permissions.Contains(Permission.RemoteControl)) return (false, ReasonNoPermission);
        if (!cfg.AllowUnattended || !known.UnattendedAccess) return (false, ReasonUnattended);
        if (!streamingAvailable) return (false, ReasonStreaming);
        return (true, null);
    }
}
