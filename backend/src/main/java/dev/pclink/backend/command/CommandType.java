package dev.pclink.backend.command;

import dev.pclink.backend.device.Permission;

/** Command types of protocol v1 and the permission each one needs (PROTOCOL.md §1 Commands). */
public enum CommandType {
    POWER_SHUTDOWN(Permission.POWER, true),
    POWER_RESTART(Permission.POWER, true),
    POWER_SLEEP(Permission.POWER, true),
    POWER_LOCK(Permission.POWER, true),
    WAKE_ON_LAN(Permission.POWER, false),
    PROCESS_LIST(Permission.PROCESSES, true),
    PROCESS_KILL(Permission.PROCESSES, true),
    APP_LIST(Permission.PROCESSES, false),
    APP_LAUNCH(Permission.PROCESSES, false),
    MEDIA_KEY(Permission.MEDIA, true),
    MEDIA_SET_VOLUME(Permission.MEDIA, true),
    MEDIA_INFO(Permission.MEDIA, true),
    SCREENSHOT(Permission.SCREENSHOT, true),
    MONITOR_LIST(Permission.MONITOR, true),
    CLIPBOARD_SET(Permission.CLIPBOARD, true),
    CLIPBOARD_GET(Permission.CLIPBOARD, true),
    FILE_LIST(Permission.FILES, true),
    FILE_READ(Permission.FILES, true),
    FILE_WRITE(Permission.FILES, true);

    private final Permission permission;
    /** Implemented end to end by this server version; the others answer 400 until their stage ships. */
    private final boolean supported;

    CommandType(Permission permission, boolean supported) {
        this.permission = permission;
        this.supported = supported;
    }

    public Permission permission() {
        return permission;
    }

    public boolean supported() {
        return supported;
    }
}
