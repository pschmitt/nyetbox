package dev.pschmitt.nyetbox.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/**
 * Per-endpoint sync bookkeeping (NBC-462/NBC-463). Replaces deriving the incremental watermark from
 * `MAX(lastUpdated)` over the cache - which local edits and search results could push into the
 * future, silently hiding server changes from every later incremental pass.
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    /** The list endpoint, or [DEVICES_KEY] for the typed devices cache. */
    @PrimaryKey val endpointPath: String,
    /**
     * ISO-8601 instant for `last_updated__gte`. Written only once a pass over this endpoint
     * completed successfully, using that pass's start time minus a safety margin.
     */
    val watermark: String? = null,
    /** HTTP status of the last permanent (401/403/404) failure of this endpoint, if any. */
    val failureCode: Int? = null,
    /** When [failureCode] was recorded (epoch millis). */
    val failureAt: Long? = null,
) {
    companion object {
        const val DEVICES_KEY = "typed:devices"
    }
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE endpointPath = :endpointPath")
    suspend fun get(endpointPath: String): SyncStateEntity?

    @Query("SELECT * FROM sync_state") suspend fun getAll(): List<SyncStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(state: SyncStateEntity)

    @Query("DELETE FROM sync_state") suspend fun clear()

    /** Records a successful pass: sets the watermark and clears any permanent failure. */
    @Transaction
    suspend fun recordSuccess(endpointPath: String, watermark: String) {
        upsert(SyncStateEntity(endpointPath, watermark = watermark))
    }

    /** Records a permanent failure while keeping the existing watermark. */
    @Transaction
    suspend fun recordPermanentFailure(endpointPath: String, code: Int, at: Long) {
        val current = get(endpointPath)
        upsert(
            SyncStateEntity(
                endpointPath,
                watermark = current?.watermark,
                failureCode = code,
                failureAt = at,
            )
        )
    }
}
