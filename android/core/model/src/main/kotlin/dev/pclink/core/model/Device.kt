package dev.pclink.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Permission { MONITOR, REMOTE_CONTROL, FILES, CLIPBOARD, PROCESSES, POWER, MEDIA, SCREENSHOT, GAMEPAD }

@Serializable
data class DeviceDto(
    val id: String,
    val name: String,
    val hostname: String? = null,
    val osVersion: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val agentVersion: String? = null,
    val fingerprint: String? = null,
    val online: Boolean = false,
    val lastSeenAt: String? = null,
    val pairedAt: String? = null,
    val permissions: List<Permission> = emptyList(),
    val unattendedAccess: Boolean = false,
    val macAddresses: List<String> = emptyList(),
    val tailscaleIp: String? = null,
    /** The person at the PC paused remote access from the tray (0.5.0): commands answer DEVICE_PAUSED. */
    val paused: Boolean = false,
)

@Serializable
data class RenameDeviceRequest(val name: String)

@Serializable
data class UpdatePermissionsRequest(val permissions: List<Permission>, val unattendedAccess: Boolean)

@Serializable
data class PairingPreviewRequest(val code: String)

@Serializable
data class PairingPreviewDto(
    val pairingId: String,
    val hostname: String? = null,
    val osVersion: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val fingerprint: String,
    val expiresAt: String? = null,
)

@Serializable
data class PairingConfirmRequest(
    val code: String,
    val name: String,
    val permissions: List<Permission>,
    val unattendedAccess: Boolean,
)

/** `POST /connect/preview` (personal servers): the PC behind a connection code. */
@Serializable
data class ConnectPreviewDto(
    val hostname: String? = null,
    val osVersion: String? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val fingerprint: String,
    val expiresAt: String? = null,
    val paired: Boolean = false,
)

@Serializable
data class ConnectConfirmRequest(val code: String, val deviceName: String, val platform: String, val locale: String)
