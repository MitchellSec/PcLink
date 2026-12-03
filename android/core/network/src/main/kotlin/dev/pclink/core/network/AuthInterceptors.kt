package dev.pclink.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import android.util.Log

/** Adds `X-Client` to every request. */
class ClientHeaderInterceptor(private val clientVersion: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("X-Client", "android/$clientVersion").build())
}

/** Adds the in-memory bearer token; obtains one first if the user is logged in but none is cached yet. */
class AuthInterceptor(private val session: SessionManager) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (isPublic(request)) return chain.proceed(request)
        var token = session.currentAccessToken()
        if (token == null && session.isLoggedIn) {
            token = (runBlocking { session.refresh(null) } as? RefreshOutcome.Refreshed)?.accessToken
        }
        val authed = if (token != null) request.newBuilder().header("Authorization", "Bearer $token").build() else request
        return chain.proceed(authed)
    }
}

/** On 401 refreshes once (mutex inside [SessionManager]) and retries; gives up after one retry. */
class TokenAuthenticator(private val session: SessionManager) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (isPublic(response.request)) return null
        if (response.priorResponse != null) return null // already retried once
        val failed = response.request.header("Authorization")?.removePrefix("Bearer ")
        return when (val outcome = runBlocking { session.refresh(failed) }) {
            is RefreshOutcome.Refreshed -> response.request.newBuilder()
                .header("Authorization", "Bearer ${outcome.accessToken}").build()
            else -> null
        }
    }
}

private val PUBLIC_PATHS = listOf(
    "/auth/register", "/auth/verify-email", "/auth/resend-verification", "/auth/login",
    "/auth/refresh", "/auth/password/forgot", "/auth/password/reset",
)

internal fun isPublic(request: Request): Boolean {
    val path = request.url.encodedPath
    return PUBLIC_PATHS.any { path.endsWith(it) }
}

/** Debug-only log line: method, path (no query: the WS ticket lives there), status. No headers or bodies. */
class SafeLoggingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val res = chain.proceed(req)
        runCatching { Log.d("PcLinkHttp", "${req.method} ${req.url.encodedPath} -> ${res.code}") }
        return res
    }
}
