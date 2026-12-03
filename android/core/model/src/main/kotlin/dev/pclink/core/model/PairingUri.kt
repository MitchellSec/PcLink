package dev.pclink.core.model

import java.net.URLDecoder

/** Parsed `pclink://pair?code=..&fp=..` QR payload shown by the Windows agent. */
data class PairingUri(val code: String, val fingerprint: String?) {
    companion object {
        private val CODE_ALPHABET = Regex("^[A-HJKMNP-Z2-9]{8}$")

        /** Normalizes a user-typed code: uppercase, strips spaces and dashes. Returns null if invalid. */
        fun normalizeCode(raw: String): String? {
            val c = raw.uppercase().filter { it.isLetterOrDigit() }
            return if (CODE_ALPHABET.matches(c)) c else null
        }

        fun parse(raw: String): PairingUri? {
            val text = raw.trim()
            if (!text.startsWith("pclink://pair", ignoreCase = true)) return null
            val query = text.substringAfter('?', "")
            if (query.isEmpty()) return null
            val params = query.split('&').mapNotNull {
                val k = it.substringBefore('=', "")
                val v = it.substringAfter('=', "")
                if (k.isEmpty()) null else k to URLDecoder.decode(v, Charsets.UTF_8.name())
            }.toMap()
            val code = params["code"]?.let(::normalizeCode) ?: return null
            return PairingUri(code, params["fp"]?.takeIf { it.isNotBlank() })
        }
    }
}
