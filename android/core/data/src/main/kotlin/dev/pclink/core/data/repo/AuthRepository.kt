package dev.pclink.core.data.repo

import dev.pclink.core.data.db.PcLinkDatabase
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.EmailRequest
import dev.pclink.core.model.LoginRequest
import dev.pclink.core.model.RefreshRequest
import dev.pclink.core.model.RegisterRequest
import dev.pclink.core.model.UserDto
import dev.pclink.core.model.map
import dev.pclink.core.network.AuthState
import dev.pclink.core.network.LogoutReason
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.SessionManager
import dev.pclink.core.network.apiCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

interface AuthRepository {
    val authState: StateFlow<AuthState>
    val user: StateFlow<UserDto?>
    val logouts: Flow<LogoutReason>
    suspend fun restore()
    suspend fun login(email: String, password: String, deviceName: String): AppResult<UserDto>
    suspend fun register(email: String, password: String, displayName: String, locale: String): AppResult<String>
    suspend fun resendVerification(email: String): AppResult<Unit>
    suspend fun forgotPassword(email: String): AppResult<Unit>
    suspend fun logout()
}

@Singleton
class DefaultAuthRepository @Inject constructor(
    private val api: PcLinkApi,
    private val session: SessionManager,
    private val realtime: RealtimeChannel,
    private val db: PcLinkDatabase,
) : AuthRepository {
    override val authState: StateFlow<AuthState> = session.state
    override val user: StateFlow<UserDto?> = session.user
    override val logouts: Flow<LogoutReason> = session.logouts

    override suspend fun restore() = session.restore()

    override suspend fun login(email: String, password: String, deviceName: String): AppResult<UserDto> {
        val r = apiCall { api.login(LoginRequest(email.trim(), password, deviceName, "ANDROID")) }
        if (r is AppResult.Success) session.onLogin(r.value)
        return r.map { it.user }
    }

    override suspend fun register(email: String, password: String, displayName: String, locale: String) =
        apiCall { api.register(RegisterRequest(email.trim(), password, displayName.trim(), locale)) }.map { it.userId }

    override suspend fun resendVerification(email: String) = apiCall { api.resendVerification(EmailRequest(email.trim())) }

    override suspend fun forgotPassword(email: String) = apiCall { api.forgotPassword(EmailRequest(email.trim())) }

    override suspend fun logout() {
        session.currentRefreshToken()?.let { token -> apiCall { api.logout(RefreshRequest(token)) } }
        realtime.stop()
        db.devices().clear()
        session.logoutLocally(LogoutReason.USER)
    }
}
