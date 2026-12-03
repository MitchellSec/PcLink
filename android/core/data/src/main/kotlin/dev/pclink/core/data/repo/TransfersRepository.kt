package dev.pclink.core.data.repo

import dev.pclink.core.data.db.PcLinkDatabase
import dev.pclink.core.data.db.TransferDirection
import dev.pclink.core.data.db.TransferEntity
import dev.pclink.core.data.db.TransferStatus
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface TransfersRepository {
    fun history(): Flow<List<TransferEntity>>
    suspend fun enqueueUpload(deviceId: String?, fileName: String, localUri: String, sizeBytes: Long?): String
    suspend fun cancel(transfer: TransferEntity)
    suspend fun clearFinished()
}

@Singleton
class DefaultTransfersRepository @Inject constructor(private val db: PcLinkDatabase) : TransfersRepository {
    override fun history() = db.transfers().observeAll()

    override suspend fun enqueueUpload(deviceId: String?, fileName: String, localUri: String, sizeBytes: Long?): String {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        db.transfers().upsert(
            TransferEntity(id, deviceId, fileName, localUri, null, TransferDirection.UPLOAD, sizeBytes, 0,
                TransferStatus.QUEUED, null, now, now),
        )
        return id
    }

    override suspend fun cancel(transfer: TransferEntity) {
        db.transfers().upsert(transfer.copy(status = TransferStatus.CANCELLED, updatedAt = System.currentTimeMillis()))
    }

    override suspend fun clearFinished() = db.transfers().clearFinished()
}
