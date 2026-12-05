package dev.pclink.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.Permission
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.TelemetrySample
import dev.pclink.core.model.TelemetrySummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

// ---------------------------------------------------------------------------------------------------------------------
// History (0.5.0): the server keeps one sample every 5 minutes for 7 days.
// ---------------------------------------------------------------------------------------------------------------------

/** The four charts of the history card. Nulls are gaps (the PC did not report the value); never invented. */
data class HistorySeries(
    val cpu: List<Float?>,
    val memory: List<Float?>,
    val cpuTemp: List<Float?>,
    val diskFree: List<Float?>,
) {
    val isEmpty: Boolean get() = cpu.isEmpty()
}

/** Pure, so it is unit-tested. */
internal fun historySeries(points: List<TelemetrySummary>): HistorySeries = HistorySeries(
    cpu = points.map { it.cpuUsagePercent?.toFloat() },
    memory = points.map { it.memoryUsagePercent?.toFloat() },
    cpuTemp = points.map { it.cpuTemperatureC?.toFloat() },
    diskFree = points.map { it.minDiskFreePercent?.toFloat() },
)

/** Average and peak of the values the PC did report (null when it reported none). Pure, so it is unit-tested. */
internal data class SeriesStats(val average: Float, val peak: Float)

internal fun seriesStats(values: List<Float?>): SeriesStats? {
    val known = values.filterNotNull()
    return if (known.isEmpty()) null else SeriesStats(known.average().toFloat(), known.max())
}

enum class HistoryRange(val hours: Int) { DAY(24), WEEK(168) }

data class HistoryUiState(
    val range: HistoryRange = HistoryRange.DAY,
    val series: HistorySeries? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val denied: Boolean = false,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repo: PcLinkRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val deviceId: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init { load() }

    fun select(range: HistoryRange) {
        if (range == _state.value.range && _state.value.series != null) return
        _state.update { it.copy(range = range) }
        load()
    }

    fun load() {
        val range = _state.value.range
        _state.update { it.copy(loading = true, failed = false) }
        viewModelScope.launch {
            when (val r = repo.telemetryHistory(deviceId, range.hours)) {
                is AppResult.Success -> _state.update { it.copy(loading = false, series = historySeries(r.value), denied = false) }
                is AppResult.Failure -> _state.update {
                    val denied = (r.error as? AppError.Api)?.code == dev.pclink.core.model.ErrorCode.PERMISSION_DENIED
                    it.copy(loading = false, failed = !denied, denied = denied)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Alerts (0.5.0): checked on the phone every 15 minutes and shown as local notifications (no push service needed).
// ---------------------------------------------------------------------------------------------------------------------

@Serializable
data class AlertSettings(
    val enabled: Boolean = false,
    val offline: Boolean = true,
    val cpuTempThreshold: Int = 85,
    val diskFreeThreshold: Int = 10,
) {
    companion object {
        val CPU_TEMP_CHOICES = listOf(75, 80, 85, 90, 95)
        val DISK_FREE_CHOICES = listOf(5, 10, 15, 20)
    }
}

/** What the last check saw, so a condition is reported when it starts, not every 15 minutes while it lasts. */
@Serializable
data class AlertMemory(
    val online: Map<String, Boolean> = emptyMap(),
    val hot: Set<String> = emptySet(),
    val diskLow: Set<String> = emptySet(),
)

sealed interface PcAlert {
    val deviceId: String
    val deviceName: String

    data class Offline(override val deviceId: String, override val deviceName: String) : PcAlert
    data class CpuHot(override val deviceId: String, override val deviceName: String, val celsius: Int) : PcAlert
    data class DiskLow(override val deviceId: String, override val deviceName: String, val disk: String, val freePercent: Int) : PcAlert
}

/** Lowest free space over the disks that report both sizes: (disk name, percent), or null. */
internal fun lowestDisk(sample: TelemetrySample): Pair<String, Double>? = sample.disks
    .mapNotNull { d ->
        val total = d.totalBytes ?: return@mapNotNull null
        val free = d.freeBytes ?: return@mapNotNull null
        if (total <= 0) null else (d.name ?: d.label ?: "?") to (free * 100.0 / total).coerceIn(0.0, 100.0)
    }
    .minByOrNull { it.second }

/**
 * One alert check. [devices] is null when the server could not be reached: since the personal server runs on the PC,
 * that means the PC is off, asleep or on a network the phone cannot reach. Pure, so it is unit-tested.
 */
internal fun evaluateAlerts(
    settings: AlertSettings,
    memory: AlertMemory,
    devices: List<DeviceDto>?,
    known: List<DeviceDto>,
    samples: Map<String, TelemetrySample>,
): Pair<List<PcAlert>, AlertMemory> {
    if (!settings.enabled) return emptyList<PcAlert>() to memory
    val alerts = mutableListOf<PcAlert>()
    val list = devices ?: known.map { it.copy(online = false) }
    val online = list.associate { it.id to it.online }
    if (settings.offline) {
        list.filter { memory.online[it.id] == true && !it.online }.forEach { alerts += PcAlert.Offline(it.id, it.name) }
    }
    val hot = mutableSetOf<String>()
    val diskLow = mutableSetOf<String>()
    for (d in list) {
        val s = samples[d.id] ?: continue
        if (!d.online) continue
        s.cpu?.temperatureC?.let { t ->
            if (t >= settings.cpuTempThreshold) {
                hot += d.id
                if (d.id !in memory.hot) alerts += PcAlert.CpuHot(d.id, d.name, t.toInt())
            }
        }
        lowestDisk(s)?.let { (name, pct) ->
            if (pct <= settings.diskFreeThreshold) {
                diskLow += d.id
                if (d.id !in memory.diskLow) alerts += PcAlert.DiskLow(d.id, d.name, name, pct.toInt())
            }
        }
    }
    // A PC that is offline keeps its hot/disk state, so coming back with the same problem does not alert twice.
    val offlineIds = list.filterNot { it.online }.map { it.id }.toSet()
    return alerts to AlertMemory(
        online = online,
        hot = hot + memory.hot.intersect(offlineIds),
        diskLow = diskLow + memory.diskLow.intersect(offlineIds),
    )
}

@Singleton
class AlertStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("pclink_alerts", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AlertSettings> = _settings.asStateFlow()

    private fun readSettings(): AlertSettings = prefs.getString(KEY_SETTINGS, null)
        ?.let { runCatching { PcLinkJson.decodeFromString(AlertSettings.serializer(), it) }.getOrNull() } ?: AlertSettings()

    fun save(s: AlertSettings) {
        prefs.edit().putString(KEY_SETTINGS, PcLinkJson.encodeToString(AlertSettings.serializer(), s)).apply()
        _settings.value = s
    }

    fun memory(): AlertMemory = prefs.getString(KEY_MEMORY, null)
        ?.let { runCatching { PcLinkJson.decodeFromString(AlertMemory.serializer(), it) }.getOrNull() } ?: AlertMemory()

    fun saveMemory(m: AlertMemory) = prefs.edit().putString(KEY_MEMORY, PcLinkJson.encodeToString(AlertMemory.serializer(), m)).apply()

    private companion object {
        const val KEY_SETTINGS = "settings"
        const val KEY_MEMORY = "memory"
    }
}

object AlertScheduler {
    private const val WORK = "pclink-alerts"

    fun apply(context: Context, settings: AlertSettings) {
        val wm = WorkManager.getInstance(context)
        if (!settings.enabled) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

object AlertNotifications {
    const val CHANNEL = "pc_alerts"

    fun canPost(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, alert: PcAlert) {
        if (!canPost(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.alerts_channel),
                NotificationManager.IMPORTANCE_DEFAULT).apply { description = context.getString(R.string.alerts_channel_description) })
        }
        val (title, text) = when (alert) {
            is PcAlert.Offline -> context.getString(R.string.alerts_offline_title, alert.deviceName) to
                context.getString(R.string.alerts_offline_text)
            is PcAlert.CpuHot -> context.getString(R.string.alerts_hot_title, alert.deviceName) to
                context.getString(R.string.alerts_hot_text, alert.celsius)
            is PcAlert.DiskLow -> context.getString(R.string.alerts_disk_title, alert.deviceName) to
                context.getString(R.string.alerts_disk_text, alert.disk, alert.freePercent)
        }
        val open = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pclink)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        val id = (alert.deviceId + alert::class.simpleName).hashCode()
        try { NotificationManagerCompat.from(context).notify(id, n) } catch (_: SecurityException) { }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AlertEntryPoint {
    fun repository(): PcLinkRepository
    fun alerts(): AlertStore
}

/** The 15-minute check. It only reads (devices and the newest stored telemetry); it never sends commands. */
class AlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ep = EntryPointAccessors.fromApplication(applicationContext, AlertEntryPoint::class.java)
        val repo = ep.repository()
        val store = ep.alerts()
        val settings = store.settings.value
        if (!settings.enabled || !repo.prepareBackground()) return Result.success()
        val devices = when (val r = repo.devices()) {
            is AppResult.Success -> r.value
            is AppResult.Failure -> if (r.error is AppError.Network || r.error is AppError.Timeout) null else return Result.success()
        }
        val samples = devices.orEmpty()
            .filter { it.online && Permission.MONITOR in it.permissions }
            .mapNotNull { d -> (repo.latestTelemetry(d.id) as? AppResult.Success)?.value?.let { d.id to it } }
            .toMap()
        val (alerts, memory) = evaluateAlerts(settings, store.memory(), devices, repo.cachedDevices(), samples)
        store.saveMemory(memory)
        alerts.forEach { AlertNotifications.show(applicationContext, it) }
        return Result.success()
    }
}

@HiltViewModel
class AlertsViewModel @Inject constructor(
    private val store: AlertStore,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val settings: StateFlow<AlertSettings> = store.settings

    fun update(f: (AlertSettings) -> AlertSettings) {
        val next = f(store.settings.value)
        store.save(next)
        AlertScheduler.apply(context, next)
    }
}
