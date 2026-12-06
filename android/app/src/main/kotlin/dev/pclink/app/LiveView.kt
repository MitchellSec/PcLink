package dev.pclink.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ErrorCode
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One frame of the PC's screen, as the server relayed it (PROTOCOL.md: Live screen view). */
class LiveFrame(val seq: Long, val jpeg: ByteArray, val width: Int, val height: Int)

enum class LivePhase { STARTING, WAITING, LIVE, ENDED }

/** Why the live view is not (or no longer) showing the screen; each maps to one message. */
enum class LiveEnd { USER, PC_STOPPED, PC_REFUSED, NO_PERMISSION, OFFLINE, PAUSED, LOST, FAILED }

/** Maps a server end reason / start error to what the phone says. Pure, so it is unit-tested. */
fun liveEndFor(reason: String?): LiveEnd = when (reason) {
    "USER_ENDED", "REPLACED" -> LiveEnd.USER
    "PC_ENDED", "CAPTURE_FAILED", "UPLOAD_FAILED" -> LiveEnd.PC_STOPPED
    "PERMISSION_DENIED", "PERMISSION_REVOKED" -> LiveEnd.NO_PERMISSION
    "REMOTE_ACCESS_PAUSED", "DEVICE_PAUSED" -> LiveEnd.PAUSED
    "DEVICE_OFFLINE" -> LiveEnd.OFFLINE
    "VIEWER_GONE", "TIMEOUT" -> LiveEnd.LOST
    "UNSUPPORTED_SESSION", "UNATTENDED_NOT_ALLOWED", "PC_REJECTED" -> LiveEnd.PC_REFUSED
    else -> LiveEnd.FAILED
}

fun liveEndFor(error: AppError): LiveEnd = when (error) {
    is AppError.Api -> when (error.code) {
        ErrorCode.SESSION_ENDED -> liveEndFor(error.detail)
        ErrorCode.PERMISSION_DENIED -> LiveEnd.NO_PERMISSION
        ErrorCode.DEVICE_OFFLINE -> LiveEnd.OFFLINE
        ErrorCode.DEVICE_PAUSED -> LiveEnd.PAUSED
        ErrorCode.NOT_FOUND -> LiveEnd.LOST
        else -> LiveEnd.FAILED
    }
    AppError.Network, AppError.Timeout -> LiveEnd.LOST
    else -> LiveEnd.FAILED
}

/** Frames per second over the last couple of seconds. */
class FpsMeter(private val windowMillis: Long = 2_000) {
    private val times = ArrayDeque<Long>()
    fun tick(now: Long): Float {
        times.addLast(now)
        while (times.isNotEmpty() && now - times.first() > windowMillis) times.removeFirst()
        if (times.size < 2) return 0f
        return (times.size - 1) * 1000f / (times.last() - times.first()).coerceAtLeast(1)
    }
}

/**
 * Where a touch lands on the PC monitor, normalized 0..1, or null outside the picture. The picture is drawn "fit"
 * inside a box of [boxW] x [boxH], then zoomed by [scale] around the box centre and moved by ([panX], [panY]).
 * Pure, so it is unit-tested.
 */
fun touchToScreen(
    touchX: Float, touchY: Float, boxW: Float, boxH: Float, imageW: Int, imageH: Int,
    scale: Float = 1f, panX: Float = 0f, panY: Float = 0f,
): Pair<Float, Float>? {
    if (boxW <= 0f || boxH <= 0f || imageW <= 0 || imageH <= 0 || scale <= 0f) return null
    val fit = minOf(boxW / imageW, boxH / imageH)
    val drawnW = imageW * fit
    val drawnH = imageH * fit
    val cx = boxW / 2f
    val cy = boxH / 2f
    val x = cx + (touchX - panX - cx) / scale
    val y = cy + (touchY - panY - cy) / scale
    val nx = (x - (boxW - drawnW) / 2f) / drawnW
    val ny = (y - (boxH - drawnH) / 2f) / drawnH
    return if (nx in 0f..1f && ny in 0f..1f) nx to ny else null
}

data class LiveUiState(
    val phase: LivePhase = LivePhase.STARTING,
    val frame: Bitmap? = null,
    val fps: Float = 0f,
    val end: LiveEnd? = null,
    /** One-finger gestures go to the PC (0.7.0); off = zoom and pan the picture. */
    val control: Boolean = false,
    /** AUTO, SHARP or FAST (0.8.0); sent to the PC with `session.quality`. */
    val quality: String = "AUTO",
    /** H.264 is drawn on a surface (0.9.0) instead of [frame]. */
    val video: Boolean = false,
    /** Size of the PC picture in video mode. */
    val videoSize: Pair<Int, Int>? = null,
    /** The PC is sending its sound (0.9.1). */
    val audio: Boolean = false,
    /** The person's choice: hear the PC's sound or not; kept for this screen. */
    val sound: Boolean = true,
)

/** View-only live screen of one PC monitor (0.6.0). Ends the session when the screen leaves. */
@HiltViewModel
class LiveViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val monitorIndex: Int = savedState.get<String>("monitor")?.toIntOrNull() ?: 0
    private val _state = MutableStateFlow(LiveUiState())
    val state: StateFlow<LiveUiState> = _state.asStateFlow()
    private var sessionId: String? = null
    private var loop: Job? = null
    private var audioJob: Job? = null

    init {
        start()
    }

    /** Where H.264 is drawn (the screen's TextureView); null while there is none. */
    private val surface = MutableStateFlow<android.view.Surface?>(null)

    fun attachSurface(s: android.view.Surface?) {
        surface.value = s
    }

    fun start() {
        if (loop?.isActive == true) return
        val video = h264Supported()
        _state.value = LiveUiState(quality = _state.value.quality, sound = _state.value.sound, video = video)
        loop = viewModelScope.launch {
            when (val r = repo.startLiveView(deviceId, monitorIndex, video, audio = true)) {
                is AppResult.Failure -> return@launch finish(liveEndFor(r.error))
                is AppResult.Success -> sessionId = r.value.id
            }
            _state.update { it.copy(phase = LivePhase.WAITING) }
            val id = sessionId ?: return@launch
            // One long stream for video and sound (0.9.6); an older server has none, then the polled requests (0.9.0).
            if (playStream(id, video)) return@launch
            audioJob = launch(Dispatchers.IO) { playAudio(id) } // cancelled by finish(), so "again" can start at once
            // H.264 first (0.9.0); the PC may answer with JPEG frames (older PC, no encoder) — then poll frames.
            if (video && !playVideo(id)) return@launch
            pollFrames(id)
        }
    }

    /** JPEG frames (0.6.0): the PC has no H.264 encoder, or the phone no decoder. Returns when the session ended. */
    private suspend fun pollFrames(id: String) = kotlinx.coroutines.coroutineScope {
        _state.update { it.copy(video = false) }
        val fps = FpsMeter()
        var after = 0L
        var failures = 0
        // Decode on another coroutine so the next frame is already being fetched (0.8.0); if decoding falls behind,
        // only the newest frame is kept.
        val frames = kotlinx.coroutines.channels.Channel<LiveFrame>(kotlinx.coroutines.channels.Channel.CONFLATED)
        launch(Dispatchers.Default) {
            for (f in frames) {
                val bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size) ?: continue
                val first = _state.value.phase != LivePhase.LIVE
                _state.update { it.copy(phase = LivePhase.LIVE, frame = bmp, fps = fps.tick(System.currentTimeMillis())) }
                if (first && _state.value.quality != "AUTO") sendQuality(_state.value.quality)
            }
        }
        try { while (isActive) {
            when (val r = repo.nextFrame(id, after)) {
                is AppResult.Success -> {
                    failures = 0
                    val f = r.value ?: continue
                    after = f.seq
                    frames.trySend(f)
                }
                is AppResult.Failure -> {
                    val e = r.error
                    val transient = e == AppError.Network || e == AppError.Timeout
                    if (transient && ++failures < 4) {
                        delay(1_000)
                        continue
                    }
                    sessionId = null
                    finish(liveEndFor(e))
                    return@coroutineScope
                }
            }
        } } finally { frames.close() } // lets the decoder (a child of this job) finish too
    }

    /**
     * Plays the session's stream (0.9.6): H.264 units and sound arrive on one long response as the PC sends them.
     * False when the server has no stream (older server: the caller polls instead); true once the session ended.
     * JPEG sessions poll frames beside the stream, which then carries only the sound. A new surface or a decoder
     * error reconnects, and the server starts again from the newest key unit.
     */
    private suspend fun playStream(id: String, video: Boolean): Boolean = kotlinx.coroutines.coroutineScope {
        val fps = FpsMeter()
        var player: H264Player? = null
        var playerSurface: android.view.Surface? = null
        var framesJob: Job? = null
        var connected = false
        var failures = 0
        val sound = AacPlayer()
        val pcm = PcmPlayer()
        val onFrame = {
            val now = System.currentTimeMillis()
            val rate = fps.tick(now)
            val first = _state.value.phase != LivePhase.LIVE
            if (first || now - lastUi >= 250) {
                lastUi = now
                _state.update { it.copy(phase = LivePhase.LIVE, fps = rate) }
                if (first && _state.value.quality != "AUTO") sendQuality(_state.value.quality)
            }
        }
        try {
            while (isActive) {
                val body = when (val r = repo.openLiveStream(id)) {
                    is AppResult.Success -> r.value ?: if (!connected) return@coroutineScope false else null
                    is AppResult.Failure -> {
                        val e = r.error
                        if ((e == AppError.Network || e == AppError.Timeout) && ++failures < 4) { delay(1_000); continue }
                        sessionId = null
                        finish(liveEndFor(e))
                        return@coroutineScope true
                    }
                }
                if (body == null) { // the session went away between two connections
                    sessionId = null
                    finish(LiveEnd.LOST)
                    return@coroutineScope true
                }
                connected = true
                // A blocking read only stops when its socket closes: close it when this coroutine is cancelled.
                val closer = launch(Dispatchers.IO) { try { kotlinx.coroutines.awaitCancellation() } finally { body.stop() } }
                val end: String? = try {
                    withContext(Dispatchers.IO) {
                        val input = java.io.DataInputStream(java.io.BufferedInputStream(body.body.byteStream(), 64 * 1024))
                        var result: String? = null
                        read@ while (isActive) {
                            when (val rec = readStreamRecord(input) ?: break@read) {
                                is StreamRecord.Hello -> {
                                    failures = 0
                                    if (rec.video == null && framesJob == null) {
                                        // JPEG frames: polled beside the stream; the session ends with them.
                                        framesJob = this@coroutineScope.launch {
                                            pollFrames(id)
                                            if (_state.value.phase == LivePhase.ENDED) this@coroutineScope.cancel()
                                        }
                                    }
                                }
                                is StreamRecord.Video -> {
                                    val u = rec.unit
                                    val s = surface.value
                                    if (s == null) { player?.release(); player = null; playerSurface = null; continue@read }
                                    if (s !== playerSurface || decoderBroken) {
                                        if (!u.key) break@read // reconnect: the server starts at the newest key unit
                                        player?.release()
                                        decoderBroken = false
                                        player = H264Player(s, onFrame) { decoderBroken = true }
                                        playerSurface = s
                                    }
                                    player?.submit(u)
                                    if (_state.value.videoSize != (u.width to u.height)) _state.update { it.copy(videoSize = u.width to u.height) }
                                }
                                is StreamRecord.Audio -> {
                                    if (!_state.value.audio) _state.update { it.copy(audio = true) }
                                    if (_state.value.sound) {
                                        if (rec.aac) sound.play(rec.rate, rec.channels, rec.data)
                                        else pcm.play(AudioChunk(rec.seq, rec.rate, rec.channels, rec.data))
                                    }
                                }
                                is StreamRecord.End -> { result = rec.reason; break@read }
                                StreamRecord.KeepAlive, StreamRecord.Unknown -> Unit
                            }
                        }
                        result
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (++failures >= 4) {
                        sessionId = null
                        finish(LiveEnd.LOST)
                        return@coroutineScope true
                    }
                    delay(1_000)
                    null
                } finally {
                    closer.cancel()
                    // Never on the main thread (it crashed on rotation in 0.9.6); cancelled first, so nothing is read (0.9.12).
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { body.close() }
                }
                if (end != null) {
                    sessionId = null
                    finish(liveEndFor(end))
                    return@coroutineScope true
                }
                if (video && framesJob == null && surface.value == null) surface.first { it != null }
            }
            true
        } finally {
            framesJob?.cancel()
            player?.release()
            sound.release()
            pcm.release()
        }
    }

    @Volatile private var decoderBroken = false
    @Volatile private var lastUi = 0L

    /**
     * Fetches H.264 units and plays them until the session ends (false) or the PC sends JPEG frames instead (true).
     * A new surface (the screen was recreated) or a decoder error starts again from the newest key unit.
     */
    private suspend fun playVideo(id: String): Boolean = kotlinx.coroutines.coroutineScope {
        val fps = FpsMeter()
        var after = 0L
        var failures = 0
        var player: H264Player? = null
        var playerSurface: android.view.Surface? = null
        val onFrame = {
            val now = System.currentTimeMillis()
            val rate = fps.tick(now)
            val first = _state.value.phase != LivePhase.LIVE
            // At 60 fps, the badge only needs a few updates a second.
            if (first || now - lastUi >= 250) {
                lastUi = now
                _state.update { it.copy(phase = LivePhase.LIVE, fps = rate) }
                if (first && _state.value.quality != "AUTO") sendQuality(_state.value.quality)
            }
        }
        try {
            while (isActive) {
                val s = surface.value ?: run {
                    player?.release(); player = null; playerSurface = null
                    surface.first { it != null }
                    null
                } ?: continue
                if (s !== playerSurface || decoderBroken) {
                    player?.release()
                    decoderBroken = false
                    player = H264Player(s, onFrame) { decoderBroken = true }
                    playerSurface = s
                    after = 0 // the server answers from the newest key unit
                }
                when (val r = repo.nextVideo(id, after)) {
                    is AppResult.Success -> {
                        failures = 0
                        val b = r.value ?: continue
                        b.units.forEach { player?.submit(it) }
                        b.units.lastOrNull()?.let { u ->
                            if (_state.value.videoSize != (u.width to u.height)) _state.update { it.copy(videoSize = u.width to u.height) }
                        }
                        after = b.lastSeq
                    }
                    is AppResult.Failure -> {
                        val e = r.error
                        if (e is AppError.Api && e.code == ErrorCode.VIDEO_UNAVAILABLE) return@coroutineScope true
                        val transient = e == AppError.Network || e == AppError.Timeout
                        if (transient && ++failures < 4) {
                            delay(1_000)
                            continue
                        }
                        sessionId = null
                        finish(liveEndFor(e))
                        return@coroutineScope false
                    }
                }
            }
            false
        } finally {
            player?.release()
        }
    }

    /**
     * Fetches and plays the PC's sound until the session ends or the PC has none (0.9.1). While muted nothing is
     * fetched; unmuting starts again from the newest sound. Sound problems never end the session.
     */
    private suspend fun playAudio(id: String) {
        val player = PcmPlayer()
        var after = 0L
        var failures = 0
        try {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                if (!_state.value.sound) {
                    player.release()
                    state.first { it.sound || it.phase == LivePhase.ENDED }
                    if (_state.value.phase == LivePhase.ENDED) return
                    after = 0
                }
                when (val r = repo.nextAudio(id, after)) {
                    is AppResult.Success -> {
                        failures = 0
                        val b = r.value ?: continue
                        if (!_state.value.audio) _state.update { it.copy(audio = true) }
                        if (_state.value.sound) b.chunks.forEach(player::play)
                        after = b.lastSeq
                    }
                    is AppResult.Failure -> {
                        val e = r.error
                        if ((e == AppError.Network || e == AppError.Timeout) && ++failures < 4) {
                            delay(1_000)
                            continue
                        }
                        return // no sound for this session (older PC, no playback device) or it ended
                    }
                }
            }
        } finally {
            player.release()
        }
    }

    fun setSound(on: Boolean) = _state.update { it.copy(sound = on) }

    fun setControl(on: Boolean) =
 _state.update { it.copy(control = on) }

    /** AUTO, SHARP or FAST: remembered for this screen and sent to the PC (again on a new session). */
    fun setQuality(quality: String) {
        _state.update { it.copy(quality = quality) }
        sendQuality(quality)
    }

    private fun sendQuality(quality: String) {
        val id = sessionId ?: return
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("sessionId", kotlinx.serialization.json.JsonPrimitive(id))
            put("quality", kotlinx.serialization.json.JsonPrimitive(quality))
        }
        repo.realtime.send("session.quality", payload, sessionId = id)
    }

    private var lastMove = 0L

    /** Sends one input event for the open session (PROTOCOL.md: Live screen view → Control). */
    private fun input(t: String, vararg fields: Pair<String, Any?>) {
        val id = sessionId ?: return
        if (_state.value.phase == LivePhase.ENDED) return
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("sessionId", kotlinx.serialization.json.JsonPrimitive(id))
            put("t", kotlinx.serialization.json.JsonPrimitive(t))
            fields.forEach { (k, v) ->
                when (v) {
                    null -> Unit
                    is Number -> put(k, kotlinx.serialization.json.JsonPrimitive(v))
                    is Boolean -> put(k, kotlinx.serialization.json.JsonPrimitive(v))
                    is List<*> -> put(k, kotlinx.serialization.json.JsonArray(v.map { kotlinx.serialization.json.JsonPrimitive(it.toString()) }))
                    else -> put(k, kotlinx.serialization.json.JsonPrimitive(v.toString()))
                }
            }
        }
        repo.realtime.send("session.input", payload, sessionId = id)
    }

    fun click(x: Float, y: Float, button: String = "left", double: Boolean = false) =
        input("mouse.click", "x" to x, "y" to y, "button" to button, "double" to (if (double) true else null))

    /** Moves are sent at most ~30 times a second; [force] for the first and last point of a drag. */
    fun move(x: Float, y: Float, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastMove < 33) return
        lastMove = now
        input("mouse.move", "x" to x, "y" to y)
    }

    fun button(down: Boolean, button: String = "left") = input("mouse.button", "button" to button, "down" to down)
    fun wheel(dy: Int) = input("mouse.wheel", "dy" to dy)
    fun key(key: String, mods: List<String> = emptyList()) = input("key", "key" to key, "mods" to mods.ifEmpty { null })
    fun text(text: String) {
        text.chunked(256).forEach { input("text", "text" to it) }
    }

    /** The phone ends it (button, back, or the app went to the background). */
    fun stop() {
        loop?.cancel()
        loop = null
        endOnServer()
        if (_state.value.phase != LivePhase.ENDED) finish(LiveEnd.USER)
    }

    private fun finish(end: LiveEnd) {
        audioJob?.cancel()
        audioJob = null
        _state.update { it.copy(phase = LivePhase.ENDED, end = end, fps = 0f) }
    }

    private fun endOnServer() {
        val id = sessionId ?: return
        sessionId = null
        // Outlives the screen: the PC must stop capturing even when the ViewModel is gone.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { repo.endLiveView(id) }
    }

    override fun onCleared() {
        loop?.cancel()
        endOnServer()
    }
}

/** Zoom (1x–6x) and pan of the live picture; the pan is the translation of its centre, as in a graphics layer. */
data class LiveZoom(val scale: Float = 1f, val panX: Float = 0f, val panY: Float = 0f) {
    /**
     * Applies a pinch: the point under the fingers' centroid ([cx], [cy]) stays under them, then moves by the pan. The
     * picture can never be dragged past its own edges, and at 1x it is centred again.
     */
    fun transform(cx: Float, cy: Float, dx: Float, dy: Float, zoom: Float, boxW: Float, boxH: Float): LiveZoom {
        val newScale = (scale * zoom).coerceIn(MIN, MAX)
        val z = newScale / scale
        val midX = boxW / 2f
        val midY = boxH / 2f
        val x = cx + dx - midX - (cx - midX - panX) * z
        val y = cy + dy - midY - (cy - midY - panY) * z
        val maxX = boxW * (newScale - 1f) / 2f
        val maxY = boxH * (newScale - 1f) / 2f
        return LiveZoom(newScale, x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    companion object {
        const val MIN = 1f
        const val MAX = 6f
    }
}
