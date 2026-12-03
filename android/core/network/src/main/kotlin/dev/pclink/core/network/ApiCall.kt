package dev.pclink.core.network

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.ProblemDetails
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.Response
import java.io.IOException
import java.io.InterruptedIOException

/** Maps HTTP failures and Problem Details bodies to [AppError] (PROTOCOL.md error codes). */
object ErrorMapper {
    fun fromHttp(status: Int, body: String?): AppError.Api {
        val problem = body?.takeIf { it.isNotBlank() }?.let {
            runCatching { PcLinkJson.decodeFromString(ProblemDetails.serializer(), it) }.getOrNull()
        }
        val code = problem?.code?.let(ErrorCode::from)?.takeIf { it != ErrorCode.UNKNOWN } ?: fallback(status)
        return AppError.Api(code, status, problem?.detail ?: problem?.title, problem?.errors.orEmpty())
    }

    private fun fallback(status: Int): ErrorCode = when (status) {
        400, 422 -> ErrorCode.VALIDATION_FAILED
        401 -> ErrorCode.UNAUTHORIZED
        403 -> ErrorCode.FORBIDDEN
        404 -> ErrorCode.NOT_FOUND
        409 -> ErrorCode.CONFLICT
        429 -> ErrorCode.RATE_LIMITED
        in 500..599 -> ErrorCode.INTERNAL
        else -> ErrorCode.UNKNOWN
    }

    fun fromThrowable(t: Throwable): AppError = when (t) {
        is InterruptedIOException -> AppError.Timeout
        is IOException -> AppError.Network
        is SerializationException, is IllegalArgumentException -> AppError.Unexpected(t.javaClass.simpleName)
        else -> AppError.Unexpected(t.javaClass.simpleName)
    }
}

suspend fun <T> apiCall(block: suspend () -> Response<T>): AppResult<T> = try {
    val response = block()
    if (response.isSuccessful) {
        @Suppress("UNCHECKED_CAST")
        val body = response.body() ?: Unit as T
        AppResult.Success(body)
    } else {
        AppResult.Failure(ErrorMapper.fromHttp(response.code(), response.errorBody()?.string()))
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    AppResult.Failure(ErrorMapper.fromThrowable(e))
}
