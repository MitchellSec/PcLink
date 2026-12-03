package dev.pclink.core.network

import dev.pclink.core.model.AppResult
import dev.pclink.core.model.DeviceIdPayload
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.WsEnvelope
import dev.pclink.core.model.WsTypes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class RealtimeState { DISCONNECTED, CONNECTING, CONNECTED }

/** Abstraction used by repositories so they can be unit-tested without sockets. */
interface RealtimeChannel {
    val state: StateFlow<RealtimeState>
    val events: SharedFlow<WsEnvelope>
    fun start()
    fun stop()
    fun send(type: String, payload: JsonObject, sessionId: String? = null, deviceId: String? = null): Boolean
    fun subscribeTelemetry(deviceId: String)
    fun unsubscribeTelemetry(deviceId: String)
}

/**
 * Single user WebSocket (PROTOCOL.md §2): obtains a one-time ticket, connects to `/ws?ticket=`,
 * reconnects with [BackoffPolicy] and immediately when connectivity returns, and re-sends
 * telemetry subscriptions after every reconnect.
 */
class RealtimeClient(
    private val okHttp: OkHttpClient,
    private val api: PcLinkApi,
    private val config: NetworkConfig,
    private val session: SessionManager,
    private val connectivity: ConnectivityObserver,
    private val scope: CoroutineScope,
    private val backoff: BackoffPolicy = BackoffPolicy(),
) : RealtimeChannel {

    private val _state = MutableStateFlow(RealtimeState.DISCONNECTED)
    override val state: StateFlow<RealtimeState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<WsEnvelope>(extraBufferCapacity = 128)
    override val events: SharedFlow<WsEnvelope> = _events.asSharedFlow()

    private val telemetrySubs = ConcurrentHashMap<String, Int>()
    @Volatile private var socket: WebSocket? = null
    private var loop: Job? = null

    @Synchronized
    override fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch { runLoop() }
    }

    @Synchronized
    override fun stop() {
        loop?.cancel()
        loop = null
        socket?.close(NORMAL_CLOSURE, "client stop")
        socket = null
        _state.value = RealtimeState.DISCONNECTED
    }

    private suspend fun runLoop() {
        var attempt = 0
        while (scope.isActive) {
            if (!session.isLoggedIn) session.state.first { it is AuthState.LoggedIn }
            if (!connectivity.isOnline.value) {
                connectivity.isOnline.first { it }
                attempt = 0
            }
            _state.value = RealtimeState.CONNECTING
            val opened = when (val ticket = apiCall { api.wsTicket() }) {
                is AppResult.Success -> connectOnce(ticket.value.ticket)
                is AppResult.Failure -> false
            }
            _state.value = RealtimeState.DISCONNECTED
            if (opened) attempt = 0
            if (!connectivity.isOnline.value) continue
            delay(backoff.delayFor(attempt++))
        }
    }

    /** Suspends until the socket closes. Returns true if it had opened successfully. */
    private suspend fun connectOnce(ticket: String): Boolean {
        val closed = CompletableDeferred<Boolean>()
        var didOpen = false
        val request = Request.Builder().url(config.webSocketUrl(ticket)).build()
        val ws = okHttp.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                didOpen = true
                _state.value = RealtimeState.CONNECTED
                telemetrySubs.keys.forEach { sendTelemetry(WsTypes.TELEMETRY_SUBSCRIBE, it, webSocket) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { PcLinkJson.decodeFromString(WsEnvelope.serializer(), text) }
                    .onSuccess { _events.tryEmit(it) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(NORMAL_CLOSURE, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(didOpen) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { closed.complete(didOpen) }
        })
        socket = ws
        return try {
            closed.await()
        } finally {
            if (socket === ws) socket = null
            ws.cancel()
        }
    }

    override fun send(type: String, payload: JsonObject, sessionId: String?, deviceId: String?): Boolean {
        val ws = socket ?: return false
        return ws.send(encode(type, payload, sessionId, deviceId))
    }

    override fun subscribeTelemetry(deviceId: String) {
        val count = telemetrySubs.merge(deviceId, 1, Int::plus) ?: 1
        if (count == 1) socket?.let { sendTelemetry(WsTypes.TELEMETRY_SUBSCRIBE, deviceId, it) }
    }

    override fun unsubscribeTelemetry(deviceId: String) {
        val remaining = telemetrySubs.computeIfPresent(deviceId) { _, c -> if (c <= 1) null else c - 1 }
        if (remaining == null) socket?.let { sendTelemetry(WsTypes.TELEMETRY_UNSUBSCRIBE, deviceId, it) }
    }

    private fun sendTelemetry(type: String, deviceId: String, ws: WebSocket) {
        val payload = PcLinkJson.encodeToJsonElement(DeviceIdPayload(deviceId)).jsonObject
        ws.send(encode(type, payload, null, deviceId))
    }

    companion object {
        private const val NORMAL_CLOSURE = 1000

        fun encode(type: String, payload: JsonObject, sessionId: String?, deviceId: String?): String =
            PcLinkJson.encodeToString(
                WsEnvelope.serializer(),
                WsEnvelope(
                    v = 1,
                    id = UUID.randomUUID().toString(),
                    type = type,
                    ts = Instant.now().toString(),
                    sessionId = sessionId,
                    deviceId = deviceId,
                    payload = payload,
                ),
            )
    }
}
