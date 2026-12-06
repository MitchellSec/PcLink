package dev.pclink.app

import android.media.MediaCodec
import android.media.MediaFormat
import java.io.DataInputStream
import java.io.EOFException
import java.nio.ByteBuffer

/** One record of `GET /sessions/{id}/stream` (PROTOCOL.md: Live screen view → Stream, 0.9.6). */
sealed class StreamRecord {
    /** The codecs the PC chose; null = JPEG frames / no sound. */
    data class Hello(val video: String?, val audio: String?) : StreamRecord()
    class Video(val unit: VideoUnit) : StreamRecord()
    class Audio(val seq: Long, val aac: Boolean, val rate: Int, val channels: Int, val data: ByteArray) : StreamRecord()
    data object KeepAlive : StreamRecord()
    data class End(val reason: String) : StreamRecord()
    /** A newer server's record type this app does not know: skipped. */
    data object Unknown : StreamRecord()
}

/** Longest record the app accepts (a video unit is at most 2 MiB). */
const val MAX_STREAM_RECORD = 4 * 1024 * 1024

/**
 * Reads the next record: `[length u32][type u8][payload]`, big-endian. Null at the end of the stream; throws on a
 * broken record. Pure (any input stream), so it is unit-tested.
 */
fun readStreamRecord(input: DataInputStream): StreamRecord? {
    val len = try { input.readInt() } catch (_: EOFException) { return null }
    if (len < 1 || len > MAX_STREAM_RECORD) throw java.io.IOException("Bad stream record length $len")
    val type = input.readUnsignedByte()
    val body = ByteArray(len - 1)
    input.readFully(body)
    val b = ByteBuffer.wrap(body)
    return when (type) {
        1 -> {
            if (body.size < 9) throw java.io.IOException("Short video record")
            val seq = b.int.toLong() and 0xFFFFFFFFL
            val key = (b.get().toInt() and 1) == 1
            val w = b.short.toInt() and 0xFFFF
            val h = b.short.toInt() and 0xFFFF
            StreamRecord.Video(VideoUnit(seq, key, w, h, body.copyOfRange(9, body.size)))
        }
        2 -> {
            if (body.size < 10) throw java.io.IOException("Short audio record")
            val seq = b.int.toLong() and 0xFFFFFFFFL
            val aac = b.get().toInt() == 1
            val rate = b.int
            val channels = b.get().toInt()
            StreamRecord.Audio(seq, aac, rate, channels, body.copyOfRange(10, body.size))
        }
        3 -> StreamRecord.KeepAlive
        4 -> StreamRecord.End(String(body, Charsets.UTF_8))
        5 -> {
            val parts = String(body, Charsets.UTF_8).split(',')
            StreamRecord.Hello(parts.getOrNull(0)?.ifEmpty { null }, parts.getOrNull(1)?.ifEmpty { null })
        }
        else -> StreamRecord.Unknown
    }
}

/** ADTS frames split out of [data], each without its header: (frames, profile, rate index, channel config). */
class AdtsFrames(val frames: List<ByteArray>, val profile: Int, val rateIndex: Int, val channelConfig: Int)

/** Splits ADTS data into raw AAC frames (headers removed). Null when it is not clean ADTS. Pure, so it is unit-tested. */
fun splitAdts(data: ByteArray): AdtsFrames? {
    val out = ArrayList<ByteArray>()
    var i = 0
    var profile = 1
    var rateIndex = 3
    var channels = 2
    while (i < data.size) {
        if (data.size - i < 7 || (data[i].toInt() and 0xFF) != 0xFF || (data[i + 1].toInt() and 0xF6) != 0xF0) return null
        val noCrc = (data[i + 1].toInt() and 1) == 1
        profile = (data[i + 2].toInt() and 0xC0) shr 6
        rateIndex = (data[i + 2].toInt() and 0x3C) shr 2
        channels = ((data[i + 2].toInt() and 1) shl 2) or ((data[i + 3].toInt() and 0xC0) shr 6)
        val len = ((data[i + 3].toInt() and 3) shl 11) or ((data[i + 4].toInt() and 0xFF) shl 3) or ((data[i + 5].toInt() and 0xFF) shr 5)
        val header = if (noCrc) 7 else 9
        if (len < header || i + len > data.size) return null
        out += data.copyOfRange(i + header, i + len)
        i += len
    }
    return AdtsFrames(out, profile, rateIndex, channels)
}

/** AudioSpecificConfig (csd-0) for an AAC decoder: object type = profile + 1, rate index, channel config. */
fun audioSpecificConfig(profile: Int, rateIndex: Int, channelConfig: Int): ByteArray {
    val v = ((profile + 1) shl 11) or (rateIndex shl 7) or (channelConfig shl 3)
    return byteArrayOf((v shr 8).toByte(), v.toByte())
}

/**
 * Plays the PC's AAC sound (0.9.6): the phone's AAC decoder turns frames back into PCM, which goes to [PcmPlayer]
 * (same ~250 ms cap behind the picture). A new rate or channel count opens a new decoder.
 */
class AacPlayer {
    private val pcm = PcmPlayer()
    private var codec: MediaCodec? = null
    private var rate = 0
    private var channels = 0
    private var pts = 0L

    fun play(rate: Int, channels: Int, adts: ByteArray) {
        val split = splitAdts(adts) ?: return
        if (codec == null || rate != this.rate || channels != this.channels) open(rate, channels, split)
        val c = codec ?: return
        for (frame in split.frames) {
            val index = runCatching { c.dequeueInputBuffer(10_000) }.getOrDefault(-1)
            if (index < 0) break // the decoder is behind: drop the rest, the picture matters more
            c.getInputBuffer(index)?.apply { clear(); put(frame) }
            c.queueInputBuffer(index, 0, frame.size, pts, 0)
            pts += 1024L * 1_000_000 / rate
            drain(c)
        }
        drain(c)
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val out = runCatching { c.dequeueOutputBuffer(info, 0) }.getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)
            when {
                out >= 0 -> {
                    val buf = c.getOutputBuffer(out)
                    if (buf != null && info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.get(bytes)
                        val fmt = c.outputFormat
                        val r = runCatching { fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(rate)
                        val ch = runCatching { fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(channels)
                        pcm.play(AudioChunk(0, r, ch, bytes))
                    }
                    c.releaseOutputBuffer(out, false)
                }
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> continue
                else -> return
            }
        }
    }

    private fun open(rate: Int, channels: Int, split: AdtsFrames) {
        releaseCodec()
        this.rate = rate
        this.channels = channels
        pts = 0
        codec = runCatching {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(audioSpecificConfig(split.profile, split.rateIndex, split.channelConfig)))
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, 0)
                start()
            }
        }.getOrNull()
    }

    private fun releaseCodec() {
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
    }

    fun release() {
        releaseCodec()
        pcm.release()
    }
}
