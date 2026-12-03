using System.ComponentModel;
using System.Runtime.InteropServices;
using PCLink.Agent.Interop;

namespace PCLink.Agent.Commands;

internal static class PowerActions
{
    /// <summary>Shutdown/restart through InitiateSystemShutdownEx (shows the standard Windows countdown when delay &gt; 0).</summary>
    public static void ShutdownOrRestart(bool restart, int delaySeconds)
    {
        Privileges.Enable(Privileges.SeShutdown);
        string message = restart ? "PC Link: restart requested from a paired phone." : "PC Link: shutdown requested from a paired phone.";
        if (!Win32.InitiateSystemShutdownEx(null, message, (uint)Math.Clamp(delaySeconds, 0, 600), forceAppsClosed: false, reboot: restart,
                Win32.SHTDN_REASON_MAJOR_OTHER | Win32.SHTDN_REASON_MINOR_OTHER | Win32.SHTDN_REASON_FLAG_PLANNED))
            throw new Win32Exception(Marshal.GetLastPInvokeError());
    }

    public static void Sleep()
    {
        Privileges.Enable(Privileges.SeShutdown);
        if (!Win32.SetSuspendState(hibernate: false, force: false, disableWakeEvent: false))
            throw new Win32Exception(Marshal.GetLastPInvokeError());
    }
}
