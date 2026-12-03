package dev.pclink.core.model

import kotlinx.serialization.Serializable

@Serializable
data class PushTokenRequest(val token: String, val platform: String = "ANDROID")

@Serializable
data class NotificationCategories(
    val CONNECTION: Boolean = true,
    val DEVICE_STATUS: Boolean = true,
    val HARDWARE_ALERT: Boolean = true,
    val TRANSFER: Boolean = true,
    val UPDATE: Boolean = true,
)

@Serializable
data class NotificationPreferencesDto(
    val enabled: Boolean = true,
    val categories: NotificationCategories = NotificationCategories(),
    val cpuTempThreshold: Int? = null,
    val storageFreePercentThreshold: Int? = null,
    val cpuUsageThreshold: Int? = null,
    val cooldownMinutes: Int? = null,
)

@Serializable
data class GitHubReleaseDto(
    val tag_name: String,
    val name: String? = null,
    val html_url: String? = null,
    val published_at: String? = null,
)
