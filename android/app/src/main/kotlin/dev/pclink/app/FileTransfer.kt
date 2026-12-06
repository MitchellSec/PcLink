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

/** Waits before retrying a failed chunk (0.10.0): 2, 4 and 8 s, then the transfer stops. */
val CHUNK_RETRY_DELAYS = listOf(2_000L, 4_000L, 8_000L)

/** Errors worth another try from the same offset: the network, the PC briefly away, a damaged chunk. */
fun retryableChunkError(e: QuickError): Boolean =
    e == QuickError.NETWORK || e == QuickError.TIMEOUT || e == QuickError.OFFLINE || e == QuickError.CHECKSUM

fun sha256Hex(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Runs [attempt] again while it fails with a retryable error, waiting [CHUNK_RETRY_DELAYS] in between. */
internal suspend fun <T> retryChunk(sleep: suspend (Long) -> Unit, attempt: suspend () -> T, error: (T) -> QuickError?): T {
    var tries = 0
    while (true) {
        val r = attempt()
        val e = error(r) ?: return r
        if (!retryableChunkError(e) || tries >= CHUNK_RETRY_DELAYS.size) return r
        sleep(CHUNK_RETRY_DELAYS[tries++])
    }
}

/** What one FILE_READ round gave: the result and its bytes, or why it failed. */
class ReadStep(val info: FileReadInfo?, val bytes: ByteArray = ByteArray(0), val error: QuickError? = null)

/**
 * Pulls a whole file chunk by chunk: stops on an error, or with [QuickError.FILE_CHANGED] when the file's size or time
 * changes in the middle. Pure (the network and the phone's file are passed in), so it is unit-tested.
 */
suspend fun pullFile(
    read: suspend (offset: Long) -> ReadStep,
    write: (ByteArray) -> Unit,
    progress: (Long, Long) -> Unit,
    sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
): QuickError? {
    var offset = 0L
    var first: FileReadInfo? = null
    while (true) {
        // 0.10.0: a chunk that failed on the way, or arrived damaged (SHA-256), is read again from the same offset.
        val step = retryChunk(sleep, attempt = {
            val s = read(offset)
            val i = s.info
            if (s.error == null && i?.sha256 != null && s.bytes.size == i.length && sha256Hex(s.bytes) != i.sha256)
                ReadStep(null, error = QuickError.CHECKSUM) else s
        }, error = { it.error })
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
    sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
): Pair<String?, QuickError?> {
    var current = next() ?: return null to QuickError.EMPTY_FILE
    var offset = 0L
    while (true) {
        val following = next()
        val last = following == null
        val (info, error) = retryChunk(sleep, attempt = { send(offset, current, last) }, error = { it.second })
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

/** [index] / [count]: which of several files picked at once (0.10.0). */
data class FileTransferProgress(val name: String, val upload: Boolean, val done: Long, val total: Long?, val index: Int = 1, val count: Int = 1)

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
    /** How many files the last upload sent (0.10.0: several at once). */
    val finishedCount: Int = 1,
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
        _state.update { it.copy(transfer = FileTransferProgress(entry.name, false, 0, entry.size), finished = null, finishedCount = 1, error = null) }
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

    /** Older servers refuse the `sha256` parameter (before 0.10.0): then chunks go without it. */
    private var sendHashes = true

    /** Sends the phone's documents to the PC one after another (0.10.0: several at once); each lands in Downloads\PC Link. */
    fun upload(sources: List<Uri>) {
        if (job?.isActive == true || sources.isEmpty()) return
        _state.update { it.copy(finished = null, error = null) }
        job = viewModelScope.launch {
            var last: Pair<String, Boolean>? = null
            for ((i, source) in sources.withIndex()) {
                val (saved, error) = uploadOne(source, i + 1, sources.size)
                if (error != null) { _state.update { it.copy(transfer = null, error = error) }; return@launch }
                last = saved to true
            }
            val many = sources.size > 1
            _state.update { it.copy(transfer = null, finished = last?.let { l -> if (many) "${sources.size}" to true else l }, finishedCount = sources.size) }
        }
    }

    private suspend fun uploadOne(source: Uri, index: Int, count: Int): Pair<String, QuickError?> {
        val (rawName, size) = describe(source)
        val name = safePcName(rawName)
        val uploadId = UUID.randomUUID().toString()
        _state.update { it.copy(transfer = FileTransferProgress(name, true, 0, size, index, count)) }
        run {
            val (saved, error) = withContext(Dispatchers.IO) {
                val input = runCatching { context.contentResolver.openInputStream(source) }.getOrNull()
                    ?: return@withContext null to QuickError.FAILED
                input.use { stream ->
                    pushFile(next = { stream.readChunk() }, send = { offset, bytes, last ->
                        sendChunk(uploadId, name, offset, bytes, last)
                    }, progress = { done -> _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done)) } })
                }
            }
            return (saved ?: name) to error
        }
    }

    /** One chunk: handed to the server, then claimed by FILE_WRITE (with its SHA-256 since 0.10.0). */
    private suspend fun sendChunk(uploadId: String, name: String, offset: Long, bytes: ByteArray, last: Boolean): Pair<FileWriteInfo?, QuickError?> {
        val chunkId = UUID.randomUUID().toString()
        when (val put = repo.putFileChunk(deviceId, chunkId, bytes)) {
            is AppResult.Failure -> return null to quickError(put)
            is AppResult.Success -> Unit
        }
        val hash = if (sendHashes) sha256Hex(bytes) else null
        val r = repo.runCommand(deviceId, CommandType.FILE_WRITE, buildJsonObject {
            put("uploadId", JsonPrimitive(uploadId)); put("name", JsonPrimitive(name))
            put("offset", JsonPrimitive(offset)); put("chunkId", JsonPrimitive(chunkId))
            put("last", JsonPrimitive(last))
            if (hash != null) put("sha256", JsonPrimitive(hash))
        })
        val refused = r is AppResult.Failure && (r.error as? dev.pclink.core.model.AppError.Api)?.code == dev.pclink.core.model.ErrorCode.VALIDATION_FAILED
        if (hash != null && refused) { sendHashes = false; return sendChunk(uploadId, name, offset, bytes, last) }
        return (r as? AppResult.Success)?.value?.decode(FileWriteInfo.serializer()) to quickError(r)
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

