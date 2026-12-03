package dev.pclink.core.data.repo

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.ErrorCode
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.TelemetrySample
import dev.pclink.core.model.WsTypes
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.RealtimeState
import dev.pclink.core.network.apiCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import javax.inject.Singleton

interface TelemetryRepository {
    val realtimeState: StateFlow<RealtimeState>
    /** Last persisted snapshot; `Success(null)` when the PC never reported one (404). */
    suspend fun latest(deviceId: String): AppResult<TelemetrySample?>
    /** Live `telemetry.sample` stream; subscribes while collected and unsubscribes on cancellation. */
    fun live(deviceId: String): Flow<TelemetrySample>
}

@Singleton
class DefaultTelemetryRepository @Inject constructor(
    private val api: PcLinkApi,
    private val realtime: RealtimeChannel,
) : TelemetryRepository {
    override val realtimeState: StateFlow<RealtimeState> = realtime.state

    override suspend fun latest(deviceId: String): AppResult<TelemetrySample?> =
        when (val r = apiCall { api.latestTelemetry(deviceId) }) {
            is AppResult.Success -> r
            is AppResult.Failure -> {
                val e = r.error
                if (e is AppError.Api && e.code == ErrorCode.NOT_FOUND) AppResult.Success(null) else r
            }
        }

    override fun live(deviceId: String): Flow<TelemetrySample> = flow {
        realtime.start()
        realtime.subscribeTelemetry(deviceId)
        try {
            emitAll(
                realtime.events
                    .filter { it.type == WsTypes.TELEMETRY_SAMPLE }
                    .mapNotNull { env ->
                        runCatching { PcLinkJson.decodeFromJsonElement(TelemetrySample.serializer(), env.payload) }.getOrNull()
                    }
                    .filter { it.deviceId == deviceId },
            )
        } finally {
            realtime.unsubscribeTelemetry(deviceId)
        }
    }
}
