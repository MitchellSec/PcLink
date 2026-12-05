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

    public const string ReasonUnsupported = "UNSUPPORTED_SESSION";

    /// <summary>
    /// View-only live screen (0.6.0, RELAY): like a screenshot it needs no one at the PC, but the PC must not be paused and
    /// both the request and this PC's own copy of the owner's permissions must grant REMOTE_CONTROL. The PC shows a notice
    /// and a tray item to stop it while it runs. Control sessions (0.7.0) keep the unattended rule in <see cref="Decide"/>.
    /// </summary>
    public static (bool Accept, string? Reason) DecideView(SessionRequestPayload req, AgentConfig cfg)
    {
        if (cfg.RemoteAccessPaused) return (false, ReasonPaused);
        if (req.Kind != SessionKind.Desktop || req.ConnectionMethod != ConnectionMethod.Relay) return (false, ReasonUnsupported);
        if (req.Permissions is null || !req.Permissions.Contains(Permission.RemoteControl)) return (false, ReasonNoPermission);
        var known = cfg.Permissions.FirstOrDefault(p => p.UserId == req.UserId);
        if (known is null || !known.Permissions.Contains(Permission.RemoteControl)) return (false, ReasonNoPermission);
        return (true, null);
    }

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
