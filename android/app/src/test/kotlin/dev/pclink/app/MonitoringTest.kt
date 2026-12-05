package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.CpuInfo
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.DiskInfo
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.TelemetrySample
import dev.pclink.core.model.TelemetrySummary
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringTest {
    private val on = AlertSettings(enabled = true)
    private fun pc(id: String, online: Boolean) = DeviceDto(id, "PC $id", online = online)
    private fun sample(id: String, temp: Double? = null, free: Long = 500, total: Long = 1000) =
        TelemetrySample(id, cpu = CpuInfo(temperatureC = temp), disks = listOf(DiskInfo(name = "C:", totalBytes = total, freeBytes = free)))

    @Test
    fun historyKeepsGapsAndStatsIgnoreThem() {
        val points = listOf(
            TelemetrySummary("t1", cpuUsagePercent = 10.0, memoryUsagePercent = 40.0, minDiskFreePercent = 30.0),
            TelemetrySummary("t2", cpuUsagePercent = null, memoryUsagePercent = 50.0, cpuTemperatureC = 60.0),
            TelemetrySummary("t3", cpuUsagePercent = 30.0, memoryUsagePercent = 60.0),
        )
        val s = historySeries(points)
        assertEquals(listOf(10f, null, 30f), s.cpu)
        assertEquals(listOf(null, 60f, null), s.cpuTemp)
        assertEquals(SeriesStats(20f, 30f), seriesStats(s.cpu))
        assertNull(seriesStats(listOf(null, null)))
        assertTrue(historySeries(emptyList()).isEmpty)
    }

    @Test
    fun historyParsesTheServerJson() {
        val json = """[{"capturedAt":"2026-12-05T21:00:00Z","cpuUsagePercent":12.5,"cpuTemperatureC":null,"memoryUsagePercent":52.5,"gpuUsagePercent":41.0,"minDiskFreePercent":25.0}]"""
        val list = PcLinkJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(TelemetrySummary.serializer()), json)
        assertEquals(12.5, list[0].cpuUsagePercent!!, 0.0)
        assertNull(list[0].cpuTemperatureC)
    }

    @Test
    fun offlineAlertsOnTheTransitionOnly() {
        val (first, m1) = evaluateAlerts(on, AlertMemory(), listOf(pc("a", true)), emptyList(), emptyMap())
        assertTrue(first.isEmpty())
        val (second, m2) = evaluateAlerts(on, m1, listOf(pc("a", false)), emptyList(), emptyMap())
        assertEquals(listOf(PcAlert.Offline("a", "PC a")), second)
        val (third, _) = evaluateAlerts(on, m2, listOf(pc("a", false)), emptyList(), emptyMap())
        assertTrue(third.isEmpty())
    }

    @Test
    fun unreachableServerCountsAsOfflineForPcsThatWereOnline() {
        val (_, m1) = evaluateAlerts(on, AlertMemory(), listOf(pc("a", true), pc("b", false)), emptyList(), emptyMap())
        val (alerts, _) = evaluateAlerts(on, m1, null, listOf(pc("a", true), pc("b", true)), emptyMap())
        assertEquals(listOf(PcAlert.Offline("a", "PC a")), alerts)
    }

    @Test
    fun hotCpuAndLowDiskAlertOnceWhileTheyLast() {
        val pcs = listOf(pc("a", true))
        val (a1, m1) = evaluateAlerts(on, AlertMemory(), pcs, emptyList(), mapOf("a" to sample("a", temp = 91.0, free = 50)))
        assertEquals(listOf(PcAlert.CpuHot("a", "PC a", 91), PcAlert.DiskLow("a", "PC a", "C:", 5)), a1)
        val (a2, m2) = evaluateAlerts(on, m1, pcs, emptyList(), mapOf("a" to sample("a", temp = 92.0, free = 40)))
        assertTrue(a2.isEmpty())
        // Back to normal, then hot again: alerts again.
        val (_, m3) = evaluateAlerts(on, m2, pcs, emptyList(), mapOf("a" to sample("a", temp = 60.0)))
        val (a4, _) = evaluateAlerts(on, m3, pcs, emptyList(), mapOf("a" to sample("a", temp = 88.0)))
        assertEquals(listOf(PcAlert.CpuHot("a", "PC a", 88)), a4)
    }

    @Test
    fun unknownTemperatureNeverAlertsAndDisabledAlertsAreSilent() {
        val pcs = listOf(pc("a", true))
        val (a, _) = evaluateAlerts(on, AlertMemory(), pcs, emptyList(), mapOf("a" to sample("a", temp = null)))
        assertTrue(a.isEmpty())
        val (b, _) = evaluateAlerts(AlertSettings(enabled = false), AlertMemory(online = mapOf("a" to true)), listOf(pc("a", false)), emptyList(), emptyMap())
        assertTrue(b.isEmpty())
        val (c, _) = evaluateAlerts(on.copy(offline = false), AlertMemory(online = mapOf("a" to true)), listOf(pc("a", false)), emptyList(), emptyMap())
        assertTrue(c.isEmpty())
    }

    @Test
    fun lowestDiskSkipsDisksWithoutSizes() {
        val s = TelemetrySample("a", disks = listOf(
            DiskInfo(name = "C:", totalBytes = 1000, freeBytes = 300),
            DiskInfo(name = "D:", totalBytes = null, freeBytes = 1),
            DiskInfo(name = "E:", totalBytes = 1000, freeBytes = 100),
        ))
        assertEquals("E:" to 10.0, lowestDisk(s))
        assertNull(lowestDisk(TelemetrySample("a")))
    }

    @Test
    fun pausedPcIsReportedAsPaused() {
        assertEquals(QuickError.PAUSED, quickError(AppResult.Failure(AppError.Api(ErrorCode.DEVICE_PAUSED, 409))))
        assertEquals(QuickError.PAUSED, quickError(AppResult.Success(CommandDto("c", "d", CommandType.MEDIA_KEY,
            status = CommandStatus.FAILED, error = JsonPrimitive("DEVICE_PAUSED: Remote access is paused on this PC.")))))
        assertEquals(PowerOutcome.Paused, powerOutcome(CommandType.POWER_LOCK, AppResult.Failure(AppError.Api(ErrorCode.DEVICE_PAUSED, 409))))
    }
}
