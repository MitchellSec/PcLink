package dev.pclink.core.model

import kotlinx.serialization.Serializable

/** Stable error codes from PROTOCOL.md. [UNKNOWN] covers codes added by a newer server. */
enum class ErrorCode {
    VALIDATION_FAILED, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, RATE_LIMITED,
    INVALID_CREDENTIALS, EMAIL_NOT_VERIFIED, TOKEN_EXPIRED, TOKEN_REUSED, PAIRING_CODE_INVALID,
    PAIRING_CODE_EXPIRED, PAIRING_LOCKED, DEVICE_OFFLINE, DEVICE_PAUSED, SESSION_ENDED, VIDEO_UNAVAILABLE, AUDIO_UNAVAILABLE, PERMISSION_DENIED, REPLAY_DETECTED, INTERNAL,
    UNKNOWN;

    companion object {
        fun from(value: String?): ErrorCode = entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

/** RFC 9457 Problem Details body. */
@Serializable
data class ProblemDetails(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val code: String? = null,
    val detail: String? = null,
    val errors: Map<String, String>? = null,
)

/** Error model surfaced to the UI layer. */
sealed interface AppError {
    data class Api(
        val code: ErrorCode,
        val status: Int,
        val detail: String? = null,
        val fieldErrors: Map<String, String> = emptyMap(),
    ) : AppError

    data object Network : AppError
    data object Timeout : AppError
    data class Unexpected(val message: String? = null) : AppError
}

/** Minimal result type so features do not depend on networking types. */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(value))
    is AppResult.Failure -> this
}

inline fun <T> AppResult<T>.onSuccess(block: (T) -> Unit): AppResult<T> {
    if (this is AppResult.Success) block(value)
    return this
}

inline fun <T> AppResult<T>.onFailure(block: (AppError) -> Unit): AppResult<T> {
    if (this is AppResult.Failure) block(error)
    return this
}

fun <T> AppResult<T>.getOrNull(): T? = (this as? AppResult.Success)?.value
