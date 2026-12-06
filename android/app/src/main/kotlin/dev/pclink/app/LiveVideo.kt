package dev.pclink.app

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer

/** One H.264 access unit from the PC (PROTOCOL.md: Live screen view → Video, 0.9.0). */
class VideoUnit(val seq: Long, val key: Boolean, val width: Int, val height: Int, val data: ByteArray)

/** What one `GET /sessions/{id}/video` returned. */
class VideoBatch(val lastSeq: Long, val units: List<VideoUnit>)

/**
 * Splits a video answer into units: records of `[length u32][seq u32][flags u8][width u16][height u16][data]`,
 * big-endian, `length` counting everything after itself. A truncated record ends the list. Pure, so it is unit-tested.
 */
fun parseVideoRecords(body: ByteArray): List<VideoUnit> {
    val b = ByteBuffer.wrap(body)
    val out = ArrayList<VideoUnit>()
    while (b.remaining() >= 4) {
        val len = b.int
        if (len < 9 || len > b.remaining()) break
        val seq = b.int.toLong() and 0xFFFFFFFFL
        val flags = b.get().toInt()
        val w = b.short.toInt() and 0xFFFF
        val h = b.short.toInt() and 0xFFFF
        val data = ByteArray(len - 9)
        b.get(data)
        out += VideoUnit(seq, flags and 1 == 1, w, h, data)
    }
    return out
}

const val AVC = "video/avc"

/** Whether this phone has an H.264 decoder (every Android phone should; checked anyway). */
fun h264Supported(): Boolean = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { !it.isEncoder && it.supportedTypes.any { t -> t.equals(AVC, true) } }
}.getOrDefault(false)

/**
 * Plays H.264 units on a [Surface] with the phone's (hardware) decoder, showing each picture as soon as it is decoded:
 * no buffering for smoothness, the newest picture is what counts. Runs on its own thread; [onFrame] and [onError] are
 * called there. A size change or a decoder error needs a key unit to go on.
 */
class H264Player(
    private val surface: Surface,
    private val onFrame: () -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private val thread = HandlerThread("pclink-h264").apply { start() }
    private val handler = Handler(thread.looper)
    private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0
    private var waitingForKey = true
    private val freeInputs = ArrayDeque<Int>()
    private val pending = ArrayDeque<VideoUnit>()

    fun submit(unit: VideoUnit) {
        handler.post { onUnit(unit) }
    }

    fun release() {
        handler.post {
            stopCodec()
            thread.quitSafely()
        }
    }

    private fun onUnit(u: VideoUnit) {
        try {
            if (codec == null || u.width != width || u.height != height) {
                if (!u.key) return // a decoder can only start at a key unit
                stopCodec()
                startCodec(u.width, u.height)
            }
            if (waitingForKey && !u.key) return
            waitingForKey = false
            pending.addLast(u)
            if (pending.size > MAX_PENDING) { // the decoder stalled: start again at the next key unit
                pending.clear()
                waitingForKey = true
                return
            }
            feed()
        } catch (e: Exception) {
            stopCodec()
            onError(e)
        }
    }

    private fun feed() {
        val c = codec ?: return
        while (pending.isNotEmpty() && freeInputs.isNotEmpty()) {
            val index = freeInputs.removeFirst()
            val u = pending.removeFirst()
            val buf = c.getInputBuffer(index) ?: continue
            buf.clear()
            buf.put(u.data)
            c.queueInputBuffer(index, 0, u.data.size, u.seq * 16_667, if (u.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        }
    }

    private fun startCodec(w: Int, h: Int) {
        val format = MediaFormat.createVideoFormat(AVC, w, h).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real time
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
        val c = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(AVC)
        c.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {
                if (mc !== codec) return
                freeInputs.addLast(index)
                try { feed() } catch (e: Exception) { stopCodec(); onError(e) }
            }

            override fun onOutputBufferAvailable(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                if (mc !== codec) return
                try {
                    mc.releaseOutputBuffer(index, true)
                    if (info.size > 0) onFrame()
                } catch (e: IllegalStateException) { /* stopping */ }
            }

            override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                if (mc !== codec) return
                stopCodec()
                this@H264Player.onError(e)
            }

            override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) = Unit
        }, handler)
        c.configure(format, surface, null, 0)
        c.start()
        codec = c
        width = w
        height = h
    }

    private fun stopCodec() {
        val c = codec ?: return
        codec = null
        freeInputs.clear()
        pending.clear()
        waitingForKey = true
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    private companion object {
        const val MAX_PENDING = 120
    }
}
