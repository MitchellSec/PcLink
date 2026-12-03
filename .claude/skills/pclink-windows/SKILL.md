---
name: pclink-windows
description: Conventions for the PC Link Windows components (.NET 10, Windows Service agent, SessionHost, WinUI 3 desktop, IPC, DPAPI). Use when writing or reviewing code in windows/.
---
# Windows conventions
- Target `net10.0-windows10.0.19041.0` (Windows 10 2004+ / Windows 11). Nullable enabled, warnings as errors in libraries.
- Agent: `Microsoft.Extensions.Hosting.WindowsServices`, LocalSystem, logs to EventLog + rolling file in %ProgramData%\PCLink\logs (no secrets).
- Data dir %ProgramData%\PCLink with ACL SYSTEM+Administrators full, Users read on non-secret files only.
- SessionHost launch: WTSGetActiveConsoleSessionId → WTSQueryUserToken → DuplicateTokenEx → CreateEnvironmentBlock → CreateProcessAsUser; restart if the console session changes (SessionSwitch).
- IPC: NamedPipeServerStream with PipeSecurity; frame = 4-byte LE length + UTF-8 JSON; max 1 MiB; first frame must be `{"t":"auth","token":...}` compared in constant time.
- Never block the UI thread; MVVM with CommunityToolkit.Mvvm in Desktop.
- Strings in .resw (en-US, pt-BR).
## Validation
`dotnet build -c Release` and `dotnet test` green; manual install test on Windows 10 and 11 recorded.
