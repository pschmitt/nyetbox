package dev.pschmitt.nyetbox.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingEditDao {
    @Query("SELECT * FROM pending_edits WHERE state = 'conflict' ORDER BY createdAt")
    fun observeConflicts(): Flow<List<PendingEditEntity>>

    @Query("SELECT COUNT(*) FROM pending_edits WHERE state = 'conflict'")
    fun observeConflictCount(): Flow<Int>

    @Query(
        "SELECT * FROM pending_edits WHERE state IN ('queued', 'create_queued', 'delete_queued') ORDER BY createdAt"
    )
    fun observeQueuedMutations(): Flow<List<PendingEditEntity>>

    /** Queued mutations plus the ones the server rejected (NBC-459), for the pending-changes UI. */
    @Query(
        "SELECT * FROM pending_edits WHERE state IN ('queued', 'create_queued', 'delete_queued', 'rejected') ORDER BY createdAt"
    )
    fun observeQueuedAndRejected(): Flow<List<PendingEditEntity>>

    @Query("SELECT COUNT(*) FROM pending_edits WHERE state = 'rejected'")
    fun observeRejectedCount(): Flow<Int>

    @Query(
        "SELECT COUNT(*) FROM pending_edits WHERE state IN ('queued', 'create_queued', 'delete_queued')"
    )
    fun observeQueuedMutationCount(): Flow<Int>

    /** Queued, still-retryable mutations only: a [PendingEditEntity.REJECTED] row is excluded. */
    @Query(
        "SELECT * FROM pending_edits WHERE state IN ('queued', 'create_queued', 'delete_queued') ORDER BY createdAt"
    )
    suspend fun getQueuedMutations(): List<PendingEditEntity>

    @Query(
        "SELECT * FROM pending_edits WHERE state IN ('queued', 'create_queued', 'delete_queued', 'rejected') ORDER BY createdAt"
    )
    suspend fun getQueuedAndRejected(): List<PendingEditEntity>

    @Query("SELECT * FROM pending_edits WHERE state = 'queued' ORDER BY createdAt")
    suspend fun getQueuedEdits(): List<PendingEditEntity>

    /** Offline creates share the durable outbox table with edits to avoid a schema migration. */
    @Query("SELECT * FROM pending_edits WHERE state = 'create_queued' ORDER BY createdAt")
    suspend fun getQueuedCreates(): List<PendingEditEntity>

    @Query("SELECT * FROM pending_edits WHERE state = 'delete_queued' ORDER BY createdAt")
    suspend fun getQueuedDeletes(): List<PendingEditEntity>

    @Query("SELECT * FROM pending_edits WHERE endpointPath = :endpointPath AND id = :id LIMIT 1")
    suspend fun get(endpointPath: String, id: Int): PendingEditEntity?

    /** Every outbox row with this id, whatever the endpoint - used to resolve local create ids. */
    @Query("SELECT * FROM pending_edits WHERE id = :id")
    suspend fun getAllWithId(id: Int): List<PendingEditEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(edit: PendingEditEntity)

    @Query("DELETE FROM pending_edits WHERE endpointPath = :endpointPath AND id = :id")
    suspend fun delete(endpointPath: String, id: Int)

    @Query("DELETE FROM pending_edits") suspend fun clear()

    // --- Cache writes that must be atomic with an outbox write (NBC-465) -------------------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCached(obj: NetBoxObjectEntity)

    @Query("DELETE FROM netbox_objects WHERE endpointPath = :endpointPath AND id = :id")
    suspend fun deleteCached(endpointPath: String, id: Int)

    /** Stores the outbox row and the locally merged cache view in one transaction. */
    @Transaction
    suspend fun putPendingAndCache(edit: PendingEditEntity, cache: NetBoxObjectEntity) {
        upsert(edit)
        upsertCached(cache)
    }

    /** Stores the outbox row and hides the object from the cache in one transaction. */
    @Transaction
    suspend fun putPendingRemoveCache(edit: PendingEditEntity) {
        upsert(edit)
        deleteCached(edit.endpointPath, edit.id)
    }

    /** Drops the outbox row and writes [cache] (a server or base snapshot) atomically. */
    @Transaction
    suspend fun dropPendingAndCache(endpointPath: String, id: Int, cache: NetBoxObjectEntity) {
        delete(endpointPath, id)
        upsertCached(cache)
    }

    /** Drops the outbox row and the cached object atomically. */
    @Transaction
    suspend fun dropPendingRemoveCache(endpointPath: String, id: Int) {
        delete(endpointPath, id)
        deleteCached(endpointPath, id)
    }

    /**
     * Finishes a queued create atomically (NBC-460/NBC-465): caches the server object, removes the
     * negative local placeholder and its outbox row, and rewrites whatever other queued rows
     * referenced the local id ([rewrittenRows]/[rewrittenCache]).
     */
    @Transaction
    suspend fun completeCreate(
        endpointPath: String,
        localId: Int,
        server: NetBoxObjectEntity,
        rewrittenRows: List<PendingEditEntity>,
        rewrittenCache: List<NetBoxObjectEntity>,
    ) {
        upsertCached(server)
        deleteCached(endpointPath, localId)
        delete(endpointPath, localId)
        rewrittenRows.forEach { upsert(it) }
        rewrittenCache.forEach { upsertCached(it) }
    }
}
