package dev.pclink.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStreamTest {
    private fun record(type: Int, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(5 + payload.size).putInt(payload.size + 1).put(type.toByte()).put(payload).array()

    private fun input(vararg records: ByteArray): DataInputStream {
        val out = ByteArrayOutputStream()
        records.forEach { out.write(it) }
        return DataInputStream(ByteArrayInputStream(out.toByteArray()))
    }

    /** One ADTS frame (no CRC): AAC-LC, 48 kHz (index 3), stereo, [payload] after the 7-byte header. */
    private fun adts(payload: ByteArray, rateIndex: Int = 3, channels: Int = 2): ByteArray {
        val len = payload.size + 7
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            ((1 shl 6) or (rateIndex shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
        return h + payload
    }

    @Test fun readsEveryRecordTypeInOrder() {
        val video = ByteBuffer.allocate(12).putInt(7).put(1).putShort(1920).putShort(1080).put(byteArrayOf(0, 0, 1)).array()
        val audio = ByteBuffer.allocate(12).putInt(9).put(1).putInt(48000).put(2).put(byteArrayOf(5, 6)).array()
        val s = input(
            record(5, "H264,AAC".toByteArray()), record(1, video), record(2, audio), record(3, ByteArray(0)),
            record(4, "PC_ENDED".toByteArray()),
        )
        assertEquals(StreamRecord.Hello("H264", "AAC"), readStreamRecord(s))
        val v = readStreamRecord(s) as StreamRecord.Video
        assertEquals(7L, v.unit.seq); assertTrue(v.unit.key); assertEquals(1920, v.unit.width); assertEquals(1080, v.unit.height)
        assertArrayEquals(byteArrayOf(0, 0, 1), v.unit.data)
        val a = readStreamRecord(s) as StreamRecord.Audio
        assertEquals(9L, a.seq); assertTrue(a.aac); assertEquals(48000, a.rate); assertEquals(2, a.channels)
        assertArrayEquals(byteArrayOf(5, 6), a.data)
        assertEquals(StreamRecord.KeepAlive, readStreamRecord(s))
        assertEquals(StreamRecord.End("PC_ENDED"), readStreamRecord(s))
        assertNull(readStreamRecord(s))
    }

    @Test fun jpegSessionWithoutSoundSaysSoInTheHello() =
        assertEquals(StreamRecord.Hello(null, null), readStreamRecord(input(record(5, ",".toByteArray()))))

    @Test fun unknownRecordTypesAreSkipped() {
        val s = input(record(9, byteArrayOf(1, 2, 3)), record(3, ByteArray(0)))
        assertEquals(StreamRecord.Unknown, readStreamRecord(s))
        assertEquals(StreamRecord.KeepAlive, readStreamRecord(s))
    }

    @Test(expected = IOException::class) fun hugeLengthIsRefused() {
        readStreamRecord(DataInputStream(ByteArrayInputStream(ByteBuffer.allocate(5).putInt(MAX_STREAM_RECORD + 1).put(3).array())))
    }

    @Test(expected = IOException::class) fun cutRecordThrows() {
        readStreamRecord(DataInputStream(ByteArrayInputStream(record(4, "PC_ENDED".toByteArray()).copyOf(7))))
    }

    @Test fun adtsIsSplitIntoRawFrames() {
        val split = splitAdts(adts(byteArrayOf(1, 2, 3)) + adts(byteArrayOf(4, 5)))!!
        assertEquals(2, split.frames.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), split.frames[0])
        assertArrayEquals(byteArrayOf(4, 5), split.frames[1])
        assertEquals(1, split.profile); assertEquals(3, split.rateIndex); assertEquals(2, split.channelConfig)
    }

    @Test fun brokenAdtsIsRejected() {
        assertNull(splitAdts(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
        assertNull(splitAdts(adts(byteArrayOf(1, 2, 3)).copyOf(8)))
    }

    @Test fun audioSpecificConfigForAacLc48kStereo() =
        // object type 2 (LC), rate index 3, 2 channels: 00010 0011 0010 000 = 0x11 0x90
        assertArrayEquals(byteArrayOf(0x11, 0x90.toByte()), audioSpecificConfig(1, 3, 2))

    @Test fun audioSpecificConfigFor44kMono() =
        // object type 2, rate index 4, 1 channel: 00010 0100 0001 000 = 0x12 0x08
        assertArrayEquals(byteArrayOf(0x12, 0x08), audioSpecificConfig(1, 4, 1))
}
