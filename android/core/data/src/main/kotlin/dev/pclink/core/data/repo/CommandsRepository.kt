package dev.pclink.core.data.repo

import dev.pclink.core.model.AppError
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.CommandType
import dev.pclink.core.model.CommandUpdatePayload
import dev.pclink.core.model.CreateCommandRequest
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.WsTypes
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.apiCall
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface CommandsRepository {
    /**
     * Posts the command and waits for a terminal status, using `command.update` over WS
     * with REST polling (`GET .../commands/{id}`) as a fallback.
     */
    suspend fun execute(deviceId: String, type: CommandType, params: JsonObject = JsonObject(emptyMap())): AppResult<CommandDto>
    suspend fun cancel(deviceId: String, commandId: String): AppResult<CommandDto>
}

@Singleton
class DefaultCommandsRepository @Inject constructor(
    private val api: PcLinkApi,
    private val realtime: RealtimeChannel,
) : CommandsRepository {

    var pollIntervalMillis: Long = 1_500
    var timeoutMillis: Long = 75_000 // agent expiry is 60 s; leave room for the EXPIRED transition

    override suspend fun execute(deviceId: String, type: CommandType, params: JsonObject): AppResult<CommandDto> {
        realtime.start()
        val created = apiCall { api.createCommand(deviceId, CreateCommandRequest(type, params, newNonce())) }
        val cmd = (created as? AppResult.Success)?.value ?: return created
        if (cmd.status.isTerminal) return created
        val final = withTimeoutOrNull(timeoutMillis) {
            channelFlow {
                launch {
                    realtime.events
                        .filter { it.type == WsTypes.COMMAND_UPDATE }
                        .mapNotNull { runCatching { PcLinkJson.decodeFromJsonElement(CommandUpdatePayload.serializer(), it.payload) }.getOrNull() }
                        .filter { it.commandId == cmd.id }
                        .collect { send(cmd.copy(status = it.status, result = it.result, error = it.error)) }
                }
                launch {
                    while (true) {
                        delay(pollIntervalMillis)
                        val r = apiCall { api.command(deviceId, cmd.id) }
                        if (r is AppResult.Success) send(r.value)
                    }
                }
                awaitClose()
            }.first { it.status.isTerminal }
        }
        return if (final != null) AppResult.Success(final) else AppResult.Failure(AppError.Timeout)
    }

    override suspend fun cancel(deviceId: String, commandId: String) = apiCall { api.cancelCommand(deviceId, commandId) }

    companion object {
        /** 32 hex chars, within the protocol's 16–64 range, unique per request. */
        fun newNonce(): String = UUID.randomUUID().toString().replace("-", "")
    }
}
