using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;

namespace PCLink.Agent.Interop;

internal static class Privileges
{
    public const string SeShutdown = "SeShutdownPrivilege";

    public static void Enable(string name)
    {
        if (!Win32.OpenProcessToken(Process.GetCurrentProcess().Handle, Win32.TOKEN_ADJUST_PRIVILEGES | Win32.TOKEN_QUERY, out var token))
            throw new Win32Exception(Marshal.GetLastPInvokeError());
        try
        {
            if (!Win32.LookupPrivilegeValue(null, name, out long luid)) throw new Win32Exception(Marshal.GetLastPInvokeError());
            var tp = new Win32.TOKEN_PRIVILEGES { PrivilegeCount = 1, Luid = luid, Attributes = Win32.SE_PRIVILEGE_ENABLED };
            if (!Win32.AdjustTokenPrivileges(token, false, ref tp, 0, IntPtr.Zero, IntPtr.Zero)) throw new Win32Exception(Marshal.GetLastPInvokeError());
            int err = Marshal.GetLastPInvokeError();
            if (err == 1300) throw new Win32Exception(err, $"{name} is not held by this account."); // ERROR_NOT_ALL_ASSIGNED
        }
        finally { Win32.CloseHandle(token); }
    }
}
