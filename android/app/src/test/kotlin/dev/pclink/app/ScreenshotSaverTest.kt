package dev.pclink.app

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotSaverTest {
    private val now = LocalDateTime.of(2026, 12, 5, 18, 45, 1)

    @Test
    fun fileNameUsesThePcNameAndTheTime() {
        assertEquals("PCLink_MIT_20261205_184501.jpg", ScreenshotSaver.fileName("MIT", now))
    }

    @Test
    fun fileNameSanitizesOrFallsBack() {
        assertEquals("PCLink_PC-do-Mayck_20261205_184501.jpg", ScreenshotSaver.fileName("  PC do Mayck / ", now))
        assertEquals("PCLink_PC_20261205_184501.jpg", ScreenshotSaver.fileName(null, now))
        assertEquals("PCLink_PC_20261205_184501.jpg", ScreenshotSaver.fileName("!!! ###", now))
        assertEquals(32, ScreenshotSaver.fileName("x".repeat(80), now).removePrefix("PCLink_").substringBefore("_").length)
    }
}
