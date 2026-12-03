package dev.pclink.core.model

import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(val email: String, val password: String, val displayName: String, val locale: String)

@Serializable
data class RegisterResponse(val userId: String)

@Serializable
data class VerifyEmailRequest(val token: String)

@Serializable
data class EmailRequest(val email: String)

@Serializable
data class LoginRequest(val email: String, val password: String, val deviceName: String, val platform: String = "ANDROID")

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class ResetPasswordRequest(val token: String, val newPassword: String)

@Serializable
data class TokenPair(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
    val sessionId: String,
    val user: UserDto,
)

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val displayName: String,
    val emailVerified: Boolean,
    val locale: String? = null,
    val createdAt: String? = null,
)

@Serializable
data class UpdateMeRequest(val displayName: String? = null, val locale: String? = null)

@Serializable
data class ChangePasswordRequest(val currentPassword: String, val newPassword: String)

@Serializable
data class UserSessionDto(
    val id: String,
    val deviceName: String? = null,
    val platform: String? = null,
    val createdAt: String? = null,
    val lastUsedAt: String? = null,
    val current: Boolean = false,
)

@Serializable
data class WsTicketDto(val ticket: String, val expiresAt: String)
