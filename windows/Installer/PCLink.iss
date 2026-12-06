; PC Link for Windows - developer preview installer (Inno Setup 6).
; Built by scripts/build-installer.ps1, which stages the files in windows/Installer/Staging.
; Per-user install: no administrator rights, no service; the agent runs in a visible window.

#ifndef AppVersion
  #define AppVersion "0.1.0-preview.1"
#endif

[Setup]
AppId={{8E1C6C2A-5B7F-4F3E-9D0A-3C1B7A2F0D11}
AppName=PC Link
AppVersion={#AppVersion}
AppVerName=PC Link {#AppVersion}
AppPublisher=PC Link
AppPublisherURL=https://pclink-gamma.vercel.app
DefaultDirName={localappdata}\Programs\PC Link
DefaultGroupName=PC Link
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=Output
OutputBaseFilename=PCLink-Setup-{#AppVersion}
SetupIconFile=..\..\assets\icons\pclink.ico
UninstallDisplayIcon={app}\pclink.ico
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
LicenseFile=..\..\LICENSE
CloseApplications=force

[Languages]
Name: "ptbr"; MessagesFile: "compiler:Languages\BrazilianPortuguese.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
ptbr.StartWithWindows=Iniciar o PC Link junto com o Windows (janela minimizada)
en.StartWithWindows=Start PC Link with Windows (minimized window)
ptbr.StartupGroup=Inicialização:
en.StartupGroup=Startup:

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
; Opt-in and visible: see [Registry] (Task Manager > Startup apps), removed on uninstall.
Name: "startup"; Description: "{cm:StartWithWindows}"; GroupDescription: "{cm:StartupGroup}"

[Files]
Source: "Staging\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "..\..\assets\icons\pclink.ico"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
; PC Link starts directly (the agent is a windowless app and also starts the local server): no console window.
Name: "{group}\PC Link"; Filename: "{app}\Agent\PCLink.Agent.exe"; WorkingDir: "{app}"; IconFilename: "{app}\pclink.ico"
Name: "{group}\{cm:UninstallProgram,PC Link}"; Filename: "{uninstallexe}"
Name: "{userdesktop}\PC Link"; Filename: "{app}\Agent\PCLink.Agent.exe"; WorkingDir: "{app}"; \
  IconFilename: "{app}\pclink.ico"; Tasks: desktopicon
[Registry]
; Start with Windows: a value in HKCU\...\Run (listed in Task Manager > Startup apps, removed on uninstall).
; Not a Startup-folder shortcut: on the dev notebook Windows skipped that shortcut after a reboot.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "PC Link"; \
  ValueData: """{app}\Agent\PCLink.Agent.exe"" --background"; \
  Flags: uninsdeletevalue; Tasks: startup

[InstallDelete]
; Earlier versions used a Startup-folder shortcut.
Type: files; Name: "{userstartup}\PC Link.lnk"
; Earlier versions started PC Link through a PowerShell launcher in a console window.
Type: files; Name: "{app}\PCLink.ps1"

[Run]
; 0.9.9: PC Link runs right after installing, silent installs (updates) included, without waiting for the next sign-in.
; It is the same visible app (tray icon), started in the background; uninstalling stops it.
Filename: "{app}\Agent\PCLink.Agent.exe"; Parameters: "--background"; WorkingDir: "{app}"; Flags: nowait runasoriginaluser
; Interactive install: the last page offers to open the PC Link page (the running PC Link shows it).
Filename: "{app}\Agent\PCLink.Agent.exe"; WorkingDir: "{app}"; Description: "{cm:LaunchProgram,PC Link}"; Flags: postinstall nowait skipifsilent

[UninstallRun]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; \
  Parameters: "-NoProfile -ExecutionPolicy Bypass -Command ""Get-Process PCLink.Agent -ErrorAction SilentlyContinue | Stop-Process -Force; Get-CimInstance Win32_Process -Filter \""Name='java.exe'\"" | Where-Object {{ $_.ExecutablePath -like '{app}*' } | ForEach-Object {{ Stop-Process -Id $_.ProcessId -Force }"""; \
  Flags: runhidden; RunOnceId: "StopPCLink"

[UninstallDelete]
; The PC Link page's own browser profile and address file (created at run time).
Type: filesandordirs; Name: "{localappdata}\PCLink\page-profile"
Type: files; Name: "{localappdata}\PCLink\status-page.url"
