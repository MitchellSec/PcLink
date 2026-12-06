package dev.pclink.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SessionKind { DESKTOP, GAME, FILES }

@Serializable
enum class ConnectionMethod { WEBRTC, TAILSCALE, RELAY }

@Serializable
enum class SessionState { REQUESTED, ACCEPTED, ACTIVE, ENDED, REJECTED, FAILED }

@Serializable
data class CreateSessionRequest(
    val deviceId: String,
    val kind: SessionKind,
    val connectionMethod: ConnectionMethod,
    val monitorIndex: Int? = null,
    /** Codecs the phone can play, best first (0.9.0); null = JPEG frames only. */
    val video: List<String>? = null,
    /** Sound formats the phone can play (0.9.1); null = no sound. */
    val audio: List<String>? = null,
)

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
    val monitorIndex: Int? = null,
)

@Serializable
data class IceServerDto(val urls: List<String>, val username: String? = null, val credential: String? = null)

@Serializable
data class TurnCredentialsDto(val iceServers: List<IceServerDto>, val ttlSeconds: Long = 0)

/** Phone screen on the PC (0.11.0): the phone shows its own screen on one of its PCs, view only. */
@Serializable
data class PhoneScreenStartRequest(val phoneName: String)

@Serializable
data class PhoneScreenStarted(val sessionId: String)
