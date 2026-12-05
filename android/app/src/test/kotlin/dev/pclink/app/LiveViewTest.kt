package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.ErrorCode
import org.junit.Assert.assertEquals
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
