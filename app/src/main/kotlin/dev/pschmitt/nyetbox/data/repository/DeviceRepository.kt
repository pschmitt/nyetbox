package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.ConnectedDeviceRow
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.db.DeviceLookup
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.HttpException
import timber.log.Timber

/**
 * Cache-first: reads always come from Room; [syncAll]/[refreshDevice] pull from the API and upsert.
 */
@Singleton
class DeviceRepository
@Inject
constructor(
    private val api: NetBoxApi,
    private val dao: DeviceDao,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {

    /**
     * Understands the same `key:value` structured filter syntax as NBC-13's Global Search
     * (`parseGlobalSearchQuery`) - e.g. `status:active site:hq router` narrows to devices whose
     * `status` field contains "active" and whose `site` field contains "hq", plus free-text
     * "router" against the existing [DeviceDao.search] columns. The `type:`/`tpe:`
     * collection-scoping token is a no-op here (excluded from
     * [dev.pschmitt.nyetbox.data.repository.ParsedGlobalSearchQuery.objectFilters] already) - this
     * list is already scoped to devices, so there is nothing left for it to select. Free text still
     * goes through Room's `LIKE` query (cheap, indexed columns); structured filters are applied
     * in-memory afterwards since they need field-scoped matching `LIKE` can't express.
     */
    fun observeDevices(query: String): Flow<List<DeviceEntity>> {
        val parsed = parseGlobalSearchQuery(query)
        val base = if (parsed.freeText.isBlank()) dao.observeAll() else dao.search(parsed.freeText)
        if (parsed.objectFilters.isEmpty()) return base
        return base.map { devices ->
            devices.filter { it.createSearchFields().matchesFilters(parsed.objectFilters) }
        }
    }

    fun observeDevice(id: Int): Flow<DeviceEntity?> = dao.observeById(id)

    /** See [DeviceLookup] - backs dashboard/search list-row thumbnail, asset tag, and status. */
    fun observeDeviceLookup(): Flow<List<DeviceLookup>> = dao.observeLookup()

    /** The devices NetBox lists as offline, for the drawings that mark them. */
    fun observeOfflineDeviceIds(): Flow<Set<Int>> =
        dao.observeLookup().map { devices ->
            devices
                .filter { it.statusLabel.equals("offline", ignoreCase = true) }
                .mapTo(mutableSetOf()) { it.id }
        }

    fun observeDevicesInRack(rackId: Int): Flow<List<DeviceEntity>> = dao.observeInRack(rackId)

    /** The cached device, or a live one if this phone has not seen it yet. */
    suspend fun getDevice(id: Int): DeviceEntity? =
        dao.getById(id)
            ?: run {
                refreshDevice(id)
                dao.getById(id)
            }

    /** Narrow rows of the devices named [names] only, see [DeviceDao.observeByNames]. */
    fun observeConnectedDevices(names: Collection<String>): Flow<List<ConnectedDeviceRow>> {
        val limited = names.filter { it.isNotBlank() }.distinct().take(MAX_NAME_LOOKUP)
        if (limited.isEmpty()) return flowOf(emptyList())
        return dao.observeByNames(limited, limited.map { it.lowercase() })
    }

    /** Pending local changes are never overwritten (NBC-458); a 404 drops the cached row. */
    suspend fun refreshDevice(id: Int): Result<DeviceEntity> {
        val server = serverGuard.capture()
        val target = server.dao(CacheDaos::deviceDao, dao)
        return try {
            val entity = api.getDevice(id, server = server.server).toEntity()
            Result.success(
                dropIfClosed("refresh of device $id") {
                    if (target.upsertRespectingPending(entity)) entity
                    else target.getById(id) ?: entity
                } ?: entity
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error is HttpException && error.code() == 404) {
                dropIfClosed("removal of deleted device $id") {
                    if (id !in target.pendingDeviceIds()) target.deleteById(id)
                }
            }
            Result.failure(error)
        }
    }

    /** Stores a device some other request already returned; pending local changes win. */
    suspend fun cacheFetchedDevice(
        device: DeviceDto,
        server: ActiveServerToken = serverGuard.capture(),
    ) {
        dropIfClosed("cache of device ${device.id}") {
            server.dao(CacheDaos::deviceDao, dao).upsertRespectingPending(device.toEntity())
        }
    }

    /**
     * Resolves a scanner asset-tag payload from Room first, then performs a narrow best-effort API
     * search.
     */
    suspend fun findByAssetTag(assetTag: String): DeviceEntity? {
        val trimmed = assetTag.trim()
        val withoutPrefix = trimmed.removePrefix("#")
        dao.getByAssetTag(trimmed, withoutPrefix)?.let {
            return it
        }
        val server = serverGuard.capture()
        return runCatching {
                api.listDevices(limit = 50, search = withoutPrefix, server = server.server)
                    .results
                    .firstOrNull { normalizeAssetTag(it.assetTag) == normalizeAssetTag(trimmed) }
                    ?.toEntity()
                    ?.also {
                        dropIfClosed("asset tag lookup of device") {
                            server.dao(CacheDaos::deviceDao, dao).upsert(it)
                        }
                    }
            }
            .getOrNull()
    }

    /**
     * The devices a scanned [code] stands for: the one with this asset tag, else every device with
     * this serial number. Several share a serial number at times, and it is not for this class to
     * pick one. Asks NetBox only if the cache has nothing and [live] allows it.
     */
    suspend fun findByCode(code: String, live: Boolean): List<DeviceEntity> {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return emptyList()
        val withoutPrefix = trimmed.removePrefix("#")
        dao.getByAssetTag(trimmed, withoutPrefix)?.let {
            return listOf(it)
        }
        val cached = dao.getBySerial(trimmed)
        if (cached.isNotEmpty() || !live) return cached
        val server = serverGuard.capture()
        // Never let a slow server hang the scanner.
        val results =
            withTimeoutOrNull(LIVE_LOOKUP_TIMEOUT_MS) {
                try {
                    api.listDevices(limit = 50, search = withoutPrefix, server = server.server)
                        .results
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.w(error, "Lookup of a scanned code failed")
                    null
                }
            }
        val matches =
            results
                .orEmpty()
                .filter { normalizeAssetTag(it.assetTag) == normalizeAssetTag(trimmed) }
                .take(1)
                .ifEmpty {
                    results.orEmpty().filter {
                        it.serial.orEmpty().trim().equals(trimmed, ignoreCase = true)
                    }
                }
        matches.forEach { cacheFetchedDevice(it, server) }
        return matches.map { it.toEntity() }
    }

    /**
     * Full (or, with [lastUpdatedGte], incremental) paginated sync of every device NetBox knows
     * about.
     */
    suspend fun syncAll(pageSize: Int = 200, lastUpdatedGte: String? = null): Result<Int> =
        syncAllWithStats(pageSize, lastUpdatedGte).map { it.upserted }

    /** See [GenericObjectRepository.syncAllWithStats] - same paging and completeness contract. */
    suspend fun syncAllWithStats(
        pageSize: Int = 200,
        lastUpdatedGte: String? = null,
        server: ActiveServerToken = serverGuard.capture(),
    ): Result<ListSyncStats> = runCatching {
        val target = server.dao(CacheDaos::deviceDao, dao)
        var offset = 0
        var total = 0
        var reported = 0
        while (true) {
            val page =
                fetchPageWithRetry(pageSize) { limit ->
                    api.listDevices(
                        limit = limit,
                        offset = offset,
                        lastUpdatedGte = lastUpdatedGte,
                        server = server.server,
                    )
                }
            reported = page.count
            if (page.results.isEmpty()) break
            // A closed database aborts the walk: the sync's server is gone.
            target.upsertAllRespectingPending(page.results.map { it.toEntity() })
            total += page.results.size
            // Advance by what the server actually returned, not by the requested page size.
            offset += page.results.size
            if (page.next == null) break
        }
        Timber.i("Synced %d devices", total)
        ListSyncStats(upserted = total, fetched = total, reportedCount = reported)
    }

    /** See [dev.pschmitt.nyetbox.data.db.NetBoxObjectDao.pruneStale]. */
    suspend fun pruneStale(cutoff: Long, server: ActiveServerToken = serverGuard.capture()) {
        // NBC-497: a sync pass prunes the database its fetch ran against, never whichever one is
        // active by the time it gets here.
        server.dao(CacheDaos::deviceDao, dao).pruneStale(cutoff)
    }

    suspend fun cachedDeviceCount(): Int = dao.count()

    /** See [GenericObjectRepository.cachedServerSideCount]. */
    suspend fun cachedServerSideCount(server: ActiveServerToken = serverGuard.capture()): Int {
        val target = server.dao(CacheDaos::deviceDao, dao)
        val ids = target.getAll().mapTo(HashSet()) { it.id }
        ids += target.pendingDeviceIds()
        return ids.count { it > 0 }
    }

    fun observeCount(): Flow<Int> = dao.observeCount()

    suspend fun cachedDevices(
        server: ActiveServerToken = serverGuard.capture()
    ): List<DeviceEntity> = server.dao(CacheDaos::deviceDao, dao).getAll()

    suspend fun removeCachedDevice(id: Int) {
        dao.deleteById(id)
    }

    /** See [dev.pschmitt.nyetbox.data.db.DeviceDao.countChangedInRack]. */
    suspend fun countChangedInRack(
        rackId: Int,
        cutoff: Long,
        server: ActiveServerToken = serverGuard.capture(),
    ): Int = server.dao(CacheDaos::deviceDao, dao).countChangedInRack(rackId, cutoff)
}

internal fun DeviceDto.toEntity(): DeviceEntity =
    DeviceEntity(
        id = id,
        name = name ?: display ?: "Device $id",
        url = url ?: "",
        statusValue = status?.value,
        statusLabel = status?.label,
        siteName = site?.display ?: site?.name,
        siteId = site?.id,
        rackName = rack?.display ?: rack?.name,
        rackId = rack?.id,
        position = position,
        roleName = effectiveRole?.display ?: effectiveRole?.name,
        manufacturerName = deviceType?.manufacturer?.name,
        deviceTypeModel = deviceType?.model,
        deviceTypeId = deviceType?.id,
        serial = serial,
        assetTag = assetTag,
        primaryIp = primaryIp?.address ?: primaryIp?.display,
        comments = comments,
        lastUpdated = lastUpdated,
        syncedAt = System.currentTimeMillis(),
        customFieldsJson = customFields?.toString(),
        primaryIpId = primaryIp?.id,
    )

private const val MAX_NAME_LOOKUP = 900

private const val LIVE_LOOKUP_TIMEOUT_MS = 3_000L

private fun normalizeAssetTag(value: String?): String =
    value.orEmpty().trim().removePrefix("#").lowercase()
