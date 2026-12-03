package dev.pclink.core.security

import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

/** Persisted part of a login. The access token is never persisted — it lives in memory only. */
data class StoredSession(val refreshToken: String, val sessionId: String?, val userId: String?)

interface RefreshTokenStore {
    suspend fun read(): StoredSession?
    suspend fun write(session: StoredSession)
    suspend fun clear()
}

/** Stores the refresh token encrypted with [TokenCipher] (Keystore AES-GCM) in a DataStore. */
class EncryptedRefreshTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : RefreshTokenStore {

    override suspend fun read(): StoredSession? {
        val prefs = dataStore.data.first()
        val blob = prefs[KEY_TOKEN] ?: return null
        val token = runCatching {
            String(cipher.decrypt(Base64.decode(blob, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull() ?: run {
            // Key invalidated (e.g. restored to another device): treat as logged out.
            clear()
            return null
        }
        return StoredSession(token, prefs[KEY_SESSION], prefs[KEY_USER])
    }

    override suspend fun write(session: StoredSession) {
        val blob = Base64.encodeToString(cipher.encrypt(session.refreshToken.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        dataStore.edit {
            it[KEY_TOKEN] = blob
            if (session.sessionId != null) it[KEY_SESSION] = session.sessionId else it.remove(KEY_SESSION)
            if (session.userId != null) it[KEY_USER] = session.userId else it.remove(KEY_USER)
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(KEY_TOKEN); it.remove(KEY_SESSION); it.remove(KEY_USER) }
    }

    private companion object {
        val KEY_TOKEN = stringPreferencesKey("refresh_token_enc")
        val KEY_SESSION = stringPreferencesKey("session_id")
        val KEY_USER = stringPreferencesKey("user_id")
    }
}
