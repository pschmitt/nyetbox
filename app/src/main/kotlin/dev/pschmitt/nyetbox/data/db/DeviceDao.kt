package dev.pschmitt.nyetbox.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Narrow projection of [DeviceEntity] for read paths that only ever need identity plus the fields
 * used to render a dashboard/search list row (thumbnail, asset tag, status) - not every column,
 * including the potentially sizable `comments`/`customFieldsJson` ones (NBC-422).
 */
data class DeviceLookup(
    val id: Int,
    val deviceTypeId: Int?,
    val assetTag: String?,
    val statusLabel: String?,
)

/**
 * What the "Connected devices" tab renders per row (NBC-478) - identity, name, device type and
 * status; none of the wide `comments`/`customFieldsJson` columns.
 */
data class ConnectedDeviceRow(
    val id: Int,
    val name: String,
    val deviceTypeId: Int?,
    val deviceTypeModel: String?,
    val statusLabel: String?,
)

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT id, deviceTypeId, assetTag, statusLabel FROM devices")
    fun observeLookup(): Flow<List<DeviceLookup>>

    /**
     * Just the devices called [names] (matched exactly, or ASCII-case-insensitively via
     * [lowerNames], the same names lowercased) as narrow [ConnectedDeviceRow]s - the connected
     * devices tab used to observe the whole `devices` table with every column for this (NBC-478).
     */
    @Query(
        """
        SELECT id, name, deviceTypeId, deviceTypeModel, statusLabel FROM devices
        WHERE name IN (:names) OR lower(name) IN (:lowerNames)
        ORDER BY name COLLATE NOCASE
        """
    )
    fun observeByNames(
        names: List<String>,
        lowerNames: List<String>,
    ): Flow<List<ConnectedDeviceRow>>

    @Query(
        """
        SELECT * FROM devices
        WHERE name LIKE '%' || :query || '%'
           OR serial LIKE '%' || :query || '%'
           OR assetTag LIKE '%' || :query || '%'
           OR primaryIp LIKE '%' || :query || '%'
           OR statusLabel LIKE '%' || :query || '%'
           OR siteName LIKE '%' || :query || '%'
           OR rackName LIKE '%' || :query || '%'
           OR roleName LIKE '%' || :query || '%'
           OR manufacturerName LIKE '%' || :query || '%'
           OR deviceTypeModel LIKE '%' || :query || '%'
           OR comments LIKE '%' || :query || '%'
        ORDER BY name COLLATE NOCASE
        """
    )
    fun search(query: String): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices WHERE id = :id") fun observeById(id: Int): Flow<DeviceEntity?>

    @Query("SELECT * FROM devices WHERE id = :id") suspend fun getById(id: Int): DeviceEntity?

    @Query(
        """
        SELECT * FROM devices
        WHERE lower(assetTag) = lower(:assetTag)
           OR lower(assetTag) = lower(:assetTagWithoutPrefix)
        LIMIT 1
        """
    )
    suspend fun getByAssetTag(assetTag: String, assetTagWithoutPrefix: String): DeviceEntity?

    /** NetBox does not keep serial numbers unique, so this can be several devices. */
    @Query(
        """
        SELECT * FROM devices
        WHERE lower(trim(serial)) = lower(trim(:serial))
        ORDER BY name COLLATE NOCASE
        """
    )
    suspend fun getBySerial(serial: String): List<DeviceEntity>

    @Query("SELECT * FROM devices WHERE rackId = :rackId")
    fun observeInRack(rackId: Int): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices") suspend fun getAll(): List<DeviceEntity>

    @Query("DELETE FROM devices WHERE id = :id") suspend fun deleteById(id: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(devices: List<DeviceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(device: DeviceEntity)

    @Query("DELETE FROM devices") suspend fun clear()

    @Query("SELECT COUNT(*) FROM devices") suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM devices") fun observeCount(): Flow<Int>

    /**
     * See [dev.pschmitt.nyetbox.data.db.NetBoxObjectDao.pruneStale] (NBC-458: outbox rows are
     * kept).
     */
    @Query(
        """
        DELETE FROM devices
        WHERE syncedAt < :cutoff
          AND NOT EXISTS (
              SELECT 1 FROM pending_edits p
              WHERE p.endpointPath = 'api/dcim/devices/' AND p.id = devices.id
          )
        """
    )
    suspend fun pruneStale(cutoff: Long)

    @Query("SELECT id FROM pending_edits WHERE endpointPath = 'api/dcim/devices/'")
    suspend fun pendingDeviceIds(): List<Int>

    /** See [dev.pschmitt.nyetbox.data.db.NetBoxObjectDao.upsertAllRespectingPending]. */
    @Transaction
    suspend fun upsertAllRespectingPending(devices: List<DeviceEntity>) {
        val pending = pendingDeviceIds().toHashSet()
        val writable = devices.filterNot { it.id in pending }
        if (writable.isNotEmpty()) upsertAll(writable)
    }

    @Transaction
    suspend fun upsertRespectingPending(device: DeviceEntity): Boolean {
        if (device.id in pendingDeviceIds()) return false
        upsert(device)
        return true
    }

    /**
     * Count of cached devices in [rackId] whose [DeviceEntity.syncedAt] is at or after [cutoff] -
     * used by the sync pass (NBC-432) to decide whether a rack's elevation needs re-fetching
     * without decoding every device row.
     */
    @Query("SELECT COUNT(*) FROM devices WHERE rackId = :rackId AND syncedAt >= :cutoff")
    suspend fun countChangedInRack(rackId: Int, cutoff: Long): Int
}
