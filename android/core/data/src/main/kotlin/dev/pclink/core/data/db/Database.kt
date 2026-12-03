package dev.pclink.core.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.Permission
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val hostname: String?,
    val osVersion: String?,
    val manufacturer: String?,
    val model: String?,
    val agentVersion: String?,
    val fingerprint: String?,
    val online: Boolean,
    val lastSeenAt: String?,
    val pairedAt: String?,
    val permissions: List<Permission>,
    val unattendedAccess: Boolean,
    val macAddresses: List<String>,
    val tailscaleIp: String?,
)

fun DeviceEntity.toDto() = DeviceDto(id, name, hostname, osVersion, manufacturer, model, agentVersion, fingerprint,
    online, lastSeenAt, pairedAt, permissions, unattendedAccess, macAddresses, tailscaleIp)

fun DeviceDto.toEntity() = DeviceEntity(id, name, hostname, osVersion, manufacturer, model, agentVersion, fingerprint,
    online, lastSeenAt, pairedAt, permissions, unattendedAccess, macAddresses, tailscaleIp)

enum class TransferDirection { UPLOAD, DOWNLOAD }
enum class TransferStatus { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }

@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val id: String,
    val deviceId: String?,
    val fileName: String,
    val localUri: String,
    val remotePath: String?,
    val direction: TransferDirection,
    val sizeBytes: Long?,
    val transferredBytes: Long,
    val status: TransferStatus,
    val sha256: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY online DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices WHERE id = :id")
    fun observe(id: String): Flow<DeviceEntity?>

    @Upsert suspend fun upsert(devices: List<DeviceEntity>)

    @Query("DELETE FROM devices WHERE id = :id") suspend fun delete(id: String)

    @Query("DELETE FROM devices WHERE id NOT IN (:keep)") suspend fun deleteOthers(keep: List<String>)

    @Query("DELETE FROM devices") suspend fun clear()

    @Query("UPDATE devices SET online = :online, lastSeenAt = COALESCE(:lastSeenAt, lastSeenAt) WHERE id = :id")
    suspend fun updateStatus(id: String, online: Boolean, lastSeenAt: String?)

    @Transaction
    suspend fun replaceAll(devices: List<DeviceEntity>) {
        if (devices.isEmpty()) clear() else deleteOthers(devices.map { it.id })
        upsert(devices)
    }
}

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TransferEntity>>

    @Upsert suspend fun upsert(transfer: TransferEntity)

    @Query("DELETE FROM transfers WHERE status IN ('COMPLETED','FAILED','CANCELLED')")
    suspend fun clearFinished()

    @Query("DELETE FROM transfers WHERE id = :id") suspend fun delete(id: String)
}

class Converters {
    @TypeConverter fun permissionsToString(v: List<Permission>): String = v.joinToString(",") { it.name }
    @TypeConverter fun stringToPermissions(v: String): List<Permission> =
        v.split(',').mapNotNull { s -> Permission.entries.firstOrNull { it.name == s } }
    @TypeConverter fun listToString(v: List<String>): String = v.joinToString("\u001F")
    @TypeConverter fun stringToList(v: String): List<String> = if (v.isEmpty()) emptyList() else v.split('\u001F')
}

@Database(entities = [DeviceEntity::class, TransferEntity::class], version = 1, exportSchema = true)
@TypeConverters(Converters::class)
abstract class PcLinkDatabase : RoomDatabase() {
    abstract fun devices(): DeviceDao
    abstract fun transfers(): TransferDao
}
