package dev.pclink.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** WebSocket envelope (PROTOCOL.md §2). */
@Serializable
data class WsEnvelope(
    val v: Int = 1,
    val id: String,
    val type: String,
    val ts: String,
    val sessionId: String? = null,
    val deviceId: String? = null,
    val payload: JsonObject = JsonObject(emptyMap()),
)

object WsTypes {
    const val HELLO = "hello"
    const val ERROR = "error"
    const val DEVICE_STATUS = "device.status"
    const val TELEMETRY_SUBSCRIBE = "telemetry.subscribe"
    const val TELEMETRY_UNSUBSCRIBE = "telemetry.unsubscribe"
    const val TELEMETRY_SAMPLE = "telemetry.sample"
    const val SESSION_ACCEPTED = "session.accepted"
    const val SESSION_REJECTED = "session.rejected"
    const val SESSION_ENDED = "session.ended"
    const val SESSION_END = "session.end"
    const val SIGNAL_OFFER = "signal.offer"
    const val SIGNAL_ANSWER = "signal.answer"
    const val SIGNAL_ICE = "signal.ice"
    const val COMMAND_UPDATE = "command.update"
    const val SECURITY_EVENT = "security.event"
}

@Serializable
data class HelloPayload(val protocolVersion: Int, val principal: String, val serverTime: String? = null)

@Serializable
data class WsErrorPayload(val code: String, val message: String? = null, val refId: String? = null)

@Serializable
data class DeviceStatusPayload(val deviceId: String, val online: Boolean, val lastSeenAt: String? = null, val paused: Boolean = false, val locked: Boolean = false)

@Serializable
data class DeviceIdPayload(val deviceId: String)

@Serializable
data class SessionAcceptedPayload(val sessionId: String, val iceServers: List<IceServerDto> = emptyList())

@Serializable
data class SessionReasonPayload(val sessionId: String, val reason: String? = null)

@Serializable
data class SignalSdpPayload(val sessionId: String, val sdp: String)

@Serializable
data class SignalIcePayload(val sessionId: String, val candidate: String, val sdpMid: String? = null, val sdpMLineIndex: Int = 0)

@Serializable
data class CommandUpdatePayload(
    val commandId: String,
    val status: CommandStatus,
    val result: JsonObject? = null,
    val error: kotlinx.serialization.json.JsonElement? = null,
)

@Serializable
data class SecurityEventPayload(val event: String, val at: String? = null)
