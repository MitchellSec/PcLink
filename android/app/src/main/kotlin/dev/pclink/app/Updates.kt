package dev.pclink.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Published by the website next to the APK (`/dl/android-update.json`, written by scripts/deploy-website.ps1). */
@Serializable
data class UpdateManifest(val versionCode: Int, val versionName: String, val apkUrl: String, val sha256: String)

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val manifest: UpdateManifest) : UpdateState
    data class Downloading(val manifest: UpdateManifest, val progress: Float) : UpdateState
    data class NeedsPermission(val manifest: UpdateManifest) : UpdateState
    data class Failed(val manifest: UpdateManifest) : UpdateState
}

/**
 * In-app updates without the browser: checks the website's manifest, downloads the APK over HTTPS from the same host,
 * verifies its SHA-256 and hands it to Android's installer (which also checks it is signed with the same key).
 */
@Singleton
class AppUpdater @Inject constructor(@ApplicationContext private val context: Context) {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    suspend fun check() = withContext(Dispatchers.IO) {
        if (_state.value !is UpdateState.None) return@withContext
        val manifest = runCatching {
            http.newCall(Request.Builder().url(BuildConfig.UPDATE_MANIFEST_URL).build()).execute().use { res ->
                if (!res.isSuccessful) null else json.decodeFromString(UpdateManifest.serializer(), res.body.string())
            }
        }.getOrNull() ?: return@withContext
        if (isNewer(manifest, BuildConfig.VERSION_CODE, BuildConfig.UPDATE_MANIFEST_URL)) _state.value = UpdateState.Available(manifest)
    }

    suspend fun update() {
        val manifest = when (val s = _state.value) {
            is UpdateState.Available -> s.manifest
            is UpdateState.NeedsPermission -> s.manifest
            is UpdateState.Failed -> s.manifest
            else -> return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            // First time: Android asks the user to allow PC Link to install updates.
            _state.value = UpdateState.NeedsPermission(manifest)
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val file = runCatching { download(manifest) }.getOrNull()
        if (file == null) { _state.value = UpdateState.Failed(manifest); return }
        _state.value = UpdateState.Available(manifest)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private suspend fun download(m: UpdateManifest): File? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "pclink-${m.versionCode}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(m.apkUrl).build()).execute().use { res ->
            if (!res.isSuccessful) return@withContext null
            val body = res.body
            val total = body.contentLength().takeIf { it > 0 }
            var read = 0L
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        read += n
                        _state.value = UpdateState.Downloading(m, total?.let { read.toFloat() / it } ?: 0f)
                    }
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (!hex.equals(m.sha256, ignoreCase = true)) { file.delete(); null } else file
    }

    companion object {
        /** Only a higher version, an HTTPS APK on the manifest's own host, and a well-formed checksum count. */
        fun isNewer(m: UpdateManifest, currentVersionCode: Int, manifestUrl: String): Boolean {
            val apk = m.apkUrl.toHttpUrlOrNull() ?: return false
            val origin = manifestUrl.toHttpUrlOrNull() ?: return false
            return m.versionCode > currentVersionCode && apk.isHttps && apk.host == origin.host &&
                m.sha256.matches(Regex("^[0-9a-fA-F]{64}$"))
        }
    }
}

@HiltViewModel
class UpdateViewModel @Inject constructor(private val updater: AppUpdater) : ViewModel() {
    val state: StateFlow<UpdateState> = updater.state

    init { viewModelScope.launch { updater.check() } }

    fun update() { viewModelScope.launch { updater.update() } }
}
