package dev.pclink.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ErrorCode
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why showing the phone on the PC stopped or could not start (0.11.0). */
enum class PhoneShareError { PC_OFFLINE, PC_PAUSED, PC_ENDED, NETWORK, FAILED, LOCKED }

/** What the PC page shows about "Mostrar o celular no PC". */
data class PhoneShareState(val deviceId: String? = null, val starting: Boolean = false, val error: PhoneShareError? = null)

/** Shared between the foreground service and the screen that starts it. */
object PhoneShare {
    private val _state = MutableStateFlow(PhoneShareState())
    val state: StateFlow<PhoneShareState> = _state.asStateFlow()
    internal fun set(s: PhoneShareState) { _state.value = s }
    fun clearError() { if (_state.value.deviceId == null) _state.value = PhoneShareState() }
}

/**
 * The capture size: the short side at most [maxShort] (720p), keeping the shape. Multiples of 16, so Android's rows
 * have no padding and each frame is compressed straight from the capture, with no copy (1.0.0: up to 60 fps).
 */
fun captureSize(width: Int, height: Int, maxShort: Int = 720): Pair<Int, Int> {
    val short = minOf(width, height)
    val scale = if (short > maxShort) maxShort.toDouble() / short else 1.0
    fun of16(v: Double) = maxOf(16, (v.toInt() / 16) * 16)
    return of16(width * scale) to of16(height * scale)
}

/** Maps a failed request to what the phone tells the person. */
fun shareError(e: AppError): PhoneShareError = when (e) {
    is AppError.Api -> when (e.code) {
        ErrorCode.DEVICE_OFFLINE -> PhoneShareError.PC_OFFLINE
        ErrorCode.DEVICE_PAUSED -> PhoneShareError.PC_PAUSED
        ErrorCode.SESSION_ENDED, ErrorCode.NOT_FOUND -> PhoneShareError.PC_ENDED
        else -> PhoneShareError.FAILED
    }
    AppError.Network, AppError.Timeout -> PhoneShareError.NETWORK
    is AppError.Unexpected -> PhoneShareError.FAILED
}

/** Network errors are retried a few times; anything else ends the sharing. */
fun retryable(e: AppError): Boolean = e is AppError.Network || e is AppError.Timeout ||
    (e is AppError.Api && (e.code == ErrorCode.RATE_LIMITED || e.status >= 500))

/**
 * Shows this phone's screen on one of its PCs (PROTOCOL.md: Phone screen on the PC, 0.11.0). Only after Android's own
 * screen-capture consent, inside a foreground service whose notification stays visible with a Stop action. View
 * only: the PC never controls the phone. Frames go to the server in memory and are never saved.
 */
@AndroidEntryPoint
class PhoneScreenService : Service() {
    @Inject lateinit var repo: PcLinkRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val thread = HandlerThread("phone-screen").apply { start() }
    private val stopped = AtomicBoolean(false)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var job: Job? = null
    private var deviceId: String? = null
    private var sessionId: String? = null
    private var padded: Bitmap? = null
    /** Reused for every frame: no new buffer 60 times a second. */
    private val jpegOut = ByteArrayOutputStream(256 * 1024)
    private var pcName: String = ""
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** A captured picture ready to send, with its own size (it changes on rotation). */
    private class Encoded(val jpeg: ByteArray, val width: Int, val height: Int)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish(null, tellServer = true)
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        val device = intent?.getStringExtra(EXTRA_DEVICE)
        pcName = intent?.getStringExtra(EXTRA_PC_NAME).orEmpty()
        if (data == null || device == null || job != null) {
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        // Android 14+: the service must be in the foreground before it takes the projection.
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(pcName),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        deviceId = device
        getSystemService(NotificationManager::class.java).cancel(RESUME_NOTIFICATION_ID)
        // 0.11.2 / 1.0.0: the screen does not turn off by itself while it shows on the PC (Android ends the capture when
        // the phone locks). The notice says so; Stop, or the power button, ends it.
        @Suppress("DEPRECATION")
        wakeLock = getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or android.os.PowerManager.ON_AFTER_RELEASE, "PCLink:phoneScreen")
            .apply { setReferenceCounted(false); acquire(MAX_SHARE_MILLIS) }
        PhoneShare.set(PhoneShareState(deviceId = device, starting = true))
        val mp = try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        } catch (e: SecurityException) {
            null
        }
        if (mp == null) {
            finish(PhoneShareError.FAILED, tellServer = false)
            return START_NOT_STICKY
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            // The person stopped it from Android (status bar chip, quick settings), or the phone locked: Android ends
            // the capture then, and a notice offers to continue with one touch.
            override fun onStop() {
                val locked = getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked ||
                    !getSystemService(android.os.PowerManager::class.java).isInteractive
                finish(if (locked) PhoneShareError.LOCKED else null, tellServer = true)
            }
        }, Handler(thread.looper))
        job = scope.launch { run(device) }
        return START_NOT_STICKY
    }

    private suspend fun run(device: String) {
        val started = repo.startPhoneScreen(device, phoneName())
        if (started is AppResult.Failure) return finish(shareError(started.error), tellServer = false)
        val sid = (started as AppResult.Success).value
        sessionId = sid
        val (w0, h0) = screenSize()
        val (cw, ch) = captureSize(w0, h0)
        val r0 = ImageReader.newInstance(cw, ch, PixelFormat.RGBA_8888, 2)
        reader = r0
        display = try {
            projection?.createVirtualDisplay("PC Link", cw, ch, densityDpi(), DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r0.surface, null, Handler(thread.looper))
        } catch (e: SecurityException) {
            null
        } ?: return finish(PhoneShareError.FAILED, tellServer = true)
        PhoneShare.set(PhoneShareState(deviceId = device))

        val pictures = kotlinx.coroutines.channels.Channel<Encoded>(kotlinx.coroutines.channels.Channel.CONFLATED)
        // Capture: only when the screen changed, at most ~60 a second.
        val capture = scope.launch {
            var size = cw to ch
            var lastEncode = 0L
            while (isActive && !stopped.get()) {
                val (sw, sh) = screenSize()
                if ((sw > sh) != (size.first > size.second)) {
                    val next = captureSize(sw, sh)
                    val nr = ImageReader.newInstance(next.first, next.second, PixelFormat.RGBA_8888, 2)
                    display?.surface = nr.surface
                    display?.resize(next.first, next.second, densityDpi())
                    reader?.close()
                    reader = nr
                    size = next
                }
                val wait = MIN_FRAME_MILLIS - (SystemClock.elapsedRealtime() - lastEncode)
                if (wait > 0) delay(wait)
                val image = try { reader?.acquireLatestImage() } catch (e: IllegalStateException) { null }
                if (image == null) {
                    delay(8)
                    continue
                }
                lastEncode = SystemClock.elapsedRealtime()
                val encoded = try { Encoded(encode(image), image.width, image.height) } finally { image.close() }
                pictures.trySend(encoded)
            }
        }
        // Upload: the newest picture as soon as the PC took the previous one; the same one again every 3 s when the
        // screen is still, so the PC knows the phone is there.
        var last: Encoded? = null
        var failures = 0
        try {
            while (scope.isActive && !stopped.get()) {
                val next = kotlinx.coroutines.withTimeoutOrNull(RESEND_MILLIS) { pictures.receive() } ?: last ?: continue
                last = next
                when (val r = repo.putPhoneFrame(device, sid, next.width, next.height, next.jpeg)) {
                    is AppResult.Success -> failures = 0
                    is AppResult.Failure -> {
                        if (!retryable(r.error) || ++failures >= MAX_FAILURES) {
                            return finish(shareError(r.error), tellServer = shareError(r.error) != PhoneShareError.PC_ENDED)
                        }
                        delay(1000)
                    }
                }
            }
        } finally {
            capture.cancel()
        }
    }

    private fun encode(image: android.media.Image): ByteArray {
        val plane = image.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        val bmp = padded?.takeIf { it.width == rowPixels && it.height == image.height }
            ?: Bitmap.createBitmap(rowPixels, image.height, Bitmap.Config.ARGB_8888).also { padded?.recycle(); padded = it }
        plane.buffer.rewind()
        bmp.copyPixelsFromBuffer(plane.buffer)
        val out = jpegOut.also { it.reset() }
        if (rowPixels == image.width) {
            bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        } else {
            val cropped = Bitmap.createBitmap(bmp, 0, 0, image.width, image.height)
            cropped.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            cropped.recycle()
        }
        return out.toByteArray()
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private fun densityDpi(): Int = resources.displayMetrics.densityDpi

    private fun phoneName(): String {
        val name = android.provider.Settings.Global.getString(contentResolver, "device_name")
        return (name?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}").trim().take(64)
    }

    /** Stops capturing; [tellServer] ends the session on the server too (the PC page closes the picture). */
    private fun finish(error: PhoneShareError?, tellServer: Boolean) {
        if (!stopped.compareAndSet(false, true)) return
        val dev = deviceId
        val sid = sessionId
        if (tellServer && dev != null && sid != null) {
            CoroutineScope(Dispatchers.IO).launch { withTimeoutOrNull(5_000) { repo.stopPhoneScreen(dev, sid) } }
        }
        job?.cancel()
        try { display?.release() } catch (_: RuntimeException) { }
        try { reader?.close() } catch (_: RuntimeException) { }
        try { projection?.stop() } catch (_: RuntimeException) { }
        try { wakeLock?.takeIf { it.isHeld }?.release() } catch (_: RuntimeException) { }
        wakeLock = null
        if (error == PhoneShareError.LOCKED && dev != null) resumeNotice(dev)
        display = null
        reader = null
        projection = null
        PhoneShare.set(PhoneShareState(error = error))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finish(null, tellServer = true)
        scope.cancel()
        thread.quitSafely()
        padded?.recycle()
        super.onDestroy()
    }

    /** After the phone locked: one touch opens the app, which asks Android again and continues on the same PC. */
    private fun resumeNotice(device: String) {
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_RESUME_DEVICE, device).putExtra(EXTRA_RESUME_PC, pcName)
        val tap = PendingIntent.getActivity(this, 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pclink)
            .setContentTitle(getString(R.string.phone_share_locked_title))
            .setContentText(getString(R.string.phone_share_locked_body))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        try { getSystemService(NotificationManager::class.java).notify(RESUME_NOTIFICATION_ID, n) } catch (_: SecurityException) { }
    }

    private fun notification(pcName: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.phone_share_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, PhoneScreenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 2, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pclink)
            .setContentTitle(getString(R.string.phone_share_notice_title))
            .setContentText(getString(R.string.phone_share_notice_body, pcName))
            .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.phone_share_notice_body, pcName) + " " +
                getString(R.string.phone_share_notice_awake)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.phone_share_stop), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL = "phone_screen"
        private const val NOTIFICATION_ID = 4711
        private const val ACTION_STOP = "dev.pclink.android.PHONE_SCREEN_STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_PC_NAME = "pcName"
        private const val QUALITY = 55
        private const val MIN_FRAME_MILLIS = 16L // at most ~60 frames a second
        private const val MAX_SHARE_MILLIS = 4L * 60 * 60 * 1000 // the screen-on hold lets go after 4 h at most
        private const val RESEND_MILLIS = 3_000L
        private const val MAX_FAILURES = 8
        const val RESUME_NOTIFICATION_ID = 4712
        const val EXTRA_RESUME_DEVICE = "dev.pclink.android.RESUME_PHONE_SCREEN_DEVICE"
        const val EXTRA_RESUME_PC = "dev.pclink.android.RESUME_PHONE_SCREEN_PC"

        fun start(context: Context, resultCode: Int, data: Intent, deviceId: String, pcName: String) {
            PhoneShare.set(PhoneShareState(deviceId = deviceId, starting = true))
            ContextCompat.startForegroundService(context, Intent(context, PhoneScreenService::class.java)
                .putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_DEVICE, deviceId).putExtra(EXTRA_PC_NAME, pcName))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PhoneScreenService::class.java).setAction(ACTION_STOP))
        }
    }
}
