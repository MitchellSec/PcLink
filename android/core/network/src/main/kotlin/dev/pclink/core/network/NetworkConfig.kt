package dev.pclink.core.network

/** Provided by the app module from BuildConfig. */
data class NetworkConfig(
    /** e.g. `http://10.0.2.2:8080` (no trailing slash, no `/api/v1`). */
    val baseUrl: String,
    /** Sent as `X-Client: android/<version>`. */
    val clientVersion: String,
    /** `owner/repo` used for the GitHub Releases update check. */
    val githubRepo: String,
    val debugLogging: Boolean,
) {
    val apiBaseUrl: String get() = baseUrl.trimEnd('/') + "/api/v1/"

    fun webSocketUrl(ticket: String): String {
        val root = (ServerEndpoint.baseUrl ?: baseUrl).trimEnd('/')
        val ws = when {
            root.startsWith("https://") -> "wss://" + root.removePrefix("https://")
            root.startsWith("http://") -> "ws://" + root.removePrefix("http://")
            else -> root
        }
        return "$ws/ws?ticket=" + java.net.URLEncoder.encode(ticket, "UTF-8")
    }
}
