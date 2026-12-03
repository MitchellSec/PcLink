package dev.pclink.core.data.repo

import dev.pclink.core.data.db.PcLinkDatabase
import dev.pclink.core.data.db.toDto
import dev.pclink.core.data.db.toEntity
import dev.pclink.core.model.AppResult
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.DeviceStatusPayload
import dev.pclink.core.model.PairingConfirmRequest
import dev.pclink.core.model.PairingPreviewDto
import dev.pclink.core.model.PairingPreviewRequest
import dev.pclink.core.model.PcLinkJson
import dev.pclink.core.model.Permission
import dev.pclink.core.model.RenameDeviceRequest
import dev.pclink.core.model.UpdatePermissionsRequest
import dev.pclink.core.model.WsTypes
import dev.pclink.core.model.onSuccess
import dev.pclink.core.network.ApplicationScope
import dev.pclink.core.network.PcLinkApi
import dev.pclink.core.network.RealtimeChannel
import dev.pclink.core.network.apiCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton

interface DevicesRepository {
    fun observeDevices(): Flow<List<DeviceDto>>
    fun observeDevice(id: String): Flow<DeviceDto?>
    suspend fun refresh(): AppResult<List<DeviceDto>>
    suspend fun rename(id: String, name: String): AppResult<DeviceDto>
    suspend fun remove(id: String): AppResult<Unit>
    suspend fun updatePermissions(id: String, permissions: Set<Permission>, unattended: Boolean): AppResult<DeviceDto>
}

interface PairingRepository {
    suspend fun preview(code: String): AppResult<PairingPreviewDto>
    suspend fun confirm(code: String, name: String, permissions: Set<Permission>, unattended: Boolean): AppResult<DeviceDto>
}

@Singleton
class DefaultDevicesRepository @Inject constructor(
    private val api: PcLinkApi,
    private val db: PcLinkDatabase,
    realtime: RealtimeChannel,
    @ApplicationScope scope: CoroutineScope,
) : DevicesRepository, PairingRepository {

    init {
        // Live online/offline updates from `device.status`.
        realtime.events
            .filter { it.type == WsTypes.DEVICE_STATUS }
            .onEach { env ->
                runCatching { PcLinkJson.decodeFromJsonElement(DeviceStatusPayload.serializer(), env.payload) }
                    .onSuccess { db.devices().updateStatus(it.deviceId, it.online, it.lastSeenAt) }
            }
            .launchIn(scope)
    }

    override fun observeDevices() = db.devices().observeAll().map { list -> list.map { it.toDto() } }

    override fun observeDevice(id: String) = db.devices().observe(id).map { it?.toDto() }

    override suspend fun refresh() = apiCall { api.devices() }.onSuccess { list ->
        db.devices().replaceAll(list.map { it.toEntity() })
    }

    override suspend fun rename(id: String, name: String) =
        apiCall { api.renameDevice(id, RenameDeviceRequest(name.trim())) }.onSuccess { db.devices().upsert(listOf(it.toEntity())) }

    override suspend fun remove(id: String) = apiCall { api.deleteDevice(id) }.onSuccess { db.devices().delete(id) }

    override suspend fun updatePermissions(id: String, permissions: Set<Permission>, unattended: Boolean) =
        apiCall { api.updatePermissions(id, UpdatePermissionsRequest(permissions.sortedBy { it.ordinal }, unattended)) }
            .onSuccess { db.devices().upsert(listOf(it.toEntity())) }

    override suspend fun preview(code: String) = apiCall { api.pairingPreview(PairingPreviewRequest(code)) }

    override suspend fun confirm(code: String, name: String, permissions: Set<Permission>, unattended: Boolean) =
        apiCall { api.pairingConfirm(PairingConfirmRequest(code, name.trim(), permissions.sortedBy { it.ordinal }, unattended)) }
            .onSuccess { db.devices().upsert(listOf(it.toEntity())) }
}
