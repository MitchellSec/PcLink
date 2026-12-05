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
}
