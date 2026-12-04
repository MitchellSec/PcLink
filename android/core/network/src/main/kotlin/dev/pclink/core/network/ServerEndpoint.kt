package dev.pclink.core.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Server chosen by the user at runtime (self-hosted backend, e.g. `http://192.168.1.20:18080`).
 * Retrofit is built once with [NetworkConfig.baseUrl]; [ServerUrlInterceptor] redirects every request
 * to the current endpoint, and [NetworkConfig.webSocketUrl] uses it for the WebSocket.
 */
object ServerEndpoint {
    @Volatile private var current: HttpUrl? = null

    val baseUrl: String? get() = current?.toString()?.trimEnd('/')

    /** Returns false when [url] is not a valid http(s) URL. */
    fun set(url: String?): Boolean {
        if (url.isNullOrBlank()) { current = null; return true }
        val parsed = normalize(url)?.toHttpUrlOrNull() ?: return false
        current = parsed
        return true
    }

    /** Adds `http://` when no scheme is given and drops a trailing slash. */
    fun normalize(input: String): String? {
        val t = input.trim().trimEnd('/')
        if (t.isEmpty()) return null
        val withScheme = if (t.startsWith("http://") || t.startsWith("https://")) t else "http://$t"
        return withScheme.toHttpUrlOrNull()?.let { withScheme }
    }

    internal fun rewrite(url: HttpUrl): HttpUrl {
        val target = current ?: return url
        return url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
    }
}

class ServerUrlInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = ServerEndpoint.rewrite(request.url)
        return chain.proceed(if (url == request.url) request else request.newBuilder().url(url).build())
    }
}
