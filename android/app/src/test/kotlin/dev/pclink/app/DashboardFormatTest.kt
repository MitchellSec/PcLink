package dev.pclink.app

import dev.pclink.app.ui.shortGpuName
import dev.pclink.app.ui.speed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardFormatTest {
    @Test
    fun gpuNamesLoseTrademarkMarks() {
        assertEquals("Intel UHD Graphics 630", shortGpuName("Intel(R) UHD Graphics 630"))
        assertEquals("NVIDIA GeForce GTX 1050", shortGpuName("NVIDIA GeForce GTX 1050"))
        assertNull(shortGpuName("  "))
        assertNull(shortGpuName(null))
    }

    @Test
    fun networkSpeedPicksAReadableUnit() {
        assertEquals("820 B/s", speed(820f))
        assertEquals("12 KB/s", speed(12_288f))
        assertTrue(speed(3_565_158f).matches(Regex("3[.,]4 MB/s")))
    }
}
