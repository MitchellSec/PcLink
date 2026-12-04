package dev.pclink.app

import android.app.Application
import android.content.Context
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
import dev.pclink.core.network.SessionManager
import dev.pclink.core.network.apiCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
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

/** Thin façade over the core network layer used by the screens. */
@Singleton
class PcLinkRepository @Inject constructor(
    private val api: PcLinkApi,
    private val session: SessionManager,
    val realtime: RealtimeChannel,
    private val server: ServerStore,
) {
    val authState: StateFlow<AuthState> get() = session.state

    private val probe = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()

    suspend fun start() {
        server.restore()
        session.restore()
        if (session.isLoggedIn && server.saved != null) realtime.start()
    }

    val savedServer: String? get() = server.saved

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
    }

    suspend fun devices(): AppResult<List<DeviceDto>> = apiCall { api.devices() }
    suspend fun device(id: String): AppResult<DeviceDto> = apiCall { api.device(id) }
    suspend fun removeDevice(id: String): AppResult<Unit> = apiCall { api.deleteDevice(id) }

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
