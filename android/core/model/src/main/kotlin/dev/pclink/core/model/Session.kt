package dev.pclink.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SessionKind { DESKTOP, GAME, FILES }

@Serializable
enum class ConnectionMethod { WEBRTC, TAILSCALE }

@Serializable
enum class SessionState { REQUESTED, ACCEPTED, ACTIVE, ENDED, REJECTED, FAILED }

@Serializable
data class CreateSessionRequest(val deviceId: String, val kind: SessionKind, val connectionMethod: ConnectionMethod)

@Serializable
data class RemoteSessionDto(
    val id: String,
    val deviceId: String,
    val kind: SessionKind,
    val connectionMethod: ConnectionMethod,
    val state: SessionState,
    val createdAt: String? = null,
    val endedAt: String? = null,
    val endReason: String? = null,
)

@Serializable
data class IceServerDto(val urls: List<String>, val username: String? = null, val credential: String? = null)

@Serializable
data class TurnCredentialsDto(val iceServers: List<IceServerDto>, val ttlSeconds: Long = 0)
