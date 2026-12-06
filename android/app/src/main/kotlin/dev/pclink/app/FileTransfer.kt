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

/** Chunk size for both directions: 0.10.1 uses the 4 MiB the protocol allows, half the round trips of 2 MiB. */
const val FILE_CHUNK_BYTES = 4 * 1024 * 1024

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

internal fun InputStream.readChunk(): ByteArray? {
    val buf = ByteArray(FILE_CHUNK_BYTES)
    var n = 0
    while (n < buf.size) {
        val r = read(buf, n, buf.size - n)
        if (r < 0) break
        n += r
    }
    return if (n == 0) null else if (n == buf.size) buf else buf.copyOf(n)
}

/** Folders (0.10.1, PROTOCOL.md: Files): at most this many folder levels below the one picked, and this many files. */
const val FOLDER_MAX_DEPTH = 7
const val FOLDER_MAX_FILES = 1000

/** One entry while walking a folder tree; [key] is how to reach it again (a PC path, a phone document id). */
data class TreeItem<K>(val key: K, val name: String, val dir: Boolean, val size: Long?)

/** A file found inside the picked folder: [folders] are the folder names between the picked folder and the file. */
data class FoundFile<K>(val key: K, val folders: List<String>, val name: String, val size: Long?)

/** What walking a folder found; [cut] when there were more files or levels than allowed (or a listing was cut). */
data class FolderWalk<K>(val files: List<FoundFile<K>>, val cut: Boolean)

/**
 * Lists every file under [root], breadth first, at most [maxDepth] folder levels down and [maxFiles] files; [children]
 * returns null when a folder cannot be listed, and then the whole walk returns null. Pure, so it is unit-tested.
 */
suspend fun <K> walkFolder(
    root: K,
    children: suspend (K) -> Pair<List<TreeItem<K>>, Boolean>?,
    maxDepth: Int = FOLDER_MAX_DEPTH,
    maxFiles: Int = FOLDER_MAX_FILES,
): FolderWalk<K>? {
    val found = mutableListOf<FoundFile<K>>()
    var cut = false
    val queue = ArrayDeque(listOf(root to emptyList<String>()))
    while (queue.isNotEmpty()) {
        val (key, folders) = queue.removeFirst()
        val (items, truncated) = children(key) ?: return null
        if (truncated) cut = true
        for (item in items) {
            if (item.dir) {
                if (folders.size < maxDepth) queue.addLast(item.key to folders + item.name) else cut = true
            } else if (found.size < maxFiles) {
                found += FoundFile(item.key, folders, item.name, item.size)
            } else {
                return FolderWalk(found, true)
            }
        }
    }
    return FolderWalk(found, cut)
}

/** The `dir` of a file sent from a picked phone folder: the folder's name, then the folders below it, each made safe. */
fun uploadDir(top: String, folders: List<String>): String = (listOf(top) + folders).joinToString("/") { safePcName(it) }

/**
 * Moves files between this phone and one PC through FILE_READ / FILE_WRITE (0.9.5, checks and retries since 0.10.0).
 * Shared by the Files screen and the clipboard pictures (0.10.1).
 */
class PcFileMover(private val repo: PcLinkRepository, private val deviceId: String) {
    /** Older servers refuse the `sha256` parameter (before 0.10.0): then chunks go without it. */
    private var sendHashes = true

    /** Reads [path] of [root] on the PC into [out]. */
    suspend fun pull(root: FileRoot, path: String, out: java.io.OutputStream, progress: (Long, Long) -> Unit): QuickError? =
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
        }, write = { out.write(it) }, progress = progress)

    /** Sends [input] to the PC as [name] in Downloads\PC Link (or its folder [dir]); returns the name it was saved as. */
    suspend fun push(input: InputStream, name: String, dir: String?, progress: (Long) -> Unit): Pair<String?, QuickError?> {
        val uploadId = UUID.randomUUID().toString()
        return pushFile(next = { input.readChunk() }, send = { offset, bytes, last ->
            sendChunk(uploadId, name, dir, offset, bytes, last)
        }, progress = progress)
    }

    /** One chunk: handed to the server, then claimed by FILE_WRITE (with its SHA-256 since 0.10.0). */
    private suspend fun sendChunk(uploadId: String, name: String, dir: String?, offset: Long, bytes: ByteArray, last: Boolean): Pair<FileWriteInfo?, QuickError?> {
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
            if (dir != null) put("dir", JsonPrimitive(dir))
        })
        val refused = r is AppResult.Failure && (r.error as? dev.pclink.core.model.AppError.Api)?.code == dev.pclink.core.model.ErrorCode.VALIDATION_FAILED
        if (hash != null && refused) { sendHashes = false; return sendChunk(uploadId, name, dir, offset, bytes, last) }
        return (r as? AppResult.Success)?.value?.decode(FileWriteInfo.serializer()) to quickError(r)
    }

    /** One FILE_LIST of the PC, for [walkFolder]: the entries as tree items keyed by their path. */
    suspend fun list(root: FileRoot, path: String): Pair<Pair<List<TreeItem<String>>, Boolean>?, QuickError?> {
        val r = repo.runCommand(deviceId, CommandType.FILE_LIST, buildJsonObject {
            put("root", JsonPrimitive(root.name)); put("path", JsonPrimitive(path))
        })
        val list = (r as? AppResult.Success)?.value?.decode(FileListResult.serializer())
            ?: return null to (quickError(r) ?: QuickError.FAILED)
        return (list.entries.map { TreeItem(childPath(path, it.name), it.name, it.dir, it.size) } to list.truncated) to null
    }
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
    /** Walking a folder before a folder transfer (0.10.1). */
    val scanning: Boolean = false,
    /** The last folder transfer left files out (more than [FOLDER_MAX_FILES] or [FOLDER_MAX_DEPTH] levels). */
    val folderCut: Boolean = false,
    /** The last finished transfer was a whole folder (0.10.1). */
    val finishedFolder: Boolean = false,
)

/** The PC's folders on the phone (0.9.5): browse, download to the phone, send files and folders to Downloads\PC Link. */
@HiltViewModel
class FilesViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()
    private val mover = PcFileMover(repo, deviceId)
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

    private fun startTransfer(): Boolean {
        if (job?.isActive == true) return false
        _state.update { it.copy(finished = null, finishedCount = 1, error = null, folderCut = false, finishedFolder = false) }
        return true
    }

    /** Downloads [entry] into [target], a document the person picked on this phone. */
    fun download(entry: FileEntry, target: Uri) {
        val root = _state.value.root ?: return
        if (!startTransfer()) return
        val path = childPath(_state.value.path, entry.name)
        _state.update { it.copy(transfer = FileTransferProgress(entry.name, false, 0, entry.size)) }
        job = viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(target, "wt") ?: return@withContext QuickError.FAILED
                out.use { stream -> mover.pull(root, path, stream, ::onProgress) }
            }
            if (error != null) runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, target) }
            _state.update { it.copy(transfer = null, error = error, finished = if (error == null) entry.name to false else null) }
        }
    }

    private fun onProgress(done: Long, total: Long) = _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done, total = total)) }

    /**
     * Downloads the folder on screen, with everything inside it, into a new folder of the same name inside [tree] (a
     * folder the person picked on this phone). 0.10.1.
     */
    fun downloadFolder(tree: Uri) {
        val s = _state.value
        val root = s.root ?: return
        if (!startTransfer()) return
        val path = s.path
        val top = path.substringAfterLast('/').ifEmpty { root.name.lowercase().replaceFirstChar { it.uppercase() } }
        _state.update { it.copy(scanning = true) }
        job = viewModelScope.launch {
            var listError: QuickError? = null
            val walk = walkFolder(path, children = { p -> mover.list(root, p).let { (items, e) -> listError = e; items } })
            _state.update { it.copy(scanning = false) }
            if (walk == null) { _state.update { it.copy(error = listError ?: QuickError.FAILED) }; return@launch }
            val error = withContext(Dispatchers.IO) {
                val folders = PhoneFolders(context, tree)
                val base = folders.child(folders.root, top) ?: return@withContext QuickError.FAILED
                for ((i, f) in walk.files.withIndex()) {
                    _state.update { it.copy(transfer = FileTransferProgress(f.name, false, 0, f.size, i + 1, walk.files.size)) }
                    val parent = f.folders.fold(base as Uri?) { at, name -> at?.let { folders.child(it, name) } } ?: return@withContext QuickError.FAILED
                    val doc = folders.newFile(parent, f.name) ?: return@withContext QuickError.FAILED
                    val out = context.contentResolver.openOutputStream(doc, "wt") ?: return@withContext QuickError.FAILED
                    val e = out.use { stream -> mover.pull(root, f.key, stream, ::onProgress) }
                    if (e != null) {
                        runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, doc) }
                        return@withContext e
                    }
                }
                null
            }
            _state.update {
                it.copy(transfer = null, error = error, folderCut = walk.cut, finishedFolder = error == null,
                    finished = if (error == null) top to false else null)
            }
        }
    }

    /** Sends the phone's documents to the PC one after another (0.10.0: several at once); each lands in Downloads\PC Link. */
    fun upload(sources: List<Uri>) {
        if (sources.isEmpty() || !startTransfer()) return
        job = viewModelScope.launch {
            var last: Pair<String, Boolean>? = null
            for ((i, source) in sources.withIndex()) {
                val (rawName, size) = describe(source)
                val (saved, error) = uploadOne({ context.contentResolver.openInputStream(source) }, safePcName(rawName), null, size, i + 1, sources.size)
                if (error != null) { _state.update { it.copy(transfer = null, error = error) }; return@launch }
                last = saved to true
            }
            val many = sources.size > 1
            _state.update { it.copy(transfer = null, finished = last?.let { l -> if (many) "${sources.size}" to true else l }, finishedCount = sources.size) }
        }
    }

    /** Sends a folder picked on this phone, with what is inside it, to Downloads\PC Link\<folder> (0.10.1). */
    fun uploadFolder(tree: Uri) {
        if (!startTransfer()) return
        _state.update { it.copy(scanning = true) }
        job = viewModelScope.launch {
            val (top, walk) = withContext(Dispatchers.IO) {
                val folders = PhoneFolders(context, tree)
                folders.name(folders.root) to walkFolder(folders.root, children = { folders.children(it) })
            }
            _state.update { it.copy(scanning = false) }
            if (walk == null) { _state.update { it.copy(error = QuickError.FAILED) }; return@launch }
            if (walk.files.isEmpty()) { _state.update { it.copy(error = QuickError.EMPTY_FILE) }; return@launch }
            for ((i, f) in walk.files.withIndex()) {
                val (_, error) = uploadOne({ context.contentResolver.openInputStream(f.key) }, safePcName(f.name),
                    uploadDir(top, f.folders), f.size, i + 1, walk.files.size)
                // An empty file inside a folder is skipped rather than stopping the whole folder.
                if (error != null && error != QuickError.EMPTY_FILE) { _state.update { it.copy(transfer = null, error = error) }; return@launch }
            }
            _state.update { it.copy(transfer = null, folderCut = walk.cut, finished = safePcName(top) to true, finishedCount = 1, finishedFolder = true) }
        }
    }

    private suspend fun uploadOne(open: () -> InputStream?, name: String, dir: String?, size: Long?, index: Int, count: Int): Pair<String, QuickError?> {
        _state.update { it.copy(transfer = FileTransferProgress(name, true, 0, size, index, count)) }
        val (saved, error) = withContext(Dispatchers.IO) {
            val input = runCatching { open() }.getOrNull() ?: return@withContext null to QuickError.FAILED
            input.use { stream ->
                mover.push(stream, name, dir) { done -> _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done)) } }
            }
        }
        return (saved ?: name) to error
    }

    /** Stops the transfer; a half-downloaded document is removed, a half-sent file stays a .pclink-part on the PC. */
    fun cancel() {
        job?.cancel()
        _state.update { it.copy(transfer = null, scanning = false) }
    }

    private fun describe(uri: Uri): Pair<String, Long?> =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else (c.getString(0) ?: "arquivo") to (if (c.isNull(1)) null else c.getLong(1))
            }
        }.getOrNull() ?: ("arquivo" to null)
}

/** A folder tree the person picked on this phone (Storage Access Framework), for folder transfers (0.10.1). */
class PhoneFolders(private val context: android.content.Context, private val tree: Uri) {
    private val resolver get() = context.contentResolver
    val root: Uri = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))

    fun name(doc: Uri): String = runCatching {
        resolver.query(doc, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: "pasta"

    /** The documents directly inside [doc], or null when they cannot be read. */
    fun children(doc: Uri): Pair<List<TreeItem<Uri>>, Boolean>? = runCatching {
        val uri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, android.provider.DocumentsContract.getDocumentId(doc))
        val cols = arrayOf(
            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_SIZE,
        )
        resolver.query(uri, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val dir = c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR
                    add(TreeItem(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id), c.getString(1) ?: "arquivo", dir,
                        if (c.isNull(3)) null else c.getLong(3)))
                }
            } to false
        }
    }.getOrNull()

    /** The folder [name] inside [parent], made when missing. */
    fun child(parent: Uri, name: String): Uri? {
        val safe = safePcName(name)
        children(parent)?.first?.firstOrNull { it.dir && it.name == safe }?.let { return it.key }
        return runCatching {
            android.provider.DocumentsContract.createDocument(resolver, parent, android.provider.DocumentsContract.Document.MIME_TYPE_DIR, safe)
        }.getOrNull()
    }

    /** A new empty file [name] inside [parent] (the phone picks another name if it is taken). */
    fun newFile(parent: Uri, name: String): Uri? = runCatching {
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        android.provider.DocumentsContract.createDocument(resolver, parent, mime, name)
    }.getOrNull()
}

private fun <T> CommandDto.decode(serializer: kotlinx.serialization.KSerializer<T>): T? =
    result?.let { runCatching { PcLinkJson.decodeFromJsonElement(serializer, it) }.getOrNull() }
