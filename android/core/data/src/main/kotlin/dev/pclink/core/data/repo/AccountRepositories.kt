package dev.pclink.core.data.repo

import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ChangePasswordRequest
import dev.pclink.core.model.GitHubReleaseDto
import dev.pclink.core.model.NotificationPreferencesDto
import dev.pclink.core.model.PushTokenRequest
import dev.pclink.core.model.RemoteSessionDto
import dev.pclink.core.model.TurnCredentialsDto
import dev.pclink.core.model.UpdateMeRequest
import dev.pclink.core.model.UserDto
import dev.pclink.core.model.UserSessionDto
import dev.pclink.core.model.AppError
import dev.pclink.core.model.ConnectionMethod
import dev.pclink.core.model.CreateSessionRequest
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.SessionKind
import dev.pclink.core.model.onSuccess
import dev.pclink.core.network.GitHubApi
import dev.pclink.core.network.NetworkConfig
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.SessionManager
import dev.pclink.core.network.apiCall
import javax.inject.Inject
import javax.inject.Singleton

interface ProfileRepository {
    suspend fun me(): AppResult<UserDto>
    suspend fun updateDisplayName(name: String): AppResult<UserDto>
    suspend fun changePassword(current: String, new: String): AppResult<Unit>
    suspend fun sessions(): AppResult<List<UserSessionDto>>
    suspend fun revokeSession(id: String): AppResult<Unit>
}

@Singleton
class DefaultProfileRepository @Inject constructor(
    private val api: PcLinkApi,
    private val session: SessionManager,
) : ProfileRepository {
    override suspend fun me() = apiCall { api.me() }.onSuccess(session::updateUser)
    override suspend fun updateDisplayName(name: String) =
        apiCall { api.updateMe(UpdateMeRequest(displayName = name.trim())) }.onSuccess(session::updateUser)
    override suspend fun changePassword(current: String, new: String) = apiCall { api.changePassword(ChangePasswordRequest(current, new)) }
    override suspend fun sessions() = apiCall { api.sessions() }
    override suspend fun revokeSession(id: String) = apiCall { api.revokeSession(id) }
}

interface NotificationsRepository {
    suspend fun preferences(): AppResult<NotificationPreferencesDto>
    suspend fun update(prefs: NotificationPreferencesDto): AppResult<NotificationPreferencesDto>
    suspend fun registerPushToken(token: String): AppResult<Unit>
}

@Singleton
class DefaultNotificationsRepository @Inject constructor(private val api: PcLinkApi) : NotificationsRepository {
    override suspend fun preferences() = apiCall { api.notificationPreferences() }
    override suspend fun update(prefs: NotificationPreferencesDto) = apiCall { api.updateNotificationPreferences(prefs) }
    override suspend fun registerPushToken(token: String) = apiCall { api.putPushToken(PushTokenRequest(token, "ANDROID")) }
}

interface RemoteSessionsRepository {
    suspend fun create(deviceId: String, kind: SessionKind, method: ConnectionMethod): AppResult<RemoteSessionDto>
    suspend fun end(sessionId: String): AppResult<Unit>
    suspend fun turnCredentials(): AppResult<TurnCredentialsDto>
}

@Singleton
class DefaultRemoteSessionsRepository @Inject constructor(private val api: PcLinkApi) : RemoteSessionsRepository {
    override suspend fun create(deviceId: String, kind: SessionKind, method: ConnectionMethod) =
        apiCall { api.createSession(CreateSessionRequest(deviceId, kind, method)) }
    override suspend fun end(sessionId: String) = apiCall { api.endSession(sessionId) }
    override suspend fun turnCredentials() = apiCall { api.turnCredentials() }
}

sealed interface UpdateCheck {
    data class UpToDate(val latest: String) : UpdateCheck
    data class Available(val latest: String, val url: String?) : UpdateCheck
    /** Repository has no published release yet (GitHub 404). */
    data object NoReleases : UpdateCheck
}

interface UpdatesRepository {
    suspend fun check(currentVersion: String): AppResult<UpdateCheck>
}

@Singleton
class DefaultUpdatesRepository @Inject constructor(
    private val github: GitHubApi,
    private val config: NetworkConfig,
) : UpdatesRepository {
    override suspend fun check(currentVersion: String): AppResult<UpdateCheck> {
        val parts = config.githubRepo.split('/')
        if (parts.size != 2) return AppResult.Success(UpdateCheck.NoReleases)
        return when (val r = apiCall { github.latestRelease(parts[0], parts[1]) }) {
            is AppResult.Success -> AppResult.Success(compare(currentVersion, r.value))
            is AppResult.Failure -> {
                val e = r.error
                if (e is AppError.Api && e.code == ErrorCode.NOT_FOUND) AppResult.Success(UpdateCheck.NoReleases) else r
            }
        }
    }

    companion object {
        fun compare(current: String, release: GitHubReleaseDto): UpdateCheck {
            val latest = release.tag_name.trimStart('v', 'V')
            return if (isNewer(latest, current)) UpdateCheck.Available(latest, release.html_url) else UpdateCheck.UpToDate(latest)
        }

        fun isNewer(candidate: String, current: String): Boolean {
            fun parse(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parse(candidate); val b = parse(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
