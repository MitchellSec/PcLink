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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

data class LiveUiState(
    val phase: LivePhase = LivePhase.STARTING,
    val frame: Bitmap? = null,
    val fps: Float = 0f,
    val end: LiveEnd? = null,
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

    init {
        start()
    }

    fun start() {
        if (loop?.isActive == true) return
        _state.value = LiveUiState()
        loop = viewModelScope.launch {
            when (val r = repo.startLiveView(deviceId, monitorIndex)) {
                is AppResult.Failure -> return@launch finish(liveEndFor(r.error))
                is AppResult.Success -> sessionId = r.value.id
            }
            _state.update { it.copy(phase = LivePhase.WAITING) }
            val id = sessionId ?: return@launch
            val fps = FpsMeter()
            var after = 0L
            var failures = 0
            while (isActive) {
                when (val r = repo.nextFrame(id, after)) {
                    is AppResult.Success -> {
                        failures = 0
                        val f = r.value ?: continue
                        after = f.seq
                        val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size) } ?: continue
                        _state.update { it.copy(phase = LivePhase.LIVE, frame = bmp, fps = fps.tick(System.currentTimeMillis())) }
                    }
                    is AppResult.Failure -> {
                        val e = r.error
                        val transient = e == AppError.Network || e == AppError.Timeout
                        if (transient && ++failures < 4) {
                            delay(1_000)
                            continue
                        }
                        sessionId = null
                        return@launch finish(liveEndFor(e))
                    }
                }
            }
        }
    }

    /** The phone ends it (button, back, or the app went to the background). */
    fun stop() {
        loop?.cancel()
        loop = null
        endOnServer()
        if (_state.value.phase != LivePhase.ENDED) finish(LiveEnd.USER)
    }

    private fun finish(end: LiveEnd) = _state.update { it.copy(phase = LivePhase.ENDED, end = end, fps = 0f) }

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
