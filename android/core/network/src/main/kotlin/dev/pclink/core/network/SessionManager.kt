package dev.pclink.core.network

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.RefreshRequest
import dev.pclink.core.model.TokenPair
import dev.pclink.core.model.UserDto
import dev.pclink.core.security.RefreshTokenStore
import dev.pclink.core.security.StoredSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AuthState {
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data class LoggedIn(val userId: String?) : AuthState
}

enum class LogoutReason { USER, TOKEN_REUSED, SESSION_EXPIRED }

sealed interface RefreshOutcome {
    data class Refreshed(val accessToken: String) : RefreshOutcome
    /** Refresh token rejected: session is over and local state was cleared. */
    data class LoggedOut(val reason: LogoutReason) : RefreshOutcome
    /** Transient failure (offline, 5xx): keep the session, fail the request. */
    data class Failed(val error: AppError) : RefreshOutcome
}

/**
 * Owns the token lifecycle: access token in memory only, refresh token encrypted at rest.
 * Refresh is serialized with a [Mutex] so concurrent 401s trigger a single rotation.
 */
@Singleton
class SessionManager @Inject constructor(
    private val store: RefreshTokenStore,
    private val refreshApi: AuthRefreshApi,
) {
    @Volatile private var accessToken: String? = null
    private val mutex = Mutex()

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _logouts = MutableSharedFlow<LogoutReason>(extraBufferCapacity = 4)
    val logouts: SharedFlow<LogoutReason> = _logouts.asSharedFlow()

    private val _user = MutableStateFlow<UserDto?>(null)
    val user: StateFlow<UserDto?> = _user.asStateFlow()

    val isLoggedIn: Boolean get() = _state.value is AuthState.LoggedIn

    fun currentAccessToken(): String? = accessToken

    /** Called once at startup. The access token is obtained lazily on the first request. */
    suspend fun restore() {
        val stored = store.read()
        _state.value = if (stored != null) AuthState.LoggedIn(stored.userId) else AuthState.LoggedOut
    }

    suspend fun onLogin(pair: TokenPair) = mutex.withLock {
        store.write(StoredSession(pair.refreshToken, pair.sessionId, pair.user.id))
        accessToken = pair.accessToken
        _user.value = pair.user
        _state.value = AuthState.LoggedIn(pair.user.id)
    }

    fun updateUser(user: UserDto) { _user.value = user }

    suspend fun currentSessionId(): String? = store.read()?.sessionId

    suspend fun currentRefreshToken(): String? = store.read()?.refreshToken

    /**
     * Refreshes unless another caller already did so after [failedAccessToken] was issued.
     */
    suspend fun refresh(failedAccessToken: String?): RefreshOutcome = mutex.withLock {
        val current = accessToken
        if (current != null && current != failedAccessToken) return@withLock RefreshOutcome.Refreshed(current)
        val stored = store.read() ?: return@withLock clearLocked(LogoutReason.SESSION_EXPIRED)
        when (val r = apiCall { refreshApi.refresh(RefreshRequest(stored.refreshToken)) }) {
            is AppResult.Success -> {
                val pair = r.value
                store.write(StoredSession(pair.refreshToken, pair.sessionId, pair.user.id))
                accessToken = pair.accessToken
                _user.value = pair.user
                _state.value = AuthState.LoggedIn(pair.user.id)
                RefreshOutcome.Refreshed(pair.accessToken)
            }
            is AppResult.Failure -> {
                val e = r.error
                if (e is AppError.Api && (e.status == 401 || e.status == 403 || e.code in TERMINAL_CODES)) {
                    clearLocked(if (e.code == ErrorCode.TOKEN_REUSED) LogoutReason.TOKEN_REUSED else LogoutReason.SESSION_EXPIRED)
                } else {
                    RefreshOutcome.Failed(e)
                }
            }
        }
    }

    suspend fun logoutLocally(reason: LogoutReason = LogoutReason.USER) {
        mutex.withLock { clearLocked(reason) }
    }

    private suspend fun clearLocked(reason: LogoutReason): RefreshOutcome.LoggedOut {
        accessToken = null
        _user.value = null
        store.clear()
        _state.value = AuthState.LoggedOut
        _logouts.tryEmit(reason)
        return RefreshOutcome.LoggedOut(reason)
    }

    private companion object {
        val TERMINAL_CODES = setOf(ErrorCode.TOKEN_REUSED, ErrorCode.TOKEN_EXPIRED, ErrorCode.UNAUTHORIZED)
    }
}
