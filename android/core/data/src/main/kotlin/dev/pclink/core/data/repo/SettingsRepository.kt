package dev.pclink.core.data.repo

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.pclink.core.model.ConnectionMethod
import dev.pclink.core.model.QualityMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AppLanguage(val tag: String?) { SYSTEM(null), PT_BR("pt-BR"), EN("en") }
enum class ControlMode { DIRECT_TOUCH, TOUCHPAD, GAMER }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val defaultQuality: QualityMode = QualityMode.BALANCED,
    val connectionMethod: ConnectionMethod = ConnectionMethod.WEBRTC,
    val controlMode: ControlMode = ControlMode.DIRECT_TOUCH,
    val pointerSensitivity: Float = 1.0f,
    val selectedDeviceId: String? = null,
    val notificationPermissionAsked: Boolean = false,
    val filesDestinationUri: String? = null,
)

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setTheme(mode: ThemeMode)
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setDefaultQuality(mode: QualityMode)
    suspend fun setConnectionMethod(method: ConnectionMethod)
    suspend fun setControlMode(mode: ControlMode)
    suspend fun setPointerSensitivity(value: Float)
    suspend fun setSelectedDevice(id: String?)
    suspend fun setNotificationPermissionAsked()
    suspend fun setFilesDestination(uri: String?)
}

class DataStoreSettingsRepository @Inject constructor(
    private val store: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            theme = enumOr(p[THEME], ThemeMode.SYSTEM),
            language = currentLanguage(p[LANGUAGE]),
            defaultQuality = enumOr(p[QUALITY], QualityMode.BALANCED),
            connectionMethod = enumOr(p[METHOD], ConnectionMethod.WEBRTC),
            controlMode = enumOr(p[CONTROL_MODE], ControlMode.DIRECT_TOUCH),
            pointerSensitivity = p[SENSITIVITY] ?: 1.0f,
            selectedDeviceId = p[SELECTED_DEVICE],
            notificationPermissionAsked = p[NOTIF_ASKED] ?: false,
            filesDestinationUri = p[FILES_DEST],
        )
    }

    override suspend fun setTheme(mode: ThemeMode) { store.edit { it[THEME] = mode.name } }

    override suspend fun setLanguage(language: AppLanguage) {
        store.edit { it[LANGUAGE] = language.name }
        // Per-app language: persisted by the system on API 33+, by AppCompat (autoStoreLocales) below.
        val locales = language.tag?.let { LocaleListCompat.forLanguageTags(it) } ?: LocaleListCompat.getEmptyLocaleList()
        AppCompatDelegate.setApplicationLocales(locales)
    }

    override suspend fun setDefaultQuality(mode: QualityMode) { store.edit { it[QUALITY] = mode.name } }
    override suspend fun setConnectionMethod(method: ConnectionMethod) { store.edit { it[METHOD] = method.name } }
    override suspend fun setControlMode(mode: ControlMode) { store.edit { it[CONTROL_MODE] = mode.name } }
    override suspend fun setPointerSensitivity(value: Float) { store.edit { it[SENSITIVITY] = value.coerceIn(0.25f, 3f) } }
    override suspend fun setSelectedDevice(id: String?) {
        store.edit { if (id == null) it.remove(SELECTED_DEVICE) else it[SELECTED_DEVICE] = id }
    }
    override suspend fun setNotificationPermissionAsked() { store.edit { it[NOTIF_ASKED] = true } }
    override suspend fun setFilesDestination(uri: String?) {
        store.edit { if (uri == null) it.remove(FILES_DEST) else it[FILES_DEST] = uri }
    }

    private fun currentLanguage(stored: String?): AppLanguage {
        val tags = runCatching { AppCompatDelegate.getApplicationLocales().toLanguageTags() }.getOrDefault("")
        return when {
            tags.startsWith("pt") -> AppLanguage.PT_BR
            tags.startsWith("en") -> AppLanguage.EN
            tags.isEmpty() && stored == null -> AppLanguage.SYSTEM
            else -> enumOr(stored, AppLanguage.SYSTEM)
        }
    }

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val LANGUAGE = stringPreferencesKey("language")
        val QUALITY = stringPreferencesKey("default_quality")
        val METHOD = stringPreferencesKey("connection_method")
        val CONTROL_MODE = stringPreferencesKey("control_mode")
        val SENSITIVITY = floatPreferencesKey("pointer_sensitivity")
        val SELECTED_DEVICE = stringPreferencesKey("selected_device")
        val NOTIF_ASKED = booleanPreferencesKey("notification_permission_asked")
        val FILES_DEST = stringPreferencesKey("files_destination")

        inline fun <reified E : Enum<E>> enumOr(value: String?, default: E): E =
            value?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default
    }
}
