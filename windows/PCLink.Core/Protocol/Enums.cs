namespace PCLink.Core.Protocol;

// Enum members are serialized SNAKE_CASE_UPPER (e.g. PowerShutdown -> "POWER_SHUTDOWN"), matching PROTOCOL.md.

public enum Permission { Monitor, RemoteControl, Files, Clipboard, Processes, Power, Media, Screenshot, Gamepad }

public enum CommandType
{
    PowerShutdown, PowerRestart, PowerSleep, PowerLock,
    WakeOnLan,
    ProcessList, ProcessKill,
    AppList, AppLaunch,
    MediaKey, MediaSetVolume, MediaInfo,
    Screenshot,
    MonitorList,
    ClipboardSet, ClipboardGet,
    FileList, FileRead, FileWrite,
}

public enum CommandStatus { Pending, Received, Running, Succeeded, Failed, Expired, Cancelled }

public enum PairingStatus { Pending, Confirmed, Expired, Locked }

public enum SessionKind { Desktop, Game, Files }

public enum ConnectionMethod { Webrtc, Tailscale, Relay }

public enum MediaKey { PlayPause, Next, Previous, Stop, VolumeUp, VolumeDown, Mute }

public enum GpuKind { Integrated, Dedicated }

public enum DiskHealth { Ok, Warning, Unknown }

public static class CommandPermissions
{
    /// <summary>Permission required per command type (PROTOCOL.md §Commands table).</summary>
    public static Permission Required(CommandType type) => type switch
    {
        CommandType.PowerShutdown or CommandType.PowerRestart or CommandType.PowerSleep or CommandType.PowerLock
            or CommandType.WakeOnLan => Permission.Power,
        CommandType.ProcessList or CommandType.ProcessKill or CommandType.AppList or CommandType.AppLaunch => Permission.Processes,
        CommandType.MediaKey or CommandType.MediaSetVolume or CommandType.MediaInfo => Permission.Media,
        CommandType.Screenshot => Permission.Screenshot,
        CommandType.MonitorList => Permission.Monitor,
        CommandType.ClipboardSet or CommandType.ClipboardGet => Permission.Clipboard,
        CommandType.FileList or CommandType.FileRead or CommandType.FileWrite => Permission.Files,
        _ => throw new ArgumentOutOfRangeException(nameof(type)),
    };
}
