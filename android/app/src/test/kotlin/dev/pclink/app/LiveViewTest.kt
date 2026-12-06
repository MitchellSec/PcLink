package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveViewTest {
    @Test
    fun serverEndReasonsMapToMessages() {
        assertEquals(LiveEnd.USER, liveEndFor("USER_ENDED"))
        assertEquals(LiveEnd.PC_STOPPED, liveEndFor("PC_ENDED"))
        assertEquals(LiveEnd.NO_PERMISSION, liveEndFor("PERMISSION_REVOKED"))
        assertEquals(LiveEnd.PAUSED, liveEndFor("REMOTE_ACCESS_PAUSED"))
        assertEquals(LiveEnd.LOST, liveEndFor("VIEWER_GONE"))
        assertEquals(LiveEnd.PC_REFUSED, liveEndFor("UNSUPPORTED_SESSION"))
        assertEquals(LiveEnd.FAILED, liveEndFor("something new"))
        assertEquals(LiveEnd.FAILED, liveEndFor(null as String?))
    }

    @Test
    fun apiErrorsMapToMessages() {
        assertEquals(LiveEnd.PAUSED, liveEndFor(AppError.Api(ErrorCode.SESSION_ENDED, 410, "DEVICE_PAUSED")))
        assertEquals(LiveEnd.NO_PERMISSION, liveEndFor(AppError.Api(ErrorCode.PERMISSION_DENIED, 403)))
        assertEquals(LiveEnd.OFFLINE, liveEndFor(AppError.Api(ErrorCode.DEVICE_OFFLINE, 409)))
        assertEquals(LiveEnd.LOST, liveEndFor(AppError.Network))
        assertEquals(LiveEnd.FAILED, liveEndFor(AppError.Api(ErrorCode.INTERNAL, 500)))
    }

    @Test
    fun touchesMapOntoThePcMonitor() {
        // 1920x1080 picture fit in a 1080x2000 portrait box: drawn 1080x607.5, starting at y = 696.25.
        val centre = touchToScreen(540f, 1000f, 1080f, 2000f, 1920, 1080)!!
        assertEquals(0.5f, centre.first, 0.001f)
        assertEquals(0.5f, centre.second, 0.001f)
        val corner = touchToScreen(0f, 696.25f, 1080f, 2000f, 1920, 1080)!!
        assertEquals(0f, corner.first, 0.001f)
        assertEquals(0f, corner.second, 0.001f)
        assertNull(touchToScreen(540f, 100f, 1080f, 2000f, 1920, 1080)) // black bar above the picture
        // Zoomed 2x around the centre: the box centre still shows the picture centre; a touch 270 px right of it
        // lands a quarter of the drawn width / 2 further.
        val zoomed = touchToScreen(810f, 1000f, 1080f, 2000f, 1920, 1080, scale = 2f)!!
        assertEquals(0.625f, zoomed.first, 0.001f)
        // Panned right by 270 px at 2x: the centre touch now shows what was left of centre.
        val panned = touchToScreen(540f, 1000f, 1080f, 2000f, 1920, 1080, scale = 2f, panX = 270f)!!
        assertEquals(0.375f, panned.first, 0.001f)
        assertNull(touchToScreen(1f, 1f, 0f, 0f, 1920, 1080))
    }

    @Test
    fun fpsMeterCountsFramesInTheWindow() {
        val m = FpsMeter(windowMillis = 2_000)
        assertEquals(0f, m.tick(0), 0f)
        m.tick(250); m.tick(500); m.tick(750)
        assertEquals(4f, m.tick(1000), 0.01f)
        assertEquals(0f, FpsMeter().tick(10_000), 0f)
        // Old frames fall out of the window.
        assertEquals(0.5f, m.tick(3_000), 0.01f)
    }

    @Test
    fun pinchZoomKeepsThePointUnderTheFingersAndStaysInside() {
        // Box 1000x500. Pinch 2x around (750, 250): that point keeps showing the same part of the picture.
        val z = LiveZoom().transform(750f, 250f, 0f, 0f, 2f, 1000f, 500f)
        assertEquals(2f, z.scale, 0.001f)
        assertEquals(-250f, z.panX, 0.001f)
        assertEquals(0f, z.panY, 0.001f)
        // The touch mapping agrees: (750, 250) still lands three quarters across the picture.
        val p = touchToScreen(750f, 250f, 1000f, 500f, 1000, 500, z.scale, z.panX, z.panY)!!
        assertEquals(0.75f, p.first, 0.001f)
        // Dragging far right is stopped at the picture's left edge (pan ≤ box * (scale - 1) / 2).
        val dragged = z.transform(500f, 250f, 5000f, 0f, 1f, 1000f, 500f)
        assertEquals(500f, dragged.panX, 0.001f)
        // Zooming back out to 1x centres it again, and zoom is limited to 1x–6x.
        val out = dragged.transform(500f, 250f, 0f, 0f, 0.1f, 1000f, 500f)
        assertEquals(1f, out.scale, 0.001f)
        assertEquals(0f, out.panX, 0.001f)
        assertEquals(0f, out.panY, 0.001f)
        assertEquals(6f, LiveZoom().transform(0f, 0f, 0f, 0f, 50f, 1000f, 500f).scale, 0.001f)
    }

    @Test
    fun videoRecordsAreSplitIntoUnits() {
        fun record(seq: Int, key: Boolean, data: ByteArray): ByteArray =
            java.nio.ByteBuffer.allocate(13 + data.size).putInt(9 + data.size).putInt(seq).put(if (key) 1 else 0)
                .putShort(1920.toShort()).putShort(1080.toShort()).put(data).array()
        val body = record(7, true, byteArrayOf(0, 0, 0, 1, 0x65)) + record(8, false, byteArrayOf(0, 0, 1, 0x41)) +
            byteArrayOf(0, 0, 0, 50, 1) // a truncated record is ignored
        val units = parseVideoRecords(body)
        assertEquals(listOf(7L, 8L), units.map { it.seq })
        assertEquals(listOf(true, false), units.map { it.key })
        assertEquals(1920, units[0].width)
        assertEquals(1080, units[1].height)
        assertEquals(listOf<Byte>(0, 0, 1, 0x41), units[1].data.toList())
        assertEquals(emptyList<VideoUnit>(), parseVideoRecords(ByteArray(0)))
    }

    @Test
    fun audioRecordsAreSplitIntoChunks() {
        fun record(seq: Int, rate: Int, channels: Int, pcm: ByteArray): ByteArray =
            java.nio.ByteBuffer.allocate(13 + pcm.size).putInt(9 + pcm.size).putInt(seq).putInt(rate).put(channels.toByte()).put(pcm).array()
        val body = record(3, 48_000, 2, ByteArray(8) { it.toByte() }) + record(4, 44_100, 1, byteArrayOf(1, 2)) +
            record(5, 1, 2, ByteArray(4)) // an impossible rate ends the list
        val chunks = parseAudioRecords(body)
        assertEquals(listOf(3L, 4L), chunks.map { it.seq })
        assertEquals(listOf(48_000, 44_100), chunks.map { it.rate })
        assertEquals(listOf(2, 1), chunks.map { it.channels })
        assertEquals(8, chunks[0].pcm.size)
        assertEquals(emptyList<AudioChunk>(), parseAudioRecords(byteArrayOf(0, 0, 0, 40, 1)))
    }
}
