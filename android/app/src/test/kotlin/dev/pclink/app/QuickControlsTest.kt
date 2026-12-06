package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.MediaInfoResult
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.ProcessInfo
import dev.pclink.core.model.ProcessListResult
import dev.pclink.core.model.ScreenshotInfo
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickControlsTest {
    private fun cmd(status: CommandStatus, error: String? = null) =
        AppResult.Success(CommandDto("c1", "d1", CommandType.PROCESS_KILL, status = status, error = error?.let(::JsonPrimitive)))

    @Test
    fun outcomesMapToWhatTheScreenSays() {
        assertNull(quickError(cmd(CommandStatus.SUCCEEDED)))
        assertEquals(QuickError.TIMEOUT, quickError(cmd(CommandStatus.EXPIRED)))
        assertEquals(QuickError.PROTECTED, quickError(cmd(CommandStatus.FAILED, "PROCESS_PROTECTED: This process is protected.")))
        assertEquals(QuickError.LOCKED, quickError(cmd(CommandStatus.FAILED, "SCREEN_UNAVAILABLE: locked")))
        assertEquals(QuickError.DENIED, quickError(cmd(CommandStatus.FAILED, "PERMISSION_DENIED: Permission SCREENSHOT not granted.")))
        assertEquals(QuickError.NOT_FOUND, quickError(cmd(CommandStatus.FAILED, "NOT_FOUND: Process not found.")))
        assertEquals(QuickError.BUSY, quickError(cmd(CommandStatus.FAILED, "CLIPBOARD_UNAVAILABLE: Another app is using the clipboard.")))
        assertEquals(QuickError.FAILED, quickError(cmd(CommandStatus.FAILED, "something else")))
        assertEquals(QuickError.OFFLINE, quickError(AppResult.Failure(AppError.Api(ErrorCode.DEVICE_OFFLINE, 409))))
        assertEquals(QuickError.DENIED, quickError(AppResult.Failure(AppError.Api(ErrorCode.PERMISSION_DENIED, 403))))
        assertEquals(QuickError.TIMEOUT, quickError(AppResult.Failure(AppError.Timeout)))
    }

    @Test
    fun processesAreSearchedByNameAndBusiestFirst() {
        val all = listOf(
            ProcessInfo(1, "chrome", cpuPercent = 2.0, memoryBytes = 900),
            ProcessInfo(2, "Code", cpuPercent = 10.0, memoryBytes = 500),
            ProcessInfo(3, "notepad", cpuPercent = null, memoryBytes = 10),
            ProcessInfo(4, "chromedriver", cpuPercent = 2.0, memoryBytes = 1000),
        )
        assertEquals(listOf(2, 4, 1, 3), filterProcesses(all, "").map { it.pid })
        assertEquals(listOf(4, 1), filterProcesses(all, "  CHROME ").map { it.pid })
        assertEquals(emptyList<Int>(), filterProcesses(all, "steam").map { it.pid })
    }

    @Test
    fun agentResultsDecode() {
        val media = PcLinkJson.decodeFromString(MediaInfoResult.serializer(),
            """{"title":null,"artist":null,"app":"Spotify","playing":false,"volume":67,"muted":null,"outputDevices":["Speakers (Realtek)"]}""")
        assertEquals(67, media.volume)
        assertNull(media.muted)
        assertEquals(listOf("Speakers (Realtek)"), media.outputDevices)
        val list = PcLinkJson.decodeFromString(ProcessListResult.serializer(),
            """{"processes":[{"pid":10,"name":"notepad","cpuPercent":1.5,"memoryBytes":1000,"status":"running","protected":false}],"truncated":true}""")
        assertEquals(true, list.truncated)
        assertEquals(ScreenshotInfo("image/jpeg", 1920, 1080),
            PcLinkJson.decodeFromString(ScreenshotInfo.serializer(), """{"mime":"image/jpeg","width":1920,"height":1080}"""))
    }
}
