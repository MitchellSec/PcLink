package dev.pclink.app

import java.util.Locale

/**
 * The connection code shown in the PC Link window (PROTOCOL.md "Connect by code"): 15 symbols of the pairing
 * alphabet. Symbols 1-7 are the PC's IPv4 address (unsigned 32-bit, base 31, most significant first); symbols 8-15
 * are the pairing or link code. Mirrors windows/PCLink.Core/Protocol/ConnectionCode.cs (same test vectors).
 */
data class ConnectionCode(val host: String, val code: String) {
    val serverUrl: String get() = "http://$host:$SERVER_PORT"

    companion object {
        const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val SERVER_PORT = 18080
        private const val ADDRESS_LENGTH = 7
        private const val CODE_LENGTH = 8
        const val LENGTH = ADDRESS_LENGTH + CODE_LENGTH

        /** Letters and digits only, upper-case: what the user typed without dashes or spaces. */
        fun clean(text: String): String = text.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT)

        fun parse(text: String?): ConnectionCode? {
            val raw = clean(text ?: return null)
            if (raw.length != LENGTH || raw.any { ALPHABET.indexOf(it) < 0 }) return null
            var n = 0L
            for (c in raw.take(ADDRESS_LENGTH)) n = n * ALPHABET.length + ALPHABET.indexOf(c)
            if (n > 0xFFFF_FFFFL) return null
            val host = listOf(24, 16, 8, 0).joinToString(".") { ((n shr it) and 0xFF).toString() }
            return ConnectionCode(host, raw.drop(ADDRESS_LENGTH))
        }

        /** Formats what the user typed as XXXXX-XXXXX-XXXXX while they type. */
        fun format(text: String): String = clean(text).take(LENGTH).chunked(5).joinToString("-")
    }
}
