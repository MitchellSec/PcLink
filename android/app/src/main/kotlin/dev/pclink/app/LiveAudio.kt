package dev.pclink.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.nio.ByteBuffer

/** One chunk of the PC's sound: 16-bit little-endian interleaved PCM (PROTOCOL.md: Live screen view → Audio, 0.9.1). */
class AudioChunk(val seq: Long, val rate: Int, val channels: Int, val pcm: ByteArray)

/** What one `GET /sessions/{id}/audio` returned. */
class AudioBatch(val lastSeq: Long, val chunks: List<AudioChunk>)

/**
 * Splits an audio answer into chunks: records of `[length u32][seq u32][rate u32][channels u8][pcm]`, big-endian
 * header, `length` counting everything after itself. A truncated or odd record ends the list. Pure, so it is unit-tested.
 */
fun parseAudioRecords(body: ByteArray): List<AudioChunk> {
    val b = ByteBuffer.wrap(body)
    val out = ArrayList<AudioChunk>()
    while (b.remaining() >= 4) {
        val len = b.int
        if (len < 9 || len > b.remaining()) break
        val seq = b.int.toLong() and 0xFFFFFFFFL
        val rate = b.int
        val channels = b.get().toInt()
        val pcm = ByteArray(len - 9)
        b.get(pcm)
        if (rate !in 8_000..192_000 || channels !in 1..2) break
        out += AudioChunk(seq, rate, channels, pcm)
    }
    return out
}

/**
 * Plays the PC's sound as it arrives. Keeps at most ~[MAX_QUEUE_MS] queued: when the network delivers in bursts, the
 * excess is dropped so the sound stays with the picture instead of drifting behind it. A new rate or channel count
 * opens a new track.
 */
class PcmPlayer {
    private var track: AudioTrack? = null
    private var rate = 0
    private var channels = 0
    private var written = 0L

    fun play(c: AudioChunk) {
        if (track == null || c.rate != rate || c.channels != channels) open(c.rate, c.channels)
        val t = track ?: return
        val frameBytes = 2 * channels
        val queued = written - (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
        if (queued * 1000 / rate > MAX_QUEUE_MS) return // behind: skip this chunk
        val n = t.write(c.pcm, 0, c.pcm.size - c.pcm.size % frameBytes, AudioTrack.WRITE_NON_BLOCKING)
        if (n > 0) written += n / frameBytes
    }

    private fun open(rate: Int, channels: Int) {
        release()
        val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(0)
        val wanted = rate * channels * 2 * BUFFER_MS / 1000
        track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                    .setChannelMask(mask).build())
                .setBufferSizeInBytes(maxOf(min, wanted))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
                .also {
                    // A track starts once its buffer is full by default; start after ~40 ms instead (API 31+).
                    if (android.os.Build.VERSION.SDK_INT >= 31) it.setStartThresholdInFrames(rate * START_MS / 1000)
                    it.play()
                }
        }.getOrNull()
        this.rate = rate
        this.channels = channels
        written = 0
    }

    fun release() {
        track?.let { runCatching { it.pause(); it.flush(); it.release() } }
        track = null
    }

    companion object {
        const val MAX_QUEUE_MS = 250
        /** Less than [MAX_QUEUE_MS]: older phones only start a track once its buffer is full. */
        const val BUFFER_MS = 200
        const val START_MS = 40
    }
}
