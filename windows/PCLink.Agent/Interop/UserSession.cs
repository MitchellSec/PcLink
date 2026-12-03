using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Principal;
using System.Text;

namespace PCLink.Agent.Interop;

/// <summary>The interactive console session the SessionHost must run in.</summary>
internal sealed class UserSessionToken : IDisposable
{
    public uint SessionId { get; init; }
    public SecurityIdentifier UserSid { get; init; } = null!;
    /// <summary>Primary token of the logged-on user (null in development mode = launch as the current user).</summary>
    public IntPtr PrimaryToken { get; set; }

    public void Dispose()
    {
        if (PrimaryToken != IntPtr.Zero) { Win32.CloseHandle(PrimaryToken); PrimaryToken = IntPtr.Zero; }
    }
}

internal static class UserSession
{
    public static bool IsLocalSystem
    {
        get { using var id = WindowsIdentity.GetCurrent(); return id.IsSystem; }
    }

    /// <summary>Console session id, or the current process session when not running as a service.</summary>
    public static uint ConsoleSessionId => IsLocalSystem ? Win32.WTSGetActiveConsoleSessionId() : (uint)Process.GetCurrentProcess().SessionId;

    /// <summary>SID of the user logged on to the console (no privilege needed), or null.</summary>
    public static SecurityIdentifier? ConsoleUserSid()
    {
        if (!IsLocalSystem) { using var me = WindowsIdentity.GetCurrent(); return me.User; }
        uint session = Win32.WTSGetActiveConsoleSessionId();
        if (session == Win32.INVALID_SESSION) return null;
        string? user = QueryString(session, Win32.WTSUserName), domain = QueryString(session, Win32.WTSDomainName);
        if (string.IsNullOrEmpty(user)) return null;
        try { return (SecurityIdentifier)new NTAccount(domain ?? "", user).Translate(typeof(SecurityIdentifier)); }
        catch (Exception ex) when (ex is IdentityNotMappedException or SystemException) { return null; }
    }

    private static string? QueryString(uint session, int cls)
    {
        if (!Win32.WTSQuerySessionInformationW(IntPtr.Zero, session, cls, out var buf, out _)) return null;
        try { return Marshal.PtrToStringUni(buf); } finally { Win32.WTSFreeMemory(buf); }
    }

    /// <summary>Acquires the console user's token (service mode) or describes the current user (dev mode).</summary>
    public static UserSessionToken Acquire()
    {
        if (!IsLocalSystem)
        {
            using var me = WindowsIdentity.GetCurrent();
            return new UserSessionToken { SessionId = (uint)Process.GetCurrentProcess().SessionId, UserSid = me.User! };
        }
        uint session = Win32.WTSGetActiveConsoleSessionId();
        if (session == Win32.INVALID_SESSION) throw new InvalidOperationException("No active console session.");
        if (!Win32.WTSQueryUserToken(session, out var userToken))
            throw new InvalidOperationException("No interactive user is logged on.", new Win32Exception(Marshal.GetLastPInvokeError()));
        try
        {
            if (!Win32.DuplicateTokenEx(userToken, Win32.MAXIMUM_ALLOWED, IntPtr.Zero, Win32.SecurityImpersonation, Win32.TokenPrimary, out var primary))
                throw new Win32Exception(Marshal.GetLastPInvokeError());
            using var id = new WindowsIdentity(primary);
            return new UserSessionToken { SessionId = session, UserSid = id.User!, PrimaryToken = primary };
        }
        finally { Win32.CloseHandle(userToken); }
    }

    /// <summary>
    /// Starts <paramref name="exe"/> in the user's session. <paramref name="stdinPayload"/> (the per-launch IPC secret) is
    /// written to the child's stdin through an anonymous pipe that is the only handle the child inherits.
    /// </summary>
    public static Process Launch(UserSessionToken session, string exe, string stdinPayload)
    {
        if (session.PrimaryToken == IntPtr.Zero)
        {
            var psi = new ProcessStartInfo(exe) { UseShellExecute = false, RedirectStandardInput = true, CreateNoWindow = true };
            var p = Process.Start(psi) ?? throw new InvalidOperationException("Failed to start SessionHost.");
            p.StandardInput.WriteLine(stdinPayload);
            p.StandardInput.Close();
            return p;
        }

        var sa = new Win32.SECURITY_ATTRIBUTES { nLength = Marshal.SizeOf<Win32.SECURITY_ATTRIBUTES>(), bInheritHandle = 1 };
        if (!Win32.CreatePipe(out var readEnd, out var writeEnd, ref sa, 0)) throw new Win32Exception(Marshal.GetLastPInvokeError());
        Win32.SetHandleInformation(writeEnd, Win32.HANDLE_FLAG_INHERIT, 0);
        IntPtr env = IntPtr.Zero, attrList = IntPtr.Zero, handleBuf = IntPtr.Zero;
        try
        {
            if (!Win32.CreateEnvironmentBlock(out env, session.PrimaryToken, false)) throw new Win32Exception(Marshal.GetLastPInvokeError());

            IntPtr size = IntPtr.Zero;
            Win32.InitializeProcThreadAttributeList(IntPtr.Zero, 1, 0, ref size);
            attrList = Marshal.AllocHGlobal(size);
            if (!Win32.InitializeProcThreadAttributeList(attrList, 1, 0, ref size)) throw new Win32Exception(Marshal.GetLastPInvokeError());
            handleBuf = Marshal.AllocHGlobal(IntPtr.Size);
            Marshal.WriteIntPtr(handleBuf, readEnd);
            if (!Win32.UpdateProcThreadAttribute(attrList, 0, Win32.PROC_THREAD_ATTRIBUTE_HANDLE_LIST, handleBuf, IntPtr.Size, IntPtr.Zero, IntPtr.Zero))
                throw new Win32Exception(Marshal.GetLastPInvokeError());

            var si = new Win32.STARTUPINFOEX();
            si.StartupInfo.cb = Marshal.SizeOf<Win32.STARTUPINFOEX>();
            si.StartupInfo.lpDesktop = @"winsta0\default";
            si.StartupInfo.dwFlags = Win32.STARTF_USESTDHANDLES;
            si.StartupInfo.hStdInput = readEnd;
            si.lpAttributeList = attrList;
            var cmd = new StringBuilder($"\"{exe}\"");
            if (!Win32.CreateProcessAsUserW(session.PrimaryToken, exe, cmd, IntPtr.Zero, IntPtr.Zero, true,
                    Win32.CREATE_UNICODE_ENVIRONMENT | Win32.CREATE_NO_WINDOW | Win32.EXTENDED_STARTUPINFO_PRESENT,
                    env, Path.GetDirectoryName(exe), ref si, out var pi))
                throw new Win32Exception(Marshal.GetLastPInvokeError());
            Win32.CloseHandle(pi.hThread);
            var process = Process.GetProcessById(pi.dwProcessId);
            Win32.CloseHandle(pi.hProcess);
            Win32.CloseHandle(readEnd); readEnd = IntPtr.Zero;
            using (var fs = new FileStream(Win32.OwnHandle(writeEnd), FileAccess.Write)) // closes writeEnd
            {
                writeEnd = IntPtr.Zero;
                fs.Write(Encoding.UTF8.GetBytes(stdinPayload + "\n"));
            }
            return process;
        }
        finally
        {
            if (readEnd != IntPtr.Zero) Win32.CloseHandle(readEnd);
            if (writeEnd != IntPtr.Zero) Win32.CloseHandle(writeEnd);
            if (env != IntPtr.Zero) Win32.DestroyEnvironmentBlock(env);
            if (attrList != IntPtr.Zero) { Win32.DeleteProcThreadAttributeList(attrList); Marshal.FreeHGlobal(attrList); }
            if (handleBuf != IntPtr.Zero) Marshal.FreeHGlobal(handleBuf);
        }
    }
}
