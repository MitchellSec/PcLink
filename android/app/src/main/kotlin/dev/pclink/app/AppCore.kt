package dev.pclink.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ConnectConfirmRequest
import dev.pclink.core.model.ConnectPreviewDto
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.LoginRequest
import dev.pclink.core.model.PairingConfirmRequest
import dev.pclink.core.model.PairingPreviewDto
import dev.pclink.core.model.PairingPreviewRequest
import dev.pclink.core.model.Permission
import dev.pclink.core.model.RefreshRequest
import dev.pclink.core.model.RegisterRequest
import dev.pclink.core.network.AuthState
import dev.pclink.core.network.NetworkConfig
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.ServerEndpoint
import dev.pclink.core.model.ConnectionMethod
import dev.pclink.core.model.CreateSessionRequest
import dev.pclink.core.model.RemoteSessionDto
import dev.pclink.core.model.SessionKind
import dev.pclink.core.network.SessionManager
import dev.pclink.core.network.apiCall
import dev.pclink.core.model.PcLinkJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@HiltAndroidApp
class PcLinkApplication : Application()

/** Retrofit needs a fixed base URL; every request is redirected to the user's server by ServerUrlInterceptor. */
private const val PLACEHOLDER_BASE_URL = "http://pclink.invalid"

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideNetworkConfig(): NetworkConfig =
        NetworkConfig(PLACEHOLDER_BASE_URL, BuildConfig.VERSION_NAME, BuildConfig.GITHUB_REPO, BuildConfig.DEBUG)
}

/** The self-hosted server the user connected to (not a secret). */
@Singleton
class ServerStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pclink_server", Context.MODE_PRIVATE)

    /** The server the user chose, or the public PC Link server this build ships with (null when there is none). */
    val saved: String? get() = prefs.getString(KEY, null) ?: BuildConfig.API_BASE_URL.ifBlank { null }

    fun apply(url: String) {
        ServerEndpoint.set(url)
        prefs.edit().putString(KEY, url).apply()
    }

    fun restore() {
        saved?.let { ServerEndpoint.set(it) }
    }

    private companion object { const val KEY = "base_url" }
}

/**
 * The last PC list the server returned, so the app still shows the user's PCs (as offline) while the PC that hosts
 * the server is off. Not secret: names and hardware info only. Cleared on sign-out.
 */
@Singleton
class DeviceCache @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pclink_cache", Context.MODE_PRIVATE)
    private val serializer = ListSerializer(DeviceDto.serializer())

    fun read(): List<DeviceDto> = prefs.getString(KEY, null)
        ?.let { runCatching { PcLinkJson.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    fun write(devices: List<DeviceDto>) = prefs.edit().putString(KEY, PcLinkJson.encodeToString(serializer, devices)).apply()

    fun clear() = prefs.edit().remove(KEY).apply()

    private companion object { const val KEY = "devices" }
}

/** Whether the phone itself is on any network (Wi-Fi, mobile data, Ethernet…). */
@Singleton
class NetworkMonitor @Inject constructor(@ApplicationContext context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(current())
    val online: StateFlow<Boolean> = _online.asStateFlow()
    /** Counts every change of the phone's network (Wi-Fi to mobile, a VPN going up or down: 0.9.9). */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()
    private val _vpn = MutableStateFlow(vpnActive())
    /** A VPN (such as Tailscale) is up on this phone. */
    val vpn: StateFlow<Boolean> = _vpn.asStateFlow()

    init {
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { _online.value = true; changed() }
            override fun onLost(network: Network) { _online.value = current(); changed() }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { _vpn.value = vpnActive() }
        })
    }

    private fun changed() {
        _vpn.value = vpnActive()
        _changes.value += 1
    }

    @Suppress("DEPRECATION") // allNetworks: the only way to see a VPN that is not the default network
    private fun vpnActive(): Boolean =
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }

    private fun current(): Boolean =
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

/** Thin façade over the core network layer used by the screens. */
@Singleton
class PcLinkRepository @Inject constructor(
    private val api: PcLinkApi,
    private val session: SessionManager,
    val realtime: RealtimeChannel,
    private val server: ServerStore,
    private val cache: DeviceCache,
    val network: NetworkMonitor,
    @dev.pclink.core.network.AuthedClient private val http: OkHttpClient,
) {
    val authState: StateFlow<AuthState> get() = session.state

    private val probe = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

    suspend fun start() {
        server.restore()
        session.restore()
        if (session.isLoggedIn && server.saved != null) realtime.start()
    }

    val savedServer: String? get() = server.saved

    private suspend fun healthy(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            probe.newCall(Request.Builder().url("$url/actuator/health").build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /**
     * Makes sure the app talks to an address where the PC answers (0.9.9): the saved one, else the PC's Tailscale or
     * LAN address it reported last. Switches (and reconnects) when another one answers. False when none does.
     */
    suspend fun ensureServer(): Boolean = kotlinx.coroutines.coroutineScope {
        val saved = server.saved ?: return@coroutineScope false
        if (healthy(saved)) return@coroutineScope true
        val others = serverCandidates(saved, cache.read()).drop(1)
        if (others.isEmpty()) return@coroutineScope false
        val answers = others.map { url -> async { url to healthy(url) } }.awaitAll()
        val found = answers.firstOrNull { it.second }?.first ?: return@coroutineScope false
        server.apply(found)
        reconnect()
        true
    }

    /**
     * "Atualizar" (0.9.9): drops connections opened on the previous network and reconnects the live channel now
     * instead of after its back-off, so the list is fresh without reopening the app.
     */
    fun reconnect() {
        http.connectionPool.evictAll()
        if (session.isLoggedIn && server.saved != null && realtime.state.value != dev.pclink.core.network.RealtimeState.CONNECTED) {
            realtime.stop()
            realtime.start()
        }
    }

    /** Whether the PC Link server answers at this host (the PC's Tailscale address, for the profile). */
    suspend fun answersAt(host: String): Boolean = healthy("http://$host:${ConnectionCode.SERVER_PORT}")

    /** Checks `/actuator/health` before saving the server. */
    suspend fun connect(input: String): Boolean = withContext(Dispatchers.IO) {
        val url = ServerEndpoint.normalize(input) ?: return@withContext false
        val ok = runCatching {
            probe.newCall(Request.Builder().url("$url/actuator/health").build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (ok) server.apply(url)
        ok
    }

    /**
     * Connect by code (personal servers): points the app at the server inside the connection code and asks it which
     * PC the code belongs to. Nothing is saved until [connectConfirm].
     */
    suspend fun connectPreview(code: ConnectionCode): AppResult<ConnectPreviewDto> {
        ServerEndpoint.set(code.serverUrl)
        return apiCall { api.connectPreview(PairingPreviewRequest(code.code)) }
    }

    /** Signs this phone in as the server's owner with the code, then remembers the server. */
    suspend fun connectConfirm(code: ConnectionCode): AppResult<Unit> {
        ServerEndpoint.set(code.serverUrl)
        val r = apiCall { api.connectConfirm(ConnectConfirmRequest(code.code, deviceName(), "ANDROID", localeTag())) }
        return when (r) {
            is AppResult.Success -> {
                server.apply(code.serverUrl)
                session.onLogin(r.value)
                realtime.start()
                AppResult.Success(Unit)
            }
            is AppResult.Failure -> r
        }
    }

    suspend fun login(email: String, password: String): AppResult<Unit> {
        val r = apiCall { api.login(LoginRequest(email.trim(), password, deviceName())) }
        return when (r) {
            is AppResult.Success -> { session.onLogin(r.value); realtime.start(); AppResult.Success(Unit) }
            is AppResult.Failure -> r
        }
    }

    suspend fun register(name: String, email: String, password: String): AppResult<Unit> {
        val locale = localeTag()
        return when (val r = apiCall { api.register(RegisterRequest(email.trim(), password, name.trim(), locale)) }) {
            is AppResult.Success -> login(email, password)
            is AppResult.Failure -> r
        }
    }

    suspend fun logout() {
        realtime.stop()
        session.currentRefreshToken()?.let { token -> apiCall { api.logout(RefreshRequest(token)) } }
        session.logoutLocally()
        cache.clear()
    }

    suspend fun devices(): AppResult<List<DeviceDto>> =
        apiCall { api.devices() }.also { if (it is AppResult.Success) cache.write(it.value) }

    /** The last known PCs, all marked offline (used while the server cannot be reached). */
    fun cachedDevices(): List<DeviceDto> = cache.read().map { it.copy(online = false) }
    suspend fun device(id: String): AppResult<DeviceDto> = apiCall { api.device(id) }
    suspend fun latestTelemetry(id: String): AppResult<dev.pclink.core.model.TelemetrySample> = apiCall { api.latestTelemetry(id) }
    suspend fun telemetryHistory(id: String, hours: Int): AppResult<List<dev.pclink.core.model.TelemetrySummary>> =
        apiCall { api.telemetryHistory(id, hours) }

    /** For background work (alerts): points the client at the saved server and session; false when signed out. */
    suspend fun prepareBackground(): Boolean {
        server.restore()
        session.restore()
        return session.isLoggedIn && server.saved != null
    }
    suspend fun removeDevice(id: String): AppResult<Unit> = apiCall { api.deleteDevice(id) }

    /** Grants or withdraws one permission for this account on the PC, keeping the others as they are. */
    suspend fun setPermission(device: DeviceDto, permission: Permission, granted: Boolean): AppResult<DeviceDto> {
        val perms = (device.permissions.toSet().let { if (granted) it + permission else it - permission }).sortedBy { it.ordinal }
        return apiCall { api.updatePermissions(device.id, dev.pclink.core.model.UpdatePermissionsRequest(perms, device.unattendedAccess)) }
    }

    /**
     * Sends a command and waits for its final status: `command.update` over the WebSocket, with `GET .../commands/{id}`
     * every 1.5 s as a fallback. The PC lets a command expire after 60 s, so 75 s covers the EXPIRED transition.
     */
    suspend fun runCommand(
        deviceId: String,
        type: dev.pclink.core.model.CommandType,
        params: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
    ): AppResult<dev.pclink.core.model.CommandDto> {
        val nonce = java.util.UUID.randomUUID().toString().replace("-", "")
        val created = apiCall { api.createCommand(deviceId, dev.pclink.core.model.CreateCommandRequest(type, params, nonce)) }
        val cmd = (created as? AppResult.Success)?.value ?: return created
        if (cmd.status.isTerminal) return created
        val final = kotlinx.coroutines.withTimeoutOrNull(75_000) {
            kotlinx.coroutines.flow.channelFlow {
                launch {
                    realtime.events.collect { env ->
                        if (env.type != dev.pclink.core.model.WsTypes.COMMAND_UPDATE) return@collect
                        val u = runCatching {
                            PcLinkJson.decodeFromJsonElement(dev.pclink.core.model.CommandUpdatePayload.serializer(), env.payload)
                        }.getOrNull()
                        if (u?.commandId == cmd.id) send(cmd.copy(status = u.status, result = u.result, error = u.error))
                    }
                }
                launch {
                    while (true) {
                        kotlinx.coroutines.delay(1_500)
                        val r = apiCall { api.command(deviceId, cmd.id) }
                        if (r is AppResult.Success) send(r.value)
                    }
                }
            }.first { it.status.isTerminal }
        }
        return if (final != null) AppResult.Success(final) else AppResult.Failure(AppError.Timeout)
    }

    /** Downloads a finished SCREENSHOT command's JPEG (the server hands it out once, then drops it). */
    suspend fun screenshot(deviceId: String, commandId: String): AppResult<ByteArray> =
        when (val r = apiCall { api.screenshot(deviceId, commandId) }) {
            is AppResult.Success -> withContext(Dispatchers.IO) { r.value.use { AppResult.Success(it.bytes()) } }
            is AppResult.Failure -> r
        }

    /** Takes a finished CLIPBOARD_GET command's text (the server hands it out once, then drops it). */
    suspend fun clipboard(deviceId: String, commandId: String): AppResult<String> =
        when (val r = apiCall { api.clipboard(deviceId, commandId) }) {
            is AppResult.Success -> withContext(Dispatchers.IO) { r.value.use { AppResult.Success(it.bytes().toString(Charsets.UTF_8)) } }
            is AppResult.Failure -> r
        }

    /** Takes a finished FILE_READ command's chunk (0.9.5; the server hands it out once, then drops it). */
    suspend fun fileChunk(deviceId: String, commandId: String): AppResult<ByteArray> =
        when (val r = apiCall { api.fileChunk(deviceId, commandId) }) {
            is AppResult.Success -> withContext(Dispatchers.IO) { r.value.use { AppResult.Success(it.bytes()) } }
            is AppResult.Failure -> r
        }

    /** Hands a FILE_WRITE chunk to the server before the command that names it (0.9.5). */
    suspend fun putFileChunk(deviceId: String, chunkId: String, bytes: ByteArray): AppResult<Unit> = apiCall {
        api.putFileChunk(deviceId, chunkId, bytes.toRequestBody("application/octet-stream".toMediaType()))
    }

    // ---------- phone screen on the PC (0.11.0) ----------

    suspend fun startPhoneScreen(deviceId: String, phoneName: String): AppResult<String> =
        when (val r = apiCall { api.startPhoneScreen(deviceId, dev.pclink.core.model.PhoneScreenStartRequest(phoneName)) }) {
            is AppResult.Success -> AppResult.Success(r.value.sessionId)
            is AppResult.Failure -> r
        }

    /** Returns once the PC took the previous frame (one in flight). */
    suspend fun putPhoneFrame(deviceId: String, sessionId: String, width: Int, height: Int, jpeg: ByteArray): AppResult<Unit> = apiCall {
        api.putPhoneFrame(deviceId, sessionId, width, height, jpeg.toRequestBody("image/jpeg".toMediaType()))
    }

    suspend fun stopPhoneScreen(deviceId: String, sessionId: String): AppResult<Unit> = apiCall { api.stopPhoneScreen(deviceId, sessionId) }

    // ---------- live screen view (0.6.0) ----------

    /** [video]: ask the PC for H.264 (0.9.0); it may still answer with JPEG frames. [audio]: ask for its sound (0.9.1). */
    suspend fun startLiveView(deviceId: String, monitorIndex: Int, video: Boolean = false, audio: Boolean = false): AppResult<RemoteSessionDto> =
        apiCall {
            api.createSession(CreateSessionRequest(deviceId, SessionKind.DESKTOP, ConnectionMethod.RELAY, monitorIndex,
                video = if (video) listOf("H264") else null, audio = if (audio) listOf("AAC", "PCM16") else null))
        }

    /**
     * Opens the session's stream (0.9.6). Success(null) when the server has none (404: an older server, which then
     * gets the polled requests instead). The caller closes the body.
     */
    suspend fun openLiveStream(sessionId: String): AppResult<LiveStreamBody?> = withContext(Dispatchers.IO) {
        try {
            val call = api.sessionStream(sessionId)
            val r = call.execute()
            when {
                r.isSuccessful -> AppResult.Success(r.body()?.let { LiveStreamBody(call, it) })
                r.code() == 404 -> { r.errorBody()?.close(); AppResult.Success(null) }
                else -> AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromHttp(r.code(), r.errorBody()?.string()))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromThrowable(e))
        }
    }

    /** Waits (up to ~8 s on the server) for sound newer than [after]; Success(null) when nothing played. */
    suspend fun nextAudio(sessionId: String, after: Long): AppResult<AudioBatch?> = withContext(Dispatchers.IO) {
        try {
            val r = api.sessionAudio(sessionId, after)
            when {
                r.code() == 204 -> AppResult.Success(null)
                r.isSuccessful -> {
                    val chunks = parseAudioRecords(r.body()?.use { it.bytes() } ?: ByteArray(0))
                    val last = r.headers()["X-Audio-Seq"]?.toLongOrNull() ?: chunks.lastOrNull()?.seq ?: after
                    AppResult.Success(AudioBatch(last, chunks))
                }
                else -> AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromHttp(r.code(), r.errorBody()?.string()))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromThrowable(e))
        }
    }

    /** Waits (up to ~8 s on the server) for H.264 units newer than [after]; Success(null) when none arrived. */
    suspend fun nextVideo(sessionId: String, after: Long): AppResult<VideoBatch?> = withContext(Dispatchers.IO) {
        try {
            val r = api.sessionVideo(sessionId, after)
            when {
                r.code() == 204 -> AppResult.Success(null)
                r.isSuccessful -> {
                    val units = parseVideoRecords(r.body()?.use { it.bytes() } ?: ByteArray(0))
                    val last = r.headers()["X-Video-Seq"]?.toLongOrNull() ?: units.lastOrNull()?.seq ?: after
                    AppResult.Success(VideoBatch(last, units))
                }
                else -> AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromHttp(r.code(), r.errorBody()?.string()))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromThrowable(e))
        }
    }

    suspend fun endLiveView(sessionId: String): AppResult<Unit> = apiCall { api.endSession(sessionId) }

    /** Waits (up to ~8 s on the server) for a frame newer than [after]; Success(null) when none arrived. */
    suspend fun nextFrame(sessionId: String, after: Long): AppResult<LiveFrame?> = withContext(Dispatchers.IO) {
        try {
            val r = api.sessionFrame(sessionId, after)
            when {
                r.code() == 204 -> AppResult.Success(null)
                r.isSuccessful -> {
                    val bytes = r.body()?.use { it.bytes() } ?: ByteArray(0)
                    AppResult.Success(LiveFrame(
                        seq = r.headers()["X-Frame-Seq"]?.toLongOrNull() ?: (after + 1),
                        jpeg = bytes,
                        width = r.headers()["X-Frame-Width"]?.toIntOrNull() ?: 0,
                        height = r.headers()["X-Frame-Height"]?.toIntOrNull() ?: 0,
                    ))
                }
                else -> AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromHttp(r.code(), r.errorBody()?.string()))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Failure(dev.pclink.core.network.ErrorMapper.fromThrowable(e))
        }
    }

    suspend fun preview(code: String): AppResult<PairingPreviewDto> =
        apiCall { api.pairingPreview(PairingPreviewRequest(normalizeCode(code))) }

    suspend fun confirm(code: String, name: String): AppResult<DeviceDto> =
        apiCall { api.pairingConfirm(PairingConfirmRequest(normalizeCode(code), name.trim(), listOf(Permission.MONITOR), false)) }

    /** Accepts the 8-character code or a whole connection code (its last 8 symbols are the pairing code). */
    private fun normalizeCode(code: String) = ConnectionCode.clean(code).let { if (it.length == ConnectionCode.LENGTH) it.takeLast(8) else it }

    private fun localeTag() = if (Locale.getDefault().language == "pt") "pt-BR" else "en"

    private fun deviceName(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(64)
}

fun AppError.isInvalidCredentials() = this is AppError.Api && this.code == dev.pclink.core.model.ErrorCode.INVALID_CREDENTIALS

/**
 * An open live stream (0.9.12). [stop] cancels the call: the socket closes at once and a blocked read ends with an
 * error. Closing the body instead tried to read the rest of the stream while another thread was reading it, and the
 * app crashed on "Encerrar".
 */
class LiveStreamBody(private val call: retrofit2.Call<okhttp3.ResponseBody>, val body: okhttp3.ResponseBody) {
    fun stop() = call.cancel()
    fun close() { call.cancel(); runCatching { body.close() } }
}
