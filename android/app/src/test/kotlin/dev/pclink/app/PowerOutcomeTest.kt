package dev.pclink.app

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandStatus
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.ErrorCode
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class PowerOutcomeTest {
    private fun cmd(status: CommandStatus, error: String? = null) =
        AppResult.Success(CommandDto("c1", "d1", CommandType.POWER_LOCK, status = status, error = error?.let(::JsonPrimitive)))

    @Test
    fun succeededIsDoneForThatAction() =
        assertEquals(PowerOutcome.Done(CommandType.POWER_RESTART), powerOutcome(CommandType.POWER_RESTART, cmd(CommandStatus.SUCCEEDED)))

    @Test
    fun theServerOrThePcRefusingShowsDenied() {
        assertEquals(PowerOutcome.Denied, powerOutcome(CommandType.POWER_LOCK, AppResult.Failure(AppError.Api(ErrorCode.PERMISSION_DENIED, 403))))
        assertEquals(PowerOutcome.Denied, powerOutcome(CommandType.POWER_LOCK, cmd(CommandStatus.FAILED, "PERMISSION_DENIED: Permission Power not granted.")))
    }

    @Test
    fun offlineExpiredAndOtherFailures() {
        assertEquals(PowerOutcome.Offline, powerOutcome(CommandType.POWER_LOCK, AppResult.Failure(AppError.Api(ErrorCode.DEVICE_OFFLINE, 409))))
        assertEquals(PowerOutcome.TimedOut, powerOutcome(CommandType.POWER_LOCK, cmd(CommandStatus.EXPIRED)))
        assertEquals(PowerOutcome.TimedOut, powerOutcome(CommandType.POWER_LOCK, AppResult.Failure(AppError.Timeout)))
        assertEquals(PowerOutcome.Failed, powerOutcome(CommandType.POWER_LOCK, cmd(CommandStatus.FAILED, "Access denied")))
        assertEquals(PowerOutcome.Failed, powerOutcome(CommandType.POWER_LOCK, AppResult.Failure(AppError.Network)))
    }
}
