package dev.pclink.app

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.FileEntry
import dev.pclink.core.model.FileListResult
import dev.pclink.core.model.FileReadInfo
import dev.pclink.core.model.FileRoot
import dev.pclink.core.model.FileWriteInfo
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.Permission
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Chunk size for both directions; the protocol allows up to 4 MiB, smaller keeps the server's memory low. */
const val FILE_CHUNK_BYTES = 2 * 1024 * 1024

fun childPath(path: String, name: String): String = if (path.isEmpty()) name else "$path/$name"

fun parentPath(path: String): String = path.substringBeforeLast('/', "")

/**
 * A name the PC accepts (PROTOCOL.md: Files): no `\ / : * ? " < > |` or control characters, not a reserved device name,
 * not ending in a dot or space, at most 200 characters (the extension is kept). Pure, so it is unit-tested.
 */
fun safePcName(raw: String): String {
    var n = raw.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("").trim().trimEnd('.', ' ')
    if (n.isEmpty()) n = "arquivo"
    if (n.length > 200) {
        val ext = n.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" } ?: ""
        n = n.take(200 - ext.length).trimEnd('.', ' ') + ext
    }
    val stem = n.substringBefore('.').uppercase()
    if (stem in setOf("CON", "PRN", "AUX", "NUL") || (stem.length == 4 && (stem.startsWith("COM") || stem.startsWith("LPT")) && stem[3].isDigit())) {
        n = "_$n"
    }
    return n
}

/** What one FILE_READ round gave: the result and its bytes, or why it failed. */
class ReadStep(val info: FileReadInfo?, val bytes: ByteArray = ByteArray(0), val error: QuickError? = null)

/**
 * Pulls a whole file chunk by chunk: stops on an error, or with [QuickError.FILE_CHANGED] when the file's size or time
 * changes in the middle. Pure (the network and the phone's file are passed in), so it is unit-tested.
 */
suspend fun pullFile(read: suspend (offset: Long) -> ReadStep, write: (ByteArray) -> Unit, progress: (Long, Long) -> Unit): QuickError? {
    var offset = 0L
    var first: FileReadInfo? = null
    while (true) {
        val step = read(offset)
        step.error?.let { return it }
        val info = step.info ?: return QuickError.FAILED
        if (first == null) first = info
        else if (info.size != first.size || info.modified != first.modified) return QuickError.FILE_CHANGED
        if (step.bytes.size != info.length) return QuickError.FAILED
        if (info.length > 0) write(step.bytes)
        offset += info.length
        progress(offset, info.size)
        if (info.eof) return null
        if (info.length == 0) return QuickError.FAILED
    }
}

/**
 * Pushes a file chunk by chunk ([next] returns null at the end); the last chunk is flagged so the PC saves the file.
 * Returns the name the PC saved it as, or the error. Pure, so it is unit-tested.
 */
suspend fun pushFile(
    next: () -> ByteArray?,
    send: suspend (offset: Long, bytes: ByteArray, last: Boolean) -> Pair<FileWriteInfo?, QuickError?>,
    progress: (Long) -> Unit,
): Pair<String?, QuickError?> {
    var current = next() ?: return null to QuickError.EMPTY_FILE
    var offset = 0L
    while (true) {
        val following = next()
        val last = following == null
        val (info, error) = send(offset, current, last)
        if (error != null) return null to error
        offset += current.size
        progress(offset)
        if (last) return (info?.savedAs) to null
        current = following!!
    }
}

private fun InputStream.readChunk(): ByteArray? {
    val buf = ByteArray(FILE_CHUNK_BYTES)
    var n = 0
    while (n < buf.size) {
        val r = read(buf, n, buf.size - n)
        if (r < 0) break
        n += r
    }
    return if (n == 0) null else if (n == buf.size) buf else buf.copyOf(n)
}

data class FileTransferProgress(val name: String, val upload: Boolean, val done: Long, val total: Long?)

data class FilesUiState(
    val device: DeviceDto? = null,
    /** null = the list of folders (Desktop, Documents, …). */
    val root: FileRoot? = null,
    val path: String = "",
    val entries: List<FileEntry> = emptyList(),
    val truncated: Boolean = false,
    val loading: Boolean = false,
    val error: QuickError? = null,
    val transfer: FileTransferProgress? = null,
    /** Last finished transfer: the file name and its direction. */
    val finished: Pair<String, Boolean>? = null,
)

/** The PC's folders on the phone (0.9.5): browse, download to the phone, send a file to the PC's Downloads\PC Link. */
@HiltViewModel
class FilesViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            (repo.device(deviceId) as? AppResult.Success)?.let { r -> _state.update { it.copy(device = r.value) } }
        }
    }

    fun setAllowed(allowed: Boolean) {
        val d = _state.value.device ?: return
        viewModelScope.launch {
            val r = repo.setPermission(d, Permission.FILES, allowed)
            if (r is AppResult.Success) _state.update { FilesUiState(device = r.value.copy(online = d.online)) }
        }
    }

    fun openRoot(root: FileRoot) = load(root, "")

    fun open(entry: FileEntry) {
        val root = _state.value.root ?: return
        if (entry.dir) load(root, childPath(_state.value.path, entry.name))
    }

    /** One folder up; from a root back to the list of folders. */
    fun up() {
        val s = _state.value
        val root = s.root ?: return
        if (s.path.isEmpty()) _state.update { it.copy(root = null, entries = emptyList(), error = null, truncated = false) }
        else load(root, parentPath(s.path))
    }

    fun refresh() {
        val s = _state.value
        s.root?.let { load(it, s.path) }
    }

    private fun load(root: FileRoot, path: String) {
        _state.update { it.copy(root = root, path = path, loading = true, error = null, entries = emptyList(), truncated = false) }
        viewModelScope.launch {
            val r = repo.runCommand(deviceId, CommandType.FILE_LIST, buildJsonObject {
                put("root", JsonPrimitive(root.name)); put("path", JsonPrimitive(path))
            })
            val list = (r as? AppResult.Success)?.value?.decode(FileListResult.serializer())
            _state.update {
                if (it.root != root || it.path != path) it
                else it.copy(loading = false, entries = list?.entries.orEmpty(), truncated = list?.truncated ?: false, error = quickError(r))
            }
        }
    }

    /** Downloads [entry] into [target], a document the person picked on this phone. */
    fun download(entry: FileEntry, target: Uri) {
        val root = _state.value.root ?: return
        if (job?.isActive == true) return
        val path = childPath(_state.value.path, entry.name)
        _state.update { it.copy(transfer = FileTransferProgress(entry.name, false, 0, entry.size), finished = null, error = null) }
        job = viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(target, "wt") ?: return@withContext QuickError.FAILED
                out.use { stream ->
                    pullFile(read = { offset ->
                        val r = repo.runCommand(deviceId, CommandType.FILE_READ, buildJsonObject {
                            put("root", JsonPrimitive(root.name)); put("path", JsonPrimitive(path))
                            put("offset", JsonPrimitive(offset)); put("length", JsonPrimitive(FILE_CHUNK_BYTES))
                        })
                        val err = quickError(r)
                        val info = (r as? AppResult.Success)?.value?.decode(FileReadInfo.serializer())
                        when {
                            err != null -> ReadStep(null, error = err)
                            info == null -> ReadStep(null, error = QuickError.FAILED)
                            info.length == 0 -> ReadStep(info)
                            else -> when (val c = repo.fileChunk(deviceId, (r as AppResult.Success).value.id)) {
                                is AppResult.Success -> ReadStep(info, c.value)
                                is AppResult.Failure -> ReadStep(null, error = QuickError.FAILED)
                            }
                        }
                    }, write = { stream.write(it) }, progress = { done, total ->
                        _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done, total = total)) }
                    })
                }
            }
            if (error != null) runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) }
            _state.update { it.copy(transfer = null, error = error, finished = if (error == null) entry.name to false else null) }
        }
    }

    /** Sends the phone's document [source] to the PC; it lands in Downloads\PC Link, never overwriting. */
    fun upload(source: Uri) {
        if (job?.isActive == true) return
        val (rawName, size) = describe(source)
        val name = safePcName(rawName)
        val uploadId = UUID.randomUUID().toString()
        _state.update { it.copy(transfer = FileTransferProgress(name, true, 0, size), finished = null, error = null) }
        job = viewModelScope.launch {
            val (saved, error) = withContext(Dispatchers.IO) {
                val input = runCatching { context.contentResolver.openInputStream(source) }.getOrNull()
                    ?: return@withContext null to QuickError.FAILED
                input.use { stream ->
                    pushFile(next = { stream.readChunk() }, send = { offset, bytes, last ->
                        val chunkId = UUID.randomUUID().toString()
                        when (val put = repo.putFileChunk(deviceId, chunkId, bytes)) {
                            is AppResult.Failure -> null to quickError(put)
                            is AppResult.Success -> {
                                val r = repo.runCommand(deviceId, CommandType.FILE_WRITE, buildJsonObject {
                                    put("uploadId", JsonPrimitive(uploadId)); put("name", JsonPrimitive(name))
                                    put("offset", JsonPrimitive(offset)); put("chunkId", JsonPrimitive(chunkId))
                                    put("last", JsonPrimitive(last))
                                })
                                (r as? AppResult.Success)?.value?.decode(FileWriteInfo.serializer()) to quickError(r)
                            }
                        }
                    }, progress = { done -> _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done)) } })
                }
            }
            _state.update { it.copy(transfer = null, error = error, finished = if (error == null) (saved ?: name) to true else null) }
        }
    }

    /** Stops the transfer; a half-downloaded document is removed, a half-sent file stays a .pclink-part on the PC. */
    fun cancel() {
        job?.cancel()
        _state.update { it.copy(transfer = null) }
    }

    private fun describe(uri: Uri): Pair<String, Long?> =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else (c.getString(0) ?: "arquivo") to (if (c.isNull(1)) null else c.getLong(1))
            }
        }.getOrNull() ?: ("arquivo" to null)
}

private fun <T> CommandDto.decode(serializer: kotlinx.serialization.KSerializer<T>): T? =
    result?.let { runCatching { PcLinkJson.decodeFromJsonElement(serializer, it) }.getOrNull() }

