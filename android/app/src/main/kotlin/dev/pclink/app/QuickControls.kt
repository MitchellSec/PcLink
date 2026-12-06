package dev.pclink.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ClipboardInfo
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.MediaInfoResult
import dev.pclink.core.model.MediaKey
import dev.pclink.core.model.MonitorInfo
import dev.pclink.core.model.MonitorListResult
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.Permission
import dev.pclink.core.model.ProcessInfo
import dev.pclink.core.model.ProcessListResult
import dev.pclink.core.model.ScreenshotInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject

/** Why a quick control did not work, shown under the control. */
enum class QuickError { OFFLINE, PAUSED, DENIED, TIMEOUT, PROTECTED, LOCKED, NOT_FOUND, BUSY, FAILED, FILE_CHANGED, FILE_LOCKED, DISK_FULL, EMPTY_FILE, NETWORK, CHECKSUM }

/** Longest text the phone sends to the PC's clipboard (the server's limit). */
const val CLIPBOARD_MAX_CHARS = 10_000

/** Maps a command's outcome to what the screen shows (null = it worked). Pure, so it is unit-tested. */
internal fun quickError(r: AppResult<CommandDto>): QuickError? = when (r) {
    is AppResult.Success -> {
        val error = r.value.error?.toString().orEmpty()
        when (r.value.status) {
            CommandStatus.SUCCEEDED -> null
            CommandStatus.EXPIRED -> QuickError.TIMEOUT
            else -> when {
                "DEVICE_PAUSED" in error -> QuickError.PAUSED
                "PROCESS_PROTECTED" in error -> QuickError.PROTECTED
                "SCREEN_UNAVAILABLE" in error -> QuickError.LOCKED
                "CLIPBOARD_UNAVAILABLE" in error -> QuickError.BUSY
                "DISK_FULL" in error -> QuickError.DISK_FULL
                "CHECKSUM_MISMATCH" in error -> QuickError.CHECKSUM
                "ACCESS_DENIED" in error || "FILE_BUSY" in error -> QuickError.FILE_LOCKED
                "PERMISSION_DENIED" in error -> QuickError.DENIED
                "NOT_FOUND" in error -> QuickError.NOT_FOUND
                else -> QuickError.FAILED
            }
        }
    }
    is AppResult.Failure -> when (val e = r.error) {
        AppError.Timeout -> QuickError.TIMEOUT
        AppError.Network -> QuickError.NETWORK
        is AppError.Api -> when (e.code) {
            ErrorCode.DEVICE_OFFLINE -> QuickError.OFFLINE
            ErrorCode.DEVICE_PAUSED -> QuickError.PAUSED
            ErrorCode.PERMISSION_DENIED -> QuickError.DENIED
            ErrorCode.NOT_FOUND -> QuickError.NOT_FOUND
            else -> QuickError.FAILED
        }
        else -> QuickError.FAILED
    }
}

/** Processes matching the search (name, case-insensitive), busiest first. Pure, so it is unit-tested. */
internal fun filterProcesses(all: List<ProcessInfo>, query: String): List<ProcessInfo> {
    val q = query.trim()
    return all.asSequence()
        .filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }
        .sortedWith(compareByDescending<ProcessInfo> { it.cpuPercent ?: 0.0 }.thenByDescending { it.memoryBytes ?: 0L })
        .toList()
}

private fun <T> CommandDto.decode(serializer: KSerializer<T>): T? =
    result?.let { runCatching { PcLinkJson.decodeFromJsonElement(serializer, it) }.getOrNull() }

private fun params(vararg pairs: Pair<String, Any>): JsonObject = buildJsonObject {
    pairs.forEach { (k, v) -> put(k, if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) }
}

data class QuickUiState(
    val device: DeviceDto? = null,
    val media: MediaInfoResult? = null,
    val mediaBusy: MediaKey? = null,
    val mediaLoading: Boolean = false,
    val mediaError: QuickError? = null,
    val monitors: List<MonitorInfo> = emptyList(),
    val monitorIndex: Int = 0,
    val shot: Bitmap? = null,
    /** The original JPEG of [shot], kept so "Save" stores exactly what the PC sent. */
    val shotJpeg: ByteArray? = null,
    /** Result of the last "Save to phone" (null = not saved yet). */
    val shotSaved: Boolean? = null,
    val shotBusy: Boolean = false,
    val shotError: QuickError? = null,
    /** Clipboard (0.9.4): the text to send, what is in flight, and the last outcome. */
    val clipText: String = "",
    val clipBusy: CommandType? = null,
    val clipSent: Boolean = false,
    /** Text taken from the PC (also copied on this phone); "" = the PC had none. */
    val clipFromPc: String? = null,
    val clipTruncated: Boolean = false,
    val clipError: QuickError? = null,
    /** Clipboard pictures (0.10.1): in flight, and the last outcome. */
    val clipImageBusy: Boolean = false,
    val clipImageOutcome: ClipImageOutcome? = null,
)

/** What the last clipboard picture action did (0.10.1). */
enum class ClipImageOutcome { SENT, SAVED, NONE_ON_PC, NEEDS_FILES }

/** Media and screenshot cards on the PC screen (0.4.0). */
@HiltViewModel
class QuickControlsViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(QuickUiState())
    val state: StateFlow<QuickUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            (repo.device(deviceId) as? AppResult.Success)?.let { r ->
                _state.update { it.copy(device = r.value) }
                if (r.value.online) {
                    if (Permission.MEDIA in r.value.permissions) refreshMedia()
                    if (Permission.SCREENSHOT in r.value.permissions || Permission.REMOTE_CONTROL in r.value.permissions) loadMonitors()
                }
            }
        }
    }

    fun setAllowed(permission: Permission, allowed: Boolean) {
        val d = _state.value.device ?: return
        viewModelScope.launch {
            val r = repo.setPermission(d, permission, allowed)
            if (r is AppResult.Success) {
                _state.update { it.copy(device = r.value.copy(online = d.online), mediaError = null, shotError = null) }
                if (allowed && d.online && permission == Permission.MEDIA) refreshMedia()
                if (allowed && d.online && (permission == Permission.SCREENSHOT || permission == Permission.REMOTE_CONTROL)) loadMonitors()
                if (!allowed && permission == Permission.SCREENSHOT) _state.update { it.copy(shot = null) }
                if (!allowed && permission == Permission.CLIPBOARD) _state.update { it.copy(clipFromPc = null, clipSent = false) }
            }
        }
    }

    fun refreshMedia() {
        _state.update { it.copy(mediaLoading = true) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.MEDIA_INFO)
            val info = (r as? AppResult.Success)?.value?.decode(MediaInfoResult.serializer())
            _state.update { it.copy(mediaLoading = false, media = info ?: it.media, mediaError = quickError(r)) }
        }
    }

    fun mediaKey(key: MediaKey) {
        if (_state.value.mediaBusy != null) return
        _state.update { it.copy(mediaBusy = key, mediaError = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.MEDIA_KEY, params("key" to key.name))
            _state.update { it.copy(mediaBusy = null, mediaError = quickError(r)) }
            if (quickError(r) == null) {
                delay(700) // let the player switch tracks / the mixer settle before reading it back
                refreshMedia()
            }
        }
    }

    fun setVolume(level: Int) {
        _state.update { s -> s.copy(media = s.media?.let { m -> m.copy(volume = level, muted = if (level > 0) false else m.muted) }, mediaError = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.MEDIA_SET_VOLUME, params("level" to level.coerceIn(0, 100)))
            _state.update { it.copy(mediaError = quickError(r)) }
        }
    }

    private fun loadMonitors() {
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.MONITOR_LIST)
            val list = (r as? AppResult.Success)?.value?.decode(MonitorListResult.serializer())?.monitors.orEmpty()
            _state.update { it.copy(monitors = list, monitorIndex = it.monitorIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))) }
        }
    }

    fun selectMonitor(index: Int) = _state.update { it.copy(monitorIndex = index) }

    /** Saves the last screenshot to the phone's gallery (Pictures/PC Link). */
    fun saveShot() {
        val jpeg = _state.value.shotJpeg ?: return
        val name = ScreenshotSaver.fileName(_state.value.device?.name, java.time.LocalDateTime.now())
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { ScreenshotSaver.save(context, jpeg, name) }
            _state.update { it.copy(shotSaved = ok) }
        }
    }

    fun onClipText(text: String) = _state.update { it.copy(clipText = text.take(CLIPBOARD_MAX_CHARS), clipSent = false, clipError = null) }

    /** Puts the typed text on the PC's clipboard (the PC shows a notice). */
    fun sendClipboard() {
        val text = _state.value.clipText
        if (text.isEmpty() || _state.value.clipBusy != null) return
        _state.update { it.copy(clipBusy = CommandType.CLIPBOARD_SET, clipSent = false, clipError = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.CLIPBOARD_SET, params("text" to text))
            val err = quickError(r)
            _state.update { it.copy(clipBusy = null, clipSent = err == null, clipError = err) }
        }
    }

    /** Takes the PC's clipboard text and copies it on this phone too (the PC shows a notice). */
    fun fetchClipboard() {
        if (_state.value.clipBusy != null) return
        _state.update { it.copy(clipBusy = CommandType.CLIPBOARD_GET, clipError = null, clipSent = false) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.CLIPBOARD_GET)
            val err = quickError(r)
            val cmd = (r as? AppResult.Success)?.value
            val info = cmd?.decode(ClipboardInfo.serializer())
            if (err != null || cmd == null || info == null) {
                _state.update { it.copy(clipBusy = null, clipError = err ?: QuickError.FAILED) }
                return@launch
            }
            val text = if (info.length == 0) "" else (repo.clipboard(deviceId, cmd.id) as? AppResult.Success)?.value
            if (text == null) {
                _state.update { it.copy(clipBusy = null, clipError = QuickError.FAILED) }
                return@launch
            }
            if (text.isNotEmpty()) copyOnPhone(text)
            _state.update { it.copy(clipBusy = null, clipFromPc = text, clipTruncated = info.truncated) }
        }
    }

    private val mover by lazy { PcFileMover(repo, deviceId) }

    private fun imagesAllowed(): Boolean {
        val d = _state.value.device ?: return false
        if (Permission.FILES in d.permissions) return true
        _state.update { it.copy(clipImageOutcome = ClipImageOutcome.NEEDS_FILES, clipError = null) }
        return false
    }

    /**
     * Puts a picture from this phone on the PC's clipboard (0.10.1): it is sent to Downloads\PC Link like any file,
     * then CLIPBOARD_SET names it. Pictures the PC cannot open (HEIC, WebP…) or larger than allowed go as JPEG.
     */
    fun sendImage(source: android.net.Uri) {
        if (_state.value.clipImageBusy || !imagesAllowed()) return
        _state.update { it.copy(clipImageBusy = true, clipImageOutcome = null, clipError = null) }
        viewModelScope.launch {
            val (bytes, ext) = withContext(Dispatchers.IO) { ClipImages.prepare(context, source) } ?: run {
                _state.update { it.copy(clipImageBusy = false, clipError = QuickError.FAILED) }
                return@launch
            }
            val name = "imagem-celular-${java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.$ext"
            val (saved, pushError) = withContext(Dispatchers.IO) { mover.push(java.io.ByteArrayInputStream(bytes), name, null) {} }
            if (pushError != null || saved == null) {
                _state.update { it.copy(clipImageBusy = false, clipError = pushError ?: QuickError.FAILED) }
                return@launch
            }
            val r = repo.runCommand(deviceId, CommandType.CLIPBOARD_SET, buildJsonObject { put("imageFile", JsonPrimitive(saved)) })
            val err = quickError(r)
            _state.update { it.copy(clipImageBusy = false, clipError = err, clipImageOutcome = if (err == null) ClipImageOutcome.SENT else null) }
        }
    }

    /** Takes the picture copied on the PC (0.10.1), saves it in the phone's gallery and copies it on this phone. */
    fun fetchImage() {
        if (_state.value.clipImageBusy || !imagesAllowed()) return
        _state.update { it.copy(clipImageBusy = true, clipImageOutcome = null, clipError = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.CLIPBOARD_GET, buildJsonObject { put("image", JsonPrimitive(true)) })
            val err = quickError(r)
            val info = (r as? AppResult.Success)?.value?.decode(ClipboardInfo.serializer())
            if (err != null || info == null) {
                _state.update { it.copy(clipImageBusy = false, clipError = err ?: QuickError.FAILED) }
                return@launch
            }
            val file = info.imageFile ?: run {
                _state.update { it.copy(clipImageBusy = false, clipImageOutcome = ClipImageOutcome.NONE_ON_PC) }
                return@launch
            }
            val out = java.io.ByteArrayOutputStream()
            val pullError = withContext(Dispatchers.IO) { mover.pull(dev.pclink.core.model.FileRoot.DOWNLOADS, "PC Link/$file", out) { _, _ -> } }
            if (pullError != null) {
                _state.update { it.copy(clipImageBusy = false, clipError = pullError) }
                return@launch
            }
            val uri = withContext(Dispatchers.IO) { ScreenshotSaver.saveToGallery(context, out.toByteArray(), file, "image/png") }
            if (uri == null) {
                _state.update { it.copy(clipImageBusy = false, clipError = QuickError.FAILED) }
                return@launch
            }
            if (uri.scheme == "content") runCatching {
                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newUri(context.contentResolver, "PC Link", uri))
            }
            _state.update { it.copy(clipImageBusy = false, clipImageOutcome = ClipImageOutcome.SAVED) }
        }
    }

    private fun copyOnPhone(text: String) {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("PC Link", text))
    }

    fun screenshot() {

        if (_state.value.shotBusy) return
        _state.update { it.copy(shotBusy = true, shotError = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.SCREENSHOT, params("monitorIndex" to _state.value.monitorIndex))
            val err = quickError(r)
            val cmd = (r as? AppResult.Success)?.value
            if (err != null || cmd == null || cmd.decode(ScreenshotInfo.serializer()) == null) {
                _state.update { it.copy(shotBusy = false, shotError = err ?: QuickError.FAILED) }
                return@launch
            }
            val jpeg = (repo.screenshot(deviceId, cmd.id) as? AppResult.Success)?.value
            val bitmap = jpeg?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            _state.update {
                if (bitmap == null) it.copy(shotBusy = false, shotError = QuickError.FAILED)
                else it.copy(shotBusy = false, shot = bitmap, shotJpeg = jpeg, shotSaved = null, shotError = null)
            }
        }
    }
}

data class ProcessesUiState(
    val device: DeviceDto? = null,
    val all: List<ProcessInfo> = emptyList(),
    val truncated: Boolean = false,
    val query: String = "",
    val loading: Boolean = false,
    val killing: Int? = null,
    val ended: String? = null,
    val error: QuickError? = null,
) {
    val shown: List<ProcessInfo> get() = filterProcesses(all, query)
}

/** The PC's running apps, with "end task" for the ones that are not protected (0.4.0). */
@HiltViewModel
class ProcessesViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(ProcessesUiState())
    val state: StateFlow<ProcessesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            (repo.device(deviceId) as? AppResult.Success)?.let { r ->
                _state.update { it.copy(device = r.value) }
                if (Permission.PROCESSES in r.value.permissions) refresh()
            }
        }
    }

    fun setAllowed(allowed: Boolean) {
        val d = _state.value.device ?: return
        viewModelScope.launch {
            val r = repo.setPermission(d, Permission.PROCESSES, allowed)
            if (r is AppResult.Success) {
                _state.update { it.copy(device = r.value.copy(online = d.online), error = null, all = if (allowed) it.all else emptyList()) }
                if (allowed) refresh()
            }
        }
    }

    fun onQuery(q: String) = _state.update { it.copy(query = q.take(64)) }

    fun refresh() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.PROCESS_LIST)
            val list = (r as? AppResult.Success)?.value?.decode(ProcessListResult.serializer())
            _state.update {
                it.copy(loading = false, all = list?.processes ?: it.all, truncated = list?.truncated ?: it.truncated, error = quickError(r))
            }
        }
    }

    fun kill(p: ProcessInfo) {
        if (_state.value.killing != null || p.protected) return
        _state.update { it.copy(killing = p.pid, ended = null, error = null) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.PROCESS_KILL, params("pid" to p.pid, "name" to p.name))
            val err = quickError(r)
            _state.update {
                it.copy(killing = null, error = err, ended = if (err == null) p.name else null,
                    all = if (err == null) it.all.filterNot { x -> x.pid == p.pid } else it.all)
            }
        }
    }
}
