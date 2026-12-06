package dev.pclink.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
enum class CommandType(val permission: Permission) {
    POWER_SHUTDOWN(Permission.POWER),
    POWER_RESTART(Permission.POWER),
    POWER_SLEEP(Permission.POWER),
    POWER_LOCK(Permission.POWER),
    WAKE_ON_LAN(Permission.POWER),
    PROCESS_LIST(Permission.PROCESSES),
    PROCESS_KILL(Permission.PROCESSES),
    APP_LIST(Permission.PROCESSES),
    APP_LAUNCH(Permission.PROCESSES),
    MEDIA_KEY(Permission.MEDIA),
    MEDIA_SET_VOLUME(Permission.MEDIA),
    MEDIA_INFO(Permission.MEDIA),
    SCREENSHOT(Permission.SCREENSHOT),
    MONITOR_LIST(Permission.MONITOR),
    CLIPBOARD_SET(Permission.CLIPBOARD),
    CLIPBOARD_GET(Permission.CLIPBOARD),
    FILE_LIST(Permission.FILES),
    FILE_READ(Permission.FILES),
    FILE_WRITE(Permission.FILES),
}

@Serializable
enum class CommandStatus {
    PENDING, RECEIVED, RUNNING, SUCCEEDED, FAILED, EXPIRED, CANCELLED;

    val isTerminal: Boolean get() = this == SUCCEEDED || this == FAILED || this == EXPIRED || this == CANCELLED
}

@Serializable
data class CreateCommandRequest(val type: CommandType, val params: JsonObject, val nonce: String)

@Serializable
data class CommandDto(
    val id: String,
    val deviceId: String,
    val type: CommandType,
    val params: JsonObject = JsonObject(emptyMap()),
    val status: CommandStatus,
    val result: JsonObject? = null,
    /** Shape not fixed by the protocol (string or object), so it is kept as raw JSON. */
    val error: JsonElement? = null,
    val createdAt: String? = null,
    val expiresAt: String? = null,
    val completedAt: String? = null,
)

@Serializable
enum class MediaKey { PLAY_PAUSE, NEXT, PREVIOUS, STOP, VOLUME_UP, VOLUME_DOWN, MUTE }

@Serializable
data class ProcessInfo(
    val pid: Int,
    val name: String,
    val cpuPercent: Double? = null,
    val memoryBytes: Long? = null,
    val status: String? = null,
    val protected: Boolean = false,
)

@Serializable
data class ProcessListResult(val processes: List<ProcessInfo> = emptyList(), val truncated: Boolean = false)

@Serializable
data class MediaInfoResult(
    val title: String? = null,
    val artist: String? = null,
    val app: String? = null,
    val playing: Boolean = false,
    val volume: Int? = null,
    val muted: Boolean? = null,
    val outputDevices: List<String> = emptyList(),
)

@Serializable
data class ScreenshotResult(val mime: String, val dataBase64: String, val width: Int, val height: Int)

/** SCREENSHOT result since 0.4.0; the JPEG itself is downloaded from `GET /devices/{id}/commands/{cid}/screenshot`. */
@Serializable
data class ClipboardInfo(val length: Int = 0, val truncated: Boolean = false, val imageFile: String? = null)

/** The PC user's folders the phone may browse (PROTOCOL.md: Files, 0.9.5). */
@Serializable
enum class FileRoot { DESKTOP, DOCUMENTS, DOWNLOADS, PICTURES, MUSIC, VIDEOS }

@Serializable
data class FileEntry(val name: String, val dir: Boolean = false, val size: Long? = null, val modified: String? = null)

@Serializable
data class FileListResult(val entries: List<FileEntry> = emptyList(), val truncated: Boolean = false)

/** FILE_READ result; the chunk itself is taken from `GET /devices/{id}/commands/{cid}/file`. */
@Serializable
data class FileReadInfo(val size: Long = 0, val length: Int = 0, val modified: String? = null, val eof: Boolean = false, val sha256: String? = null)

@Serializable
data class FileWriteInfo(val written: Long = 0, val savedAs: String? = null)

@Serializable
data class ScreenshotInfo(
val mime: String = "image/jpeg", val width: Int = 0, val height: Int = 0)

@Serializable
data class MonitorInfo(val index: Int, val name: String? = null, val width: Int = 0, val height: Int = 0, val primary: Boolean = false)

@Serializable
data class MonitorListResult(val monitors: List<MonitorInfo> = emptyList())
