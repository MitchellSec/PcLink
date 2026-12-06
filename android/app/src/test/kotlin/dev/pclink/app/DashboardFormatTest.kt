package dev.pclink.app

import dev.pclink.app.ui.mainGpuIndex
import dev.pclink.app.ui.shortGpuName
import dev.pclink.core.model.GpuInfo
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

    @Test
    fun theGpuBesideTheCpuIsTheOneWithATemperature() {
        val intel = GpuInfo(name = "Intel UHD Graphics 630", usagePercent = 19.0)
        val nvidia = GpuInfo(name = "NVIDIA GeForce GTX 1050", usagePercent = 1.0, temperatureC = 49.0)
        assertEquals(1, mainGpuIndex(listOf(intel, nvidia)))
        assertEquals(0, mainGpuIndex(listOf(intel)))
        assertEquals(-1, mainGpuIndex(emptyList()))
    }
}
