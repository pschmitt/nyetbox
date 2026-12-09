package dev.pschmitt.nyetbox.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** See [NetBoxObjectEntity.frontImageUrl] - a thumbnail-only projection, no `json` column. */
data class ObjectThumbnail(val id: Int, val frontImageUrl: String)

/**
 * A row's `json` plus its relation column - see [NetBoxObjectDao.observeInterfaceIpAddressRows].
 */
data class RelatedJsonRow(val id: Int, val relatedObjectId: Int?, val json: String)

/** One page entry of [NetBoxObjectDao.mediaCandidatePage]: the SQLite rowid is the page cursor. */
data class MediaCandidateRow(val rowId: Long, val json: String)

/** One endpoint's change fingerprint, see [NetBoxObjectDao.observeFingerprints]. */
data class ObjectFingerprintRow(val endpointPath: String, val rowCount: Int, val maxSyncedAt: Long)

data class ObjectStamp(val id: Int, val syncedAt: Long)

data class ObjectLastUpdated(val id: Int, val lastUpdated: String?)

@Dao
interface NetBoxObjectDao {
    @Query(
        "SELECT id, frontImageUrl FROM netbox_objects WHERE endpointPath = :endpointPath AND frontImageUrl IS NOT NULL"
    )
    fun observeThumbnails(endpointPath: String): Flow<List<ObjectThumbnail>>

    @Query(
        "SELECT * FROM netbox_objects WHERE endpointPath = :endpointPath ORDER BY display COLLATE NOCASE"
    )
    fun observeAll(endpointPath: String): Flow<List<NetBoxObjectEntity>>

    @Query(
        """
        SELECT * FROM netbox_objects
        WHERE endpointPath = :endpointPath AND display LIKE '%' || :query || '%'
        ORDER BY display COLLATE NOCASE
        """
    )
    fun search(endpointPath: String, query: String): Flow<List<NetBoxObjectEntity>>

    @Query(
        """
        SELECT * FROM netbox_objects
        WHERE endpointPath = :endpointPath
          AND (
              display LIKE '%' || :query || '%'
              OR secondaryLine LIKE '%' || :query || '%'
              OR json LIKE '%' || :query || '%'
          )
        ORDER BY display COLLATE NOCASE
        LIMIT :limit
        """
    )
    fun searchAllInEndpoint(
        endpointPath: String,
        query: String,
        limit: Int,
    ): Flow<List<NetBoxObjectEntity>>

    /**
     * Rows whose precomputed [NetBoxObjectEntity.relatedObjectId] matches - a real indexed lookup
     * instead of [observeAll]'s full-endpoint scan. Strict (NBC-483): rows without a precomputed
     * relation are not returned. Every write path goes through the shared precompute rule and the
     * schema 20 -> 21 migration backfilled legacy rows, so `NULL` really means "no parent" (for
     * example a rackless device) rather than "not computed yet"; the old `OR relatedObjectId IS
     * NULL` branch made a rack screen load every rackless device in the install.
     */
    @Query(
        """
        SELECT * FROM netbox_objects
        WHERE endpointPath = :endpointPath AND relatedObjectId = :relatedObjectId
        ORDER BY display COLLATE NOCASE
        """
    )
    fun observeByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): Flow<List<NetBoxObjectEntity>>

    /** Suspend twin of [observeByRelatedObjectId] for one-shot reads (e.g. a sync pass). */
    @Query(
        """
        SELECT * FROM netbox_objects
        WHERE endpointPath = :endpointPath AND relatedObjectId = :relatedObjectId
        ORDER BY display COLLATE NOCASE
        """
    )
    suspend fun getByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): List<NetBoxObjectEntity>

    /**
     * IP addresses assigned to any interface of [deviceId] (NBC-477): the interface ids come from
     * the indexed `(interfaces, relatedObjectId = device)` lookup and the addresses from the
     * indexed `(ip-addresses, relatedObjectId IN interfaces)` lookup, all inside SQLite - no
     * full-endpoint scan, no decode of unrelated addresses, no bind-variable limit.
     */
    @Query(
        """
        SELECT ip.id AS id, ip.relatedObjectId AS relatedObjectId, ip.json AS json
        FROM netbox_objects ip
        WHERE ip.endpointPath = :ipEndpointPath
          AND ip.relatedObjectId IN (
              SELECT i.id FROM netbox_objects i
              WHERE i.endpointPath = :interfaceEndpointPath AND i.relatedObjectId = :deviceId
          )
        """
    )
    fun observeInterfaceIpAddressRows(
        ipEndpointPath: String,
        interfaceEndpointPath: String,
        deviceId: Int,
    ): Flow<List<RelatedJsonRow>>

    /**
     * Cheap per-endpoint change fingerprint (NBC-482): a row count plus the newest `syncedAt`,
     * answered without reading the `json` column, so a consumer can skip decoding everything when
     * nothing changed.
     */
    @Query(
        """
        SELECT endpointPath, COUNT(*) AS rowCount, MAX(syncedAt) AS maxSyncedAt
        FROM netbox_objects GROUP BY endpointPath
        """
    )
    fun observeFingerprints(): Flow<List<ObjectFingerprintRow>>

    /** `(id, syncedAt)` of every row of one endpoint, without the `json` column (NBC-482). */
    @Query("SELECT id, syncedAt FROM netbox_objects WHERE endpointPath = :endpointPath")
    suspend fun stamps(endpointPath: String): List<ObjectStamp>

    /** Loads specific rows of one endpoint; callers chunk [ids] to stay under bind limits. */
    @Query("SELECT * FROM netbox_objects WHERE endpointPath = :endpointPath AND id IN (:ids)")
    suspend fun getByIds(endpointPath: String, ids: List<Int>): List<NetBoxObjectEntity>

    /** Existing `last_updated` of the given rows, to skip no-op upserts (NBC-482). */
    @Query(
        "SELECT id, lastUpdated FROM netbox_objects WHERE endpointPath = :endpointPath AND id IN (:ids)"
    )
    suspend fun lastUpdatedFor(endpointPath: String, ids: List<Int>): List<ObjectLastUpdated>

    /**
     * Pages rows whose JSON mentions a `/media/` URL (NBC-481) by SQLite rowid: a cheap `LIKE`
     * pre-filter so the sync pass only decodes rows that can carry an attachment, with a bounded
     * memory footprint per page.
     */
    @Query(
        """
        SELECT rowid AS rowId, json FROM netbox_objects
        WHERE rowid > :afterRowId AND json LIKE '%/media/%'
        ORDER BY rowid LIMIT :limit
        """
    )
    suspend fun mediaCandidatePage(afterRowId: Long, limit: Int): List<MediaCandidateRow>

    @Query("SELECT * FROM netbox_objects WHERE endpointPath = :endpointPath AND id = :id")
    fun observeById(endpointPath: String, id: Int): Flow<NetBoxObjectEntity?>

    @Query("SELECT * FROM netbox_objects ORDER BY endpointPath, display COLLATE NOCASE")
    fun observeAllObjects(): Flow<List<NetBoxObjectEntity>>

    /**
     * Just the distinct endpoint paths currently cached - used by
     * [dev.pschmitt.nyetbox.data.repository.GlobalSearchRepository] to fan its whole-cache index
     * out into one bounded per-endpoint [observeAll] query each, instead of a single `SELECT *`
     * across every row of every endpoint. That single-cursor query used to hand Room's generated
     * code a CursorWindow spanning the entire table (every endpoint's full raw `json` payload at
     * once), which on a memory-constrained device (Pixel 5, 256MB heap) could fail to fully page in
     * under memory pressure and throw `IllegalStateException: Couldn't read row N, col 0 from
     * CursorWindow` well past the point where the window ran out of room.
     */
    @Query("SELECT DISTINCT endpointPath FROM netbox_objects")
    fun observeAllEndpointPaths(): Flow<List<String>>

    @Query("SELECT * FROM netbox_objects WHERE endpointPath = :endpointPath AND id = :id")
    suspend fun getById(endpointPath: String, id: Int): NetBoxObjectEntity?

    @Query(
        "SELECT * FROM netbox_objects WHERE endpointPath = :endpointPath ORDER BY display COLLATE NOCASE"
    )
    suspend fun getAll(endpointPath: String): List<NetBoxObjectEntity>

    /**
     * Cross-endpoint search (NBC-13's global search) - unlike [search], not scoped to one model,
     * since the whole point is finding a match regardless of which endpoint it's cached under.
     */
    @Query(
        """
        SELECT * FROM netbox_objects
        WHERE display LIKE '%' || :query || '%'
           OR secondaryLine LIKE '%' || :query || '%'
           OR json LIKE '%' || :query || '%'
        ORDER BY display COLLATE NOCASE
        LIMIT :limit
        """
    )
    fun searchAll(query: String, limit: Int): Flow<List<NetBoxObjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(objects: List<NetBoxObjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(obj: NetBoxObjectEntity)

    @Query("DELETE FROM netbox_objects WHERE endpointPath = :endpointPath AND id = :id")
    suspend fun delete(endpointPath: String, id: Int)

    @Query("SELECT COUNT(*) FROM netbox_objects WHERE endpointPath = :endpointPath")
    suspend fun count(endpointPath: String): Int

    @Query("SELECT COUNT(*) FROM netbox_objects") suspend fun countAll(): Int

    @Query("SELECT * FROM netbox_objects") suspend fun getAll(): List<NetBoxObjectEntity>

    /**
     * Removes rows for this endpoint not touched by the full sync pass that started at [cutoff] -
     * i.e. objects the server no longer has. Only call this after a full (unfiltered) sync of this
     * endpoint has just completed successfully and fetched everything the server reported; every
     * row it touched was re-stamped with a fresh syncedAt, so anything older is stale.
     *
     * Rows with a local outbox entry (queued create/edit/delete, conflict, rejected) are never
     * pruned (NBC-458): a queued create's negative-id placeholder is not on the server yet.
     */
    @Query(
        """
        DELETE FROM netbox_objects
        WHERE endpointPath = :endpointPath AND syncedAt < :cutoff
          AND NOT EXISTS (
              SELECT 1 FROM pending_edits p
              WHERE p.endpointPath = netbox_objects.endpointPath AND p.id = netbox_objects.id
          )
        """
    )
    suspend fun pruneStale(endpointPath: String, cutoff: Long)

    /** Ids with an outbox row for this endpoint - server data must never overwrite these. */
    @Query("SELECT id FROM pending_edits WHERE endpointPath = :endpointPath")
    suspend fun pendingIds(endpointPath: String): List<Int>

    /**
     * Like [upsertAll], but skips every (endpoint, id) that has a local outbox row (NBC-458), so a
     * sync, targeted refresh or search result can neither clobber a pending local edit nor
     * resurrect an object whose DELETE is still queued. Runs in one transaction so the check and
     * the write cannot interleave with a concurrent queueing.
     */
    @Transaction
    suspend fun upsertAllRespectingPending(objects: List<NetBoxObjectEntity>) {
        if (objects.isEmpty()) return
        val pending = HashSet<Pair<String, Int>>()
        objects
            .map { it.endpointPath }
            .distinct()
            .forEach { endpoint -> pendingIds(endpoint).forEach { pending += endpoint to it } }
        val writable = objects.filterNot { (it.endpointPath to it.id) in pending }
        if (writable.isNotEmpty()) upsertAll(writable)
    }

    /** Single-object twin of [upsertAllRespectingPending]; returns whether the row was written. */
    @Transaction
    suspend fun upsertRespectingPending(obj: NetBoxObjectEntity): Boolean {
        if (obj.id in pendingIds(obj.endpointPath)) return false
        upsert(obj)
        return true
    }
}
