package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.11.0: showing the phone's screen on the PC. */
class PhoneScreenTest {
    @Test
    fun captureSizeKeepsTheShapeWithTheShortSideAt720() {
        assertEquals(720 to 1600, captureSize(1080, 2400))
        assertEquals(1600 to 720, captureSize(2400, 1080))
        assertEquals(720 to 1280, captureSize(720, 1280))   // already small: unchanged
        assertEquals(480 to 848, captureSize(481, 853))     // multiples of 16 (rows without padding)
        assertEquals(720 to 1552, captureSize(1440, 3124))
    }

    @Test
    fun errorsSayWhatHappened() {
        assertEquals(PhoneShareError.PC_OFFLINE, shareError(AppError.Api(ErrorCode.DEVICE_OFFLINE, 409)))
        assertEquals(PhoneShareError.PC_PAUSED, shareError(AppError.Api(ErrorCode.DEVICE_PAUSED, 409)))
        assertEquals(PhoneShareError.PC_ENDED, shareError(AppError.Api(ErrorCode.SESSION_ENDED, 410, "PC_ENDED")))
        assertEquals(PhoneShareError.PC_ENDED, shareError(AppError.Api(ErrorCode.NOT_FOUND, 404)))
        assertEquals(PhoneShareError.NETWORK, shareError(AppError.Network))
        assertEquals(PhoneShareError.FAILED, shareError(AppError.Api(ErrorCode.VALIDATION_FAILED, 400)))
    }

    @Test
    fun onlyNetworkTroubleIsRetried() {
        assertTrue(retryable(AppError.Network))
        assertTrue(retryable(AppError.Timeout))
        assertTrue(retryable(AppError.Api(ErrorCode.INTERNAL, 503)))
        assertFalse(retryable(AppError.Api(ErrorCode.SESSION_ENDED, 410)))
        assertFalse(retryable(AppError.Api(ErrorCode.UNKNOWN, 413)))
    }
}
