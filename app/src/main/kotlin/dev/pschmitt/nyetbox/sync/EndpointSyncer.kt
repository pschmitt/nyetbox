package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.SyncStateDao
import dev.pschmitt.nyetbox.data.db.SyncStateEntity
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.ListSyncStats
import dev.pschmitt.nyetbox.data.repository.isFilterRejection
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What refreshing one endpoint did. [canPrune] means the last fetch was a complete, unfiltered walk
 * that started at [startedAt], so older cached rows no longer exist on the server.
 */
internal data class EndpointFetch(
    val result: Result<ListSyncStats>,
    val canPrune: Boolean,
    val startedAt: Long,
)

/**
 * Whether a cache holding [cachedCount] server-side objects misses a deletion (or an object) the
 * incremental fetch could not see: the server reports a different number.
 */
internal fun needsReconciliation(serverCount: Int?, cachedCount: Int): Boolean =
    serverCount != null && serverCount != cachedCount

/**
 * Refreshes one endpoint of the cache: incrementally from its stored watermark (NBC-462), or with a
 * full walk. Shared by the sync pass ([OfflineSyncRepository]) and a list's own pull-to-refresh
 * ([ListRefresher]).
 *
 * An incremental fetch only asks for what changed, so it cannot see deletions. A caller that knows
 * the server's current object count passes it as `serverCount`: when the cache disagrees after the
 * incremental fetch, the endpoint is walked in full so the deleted rows can be pruned (NBC-502).
 */
@Singleton
class EndpointSyncer
@Inject
constructor(
    private val deviceRepository: DeviceRepository,
    private val genericObjectRepository: GenericObjectRepository,
    private val syncStateDao: SyncStateDao,
) {
    /** The typed device cache behind the device screens. */
    internal suspend fun fetchDevices(
        full: Boolean,
        server: ActiveServerToken,
        serverCount: Int? = null,
    ): EndpointFetch =
        fetch(
            key = SyncStateEntity.DEVICES_KEY,
            full = full,
            server = server,
            serverCount = serverCount,
            cachedCount = { deviceRepository.cachedServerSideCount(server) },
        ) { watermark ->
            deviceRepository.syncAllWithStats(lastUpdatedGte = watermark, server = server)
        }

    /** The generic cache of [endpointPath]. */
    internal suspend fun fetchObjects(
        endpointPath: String,
        full: Boolean,
        server: ActiveServerToken,
        serverCount: Int? = null,
    ): EndpointFetch =
        fetch(
            key = endpointPath,
            full = full,
            server = server,
            serverCount = serverCount,
            cachedCount = { genericObjectRepository.cachedServerSideCount(endpointPath, server) },
        ) { watermark ->
            genericObjectRepository.syncAllWithStats(
                endpointPath,
                filters = watermark?.let { mapOf("last_updated__gte" to it) } ?: emptyMap(),
                server = server,
            )
        }

    /**
     * Falls back to one full, unfiltered fetch when the server rejected the filter itself (HTTP
     * 400/422 - a small number of NetBox deployments/proxies may not support `last_updated__gte`);
     * a timeout or a 5xx is a real failure and is returned as such (NBC-464).
     */
    private suspend fun fetch(
        key: String,
        full: Boolean,
        server: ActiveServerToken,
        serverCount: Int?,
        cachedCount: suspend () -> Int,
        walk: suspend (watermark: String?) -> Result<ListSyncStats>,
    ): EndpointFetch {
        val states = server.dao(CacheDaos::syncStateDao, syncStateDao)
        var startedAt = System.currentTimeMillis()
        val watermark = if (full) null else states.get(key)?.watermark
        var result = walk(watermark)
        var wasFull = watermark == null
        val incomplete =
            result.exceptionOrNull()?.isFilterRejection()
                ?: needsReconciliation(serverCount, cachedCount())
        if (!wasFull && incomplete) {
            startedAt = System.currentTimeMillis()
            result = walk(null)
            wasFull = true
        }
        if (result.getOrNull()?.isComplete == true) {
            states.recordSuccess(key, watermarkFor(startedAt))
        }
        val stats = result.getOrNull()
        return EndpointFetch(
            result = result,
            canPrune = stats != null && shouldPruneAfterFetch(wasFull, stats),
            startedAt = startedAt,
        )
    }
}
