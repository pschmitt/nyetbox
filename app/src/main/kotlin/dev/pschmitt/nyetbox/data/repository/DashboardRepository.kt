package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.BookmarkDao
import dev.pschmitt.nyetbox.data.db.BookmarkEntity
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.DashboardStatDao
import dev.pschmitt.nyetbox.data.db.DashboardStatEntity
import dev.pschmitt.nyetbox.data.db.NetBoxObjectDao
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.NewsItemEntity
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ObjectChangeDao
import dev.pschmitt.nyetbox.data.db.ObjectChangeEntity
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import dev.pschmitt.nyetbox.data.schema.NetBoxEndpointCatalog
import dev.pschmitt.nyetbox.data.schema.jsonInt
import dev.pschmitt.nyetbox.data.schema.jsonString
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber

/**
 * Cache-first data for the dashboard/home screen (NBC-9): NetBox's changelog, the signed-in user's
 * bookmarks, and a handful of simple object-count stat tiles. Mirrors [GenericObjectRepository]'s
 * cache-first shape (Room-backed Flow reads, refresh as a best-effort background update) rather
 * than a network-only screen. News is cached separately and fetched from the official NetBox Labs
 * RSS feed as an optional dashboard enhancement.
 */
@Singleton
class DashboardRepository
@Inject
constructor(
    private val api: GenericNetBoxApi,
    private val bookmarkDao: BookmarkDao,
    private val objectChangeDao: ObjectChangeDao,
    private val netBoxObjectDao: NetBoxObjectDao,
    private val statDao: DashboardStatDao,
    private val changeNotificationRepository: ChangeNotificationRepository,
    private val newsRepository: NewsRepository,
    private val settingsRepository: SettingsRepository,
    private val json: Json,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    fun observeBookmarks(): Flow<List<BookmarkEntity>> = bookmarkDao.observeAll()

    /** Whether (and under what bookmark id) a given object is currently bookmarked. */
    fun observeBookmark(endpointPath: String, id: Int): Flow<BookmarkEntity?> =
        bookmarkDao.observeAll().map { bookmarks ->
            bookmarks.firstOrNull { it.targetEndpointPath == endpointPath && it.targetId == id }
        }

    /**
     * Creates a bookmark for an arbitrary NetBox object and caches it immediately, so the toggle in
     * the item/device overflow menu reflects the change without waiting for the next
     * [refreshBookmarks].
     */
    suspend fun addBookmark(endpointPath: String, id: Int): Result<Unit> = runCatching {
        val objectType = MediaUploadRepository.contentTypeForEndpoint(endpointPath)
        // NetBox's Bookmark serializer requires the owning user explicitly - it is not inferred
        // from the request's auth token.
        val userId =
            settingsRepository.currentUser.value?.id
                ?: throw UserFacingException(
                    R.string.dashboard_error_no_current_user,
                    "Couldn't resolve the current NetBox user",
                )
        val body =
            JsonObject(
                mapOf(
                    "object_type" to JsonPrimitive(objectType),
                    "object_id" to JsonPrimitive(id),
                    "user" to JsonPrimitive(userId),
                )
            )
        val server = serverGuard.capture()
        val created = api.createObject("api/extras/bookmarks/", body, server.server)
        created.toBookmarkEntity(syncedAt = System.currentTimeMillis())?.let {
            dropIfClosed("cache of created bookmark") {
                server.dao(CacheDaos::bookmarkDao, bookmarkDao).upsert(it)
            }
        }
    }

    suspend fun removeBookmark(bookmarkId: Int): Result<Unit> = runCatching {
        val server = serverGuard.capture()
        api.deleteObject("api/extras/bookmarks/$bookmarkId/", server.server)
        dropIfClosed("cache of deleted bookmark") {
            server.dao(CacheDaos::bookmarkDao, bookmarkDao).delete(bookmarkId)
        }
    }

    fun observeChangelog(): Flow<List<ObjectChangeEntity>> = objectChangeDao.observeAll()

    /** Cached changes for one object; opening a detail page never needs a live changelog lookup. */
    fun observeChangelog(endpointPath: String, id: Int): Flow<List<ObjectChangeEntity>> =
        objectChangeDao.observeForTarget(endpointPath, id)

    /** The cached snapshots of [ids]; changes whose details are not cached yet are left out. */
    fun observeCachedChanges(ids: List<Int>): Flow<Map<Int, JsonObject>> =
        if (ids.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(ids.map { netBoxObjectDao.observeById(OBJECT_CHANGE_CACHE_PATH, it) }) { rows ->
                rows
                    .filterNotNull()
                    .mapNotNull { row ->
                        runCatching { json.decodeFromString(JsonObject.serializer(), row.json) }
                            .getOrNull()
                            ?.let { row.id to it }
                    }
                    .toMap()
            }
        }

    fun observeStats(): Flow<List<DashboardStatEntity>> = statDao.observeAll()

    /** Server-side object count by endpoint, for the counts fetched at or after [cutoff]. */
    suspend fun countsRefreshedSince(
        cutoff: Long,
        server: ActiveServerToken = serverGuard.capture(),
    ): Map<String, Int> =
        server
            .dao(CacheDaos::dashboardStatDao, statDao)
            .observeAll()
            .first()
            .filter { it.syncedAt >= cutoff }
            .associate { it.endpointPath to it.count }

    fun observeNews(): Flow<List<NewsItemEntity>> = newsRepository.observeLatest()

    suspend fun fetchObjectChange(id: Int): Result<JsonObject> = runCatching {
        val server = serverGuard.capture()
        val cached =
            server
                .dao(CacheDaos::netBoxObjectDao, netBoxObjectDao)
                .getById(OBJECT_CHANGE_CACHE_PATH, id)
                ?.let {
                    runCatching { json.decodeFromString(JsonObject.serializer(), it.json) }
                        .getOrNull()
                }
                ?.takeIf(JsonObject::hasChangeSnapshots)
        cached
            ?: api.getObject("$OBJECT_CHANGE_ENDPOINT$id/", server.server).also {
                dropIfClosed("cache of object change $id") {
                    cacheObjectChange(it, server)
                }
            }
    }

    /**
     * Refreshes all three widgets independently - one being unreachable (e.g. bookmarks on a
     * pre-3.5 NetBox instance) shouldn't blank out the others; the first failure encountered (if
     * any) is surfaced so the UI can still show a "sync failed" message.
     */
    suspend fun refresh(server: ActiveServerToken = serverGuard.capture()): Result<Unit> {
        val failures =
            listOfNotNull(
                refreshBookmarks(server).exceptionOrNull(),
                refreshChangelog(server).exceptionOrNull(),
                refreshStats(server).exceptionOrNull(),
            )
        newsRepository.refresh().onFailure {
            // The external feed is optional; an outage must never mark inventory sync as failed.
            Timber.w(it, "Optional NetBox news refresh failed")
        }
        return if (failures.isEmpty()) Result.success(Unit) else Result.failure(failures.first())
    }

    suspend fun refreshBookmarks(server: ActiveServerToken = serverGuard.capture()): Result<Int> =
        runCatching {
            val page =
                api.listObjects(
                    "api/extras/bookmarks/",
                    mapOf("limit" to "50", "ordering" to "-created"),
                    server.server,
                )
            val entities =
                page.results.mapNotNull {
                    it.toBookmarkEntity(syncedAt = System.currentTimeMillis())
                }
            dropIfClosed("bookmark refresh") {
                server.dao(CacheDaos::bookmarkDao, bookmarkDao).replaceAll(entities)
            }
            entities.size
        }

    suspend fun refreshChangelog(server: ActiveServerToken = serverGuard.capture()): Result<Int> =
        runCatching {
            val page =
                api.listObjects(
                    "api/core/object-changes/",
                    mapOf("limit" to "25", "ordering" to "-time"),
                    server.server,
                )
            runCatching { changeNotificationRepository.process(page.results, server) }
                .onFailure { Timber.w(it, "Couldn't process NetBox change notifications") }
            val entities =
                page.results.mapNotNull {
                    it.toObjectChangeEntity(syncedAt = System.currentTimeMillis())
                }
            dropIfClosed("changelog refresh") {
                server.dao(CacheDaos::objectChangeDao, objectChangeDao).replaceAll(entities)
            }
            cacheObjectChangeDetails(page.results, server)
            entities.size
        }

    private suspend fun cacheObjectChangeDetails(
        summaries: List<JsonObject>,
        server: ActiveServerToken,
    ) {
        val details = summaries.mapNotNull { summary ->
            val id = summary.jsonInt("id") ?: return@mapNotNull null
            val detail =
                if (summary.hasChangeSnapshots()) {
                    summary
                } else {
                    runCatching { api.getObject("$OBJECT_CHANGE_ENDPOINT$id/", server.server) }
                        .onFailure { Timber.w(it, "Couldn't cache object change %d", id) }
                        .getOrNull()
                }
            detail?.takeIf(JsonObject::hasChangeSnapshots)?.toObjectChangeCacheEntity()
        }
        dropIfClosed("cache of object change details") {
            server.dao(CacheDaos::netBoxObjectDao, netBoxObjectDao).upsertAll(details)
        }
    }

    private suspend fun cacheObjectChange(change: JsonObject, server: ActiveServerToken) {
        change.toObjectChangeCacheEntity()?.let {
            server.dao(CacheDaos::netBoxObjectDao, netBoxObjectDao).upsert(it)
        }
    }

    suspend fun refreshStats(server: ActiveServerToken = serverGuard.capture()): Result<Int> =
        runCatching {
            val entities = STAT_ENDPOINTS.mapNotNull { endpointPath ->
                runCatching {
                        api.listObjects(endpointPath, mapOf("limit" to "1"), server.server).count
                    }
                    // A stopped sync is not a stat that failed to load: let it propagate (NBC-465).
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
                    ?.let { count ->
                        DashboardStatEntity(
                            endpointPath,
                            endpointPath,
                            count,
                            System.currentTimeMillis(),
                        )
                    }
            }
            dropIfClosed("dashboard stats refresh") {
                server.dao(CacheDaos::dashboardStatDao, statDao).upsertAll(entities)
            }
            entities.size
        }

    private fun JsonObject.toObjectChangeCacheEntity(): NetBoxObjectEntity? {
        val id = jsonInt("id") ?: return null
        val objectRepr = jsonString("object_repr") ?: "#$id"
        val actionLabel = (this["action"] as? JsonObject)?.jsonString("label")
        return NetBoxObjectEntity(
            endpointPath = OBJECT_CHANGE_CACHE_PATH,
            id = id,
            display = objectRepr,
            secondaryLine = actionLabel,
            json = json.encodeToString(JsonObject.serializer(), this),
            syncedAt = System.currentTimeMillis(),
        )
    }

    private companion object {
        const val OBJECT_CHANGE_ENDPOINT = "api/core/object-changes/"
        // Keep these records separate from the generic directory cache. A directory sync may see
        // the same endpoint as a normal object type and must not overwrite a full detail snapshot
        // with the list serializer's summary-only representation.
        const val OBJECT_CHANGE_CACHE_PATH = "__cache/object-changes/"

        // Kept small and cheap (`?limit=1`, only `count` is read, no full sync) - every entry in
        // the shared core-model registry, not an exhaustive sweep of NetBox's data model. Which of
        // these actually show on the dashboard (and in what order) is a user choice - see
        // SettingsRepository.statsOrder/hiddenStats and DashboardOrdering.orderedStats - so all of
        // them need a cached count ready to show the moment a user opts one in, not just the four
        // that used to be hardcoded as the only choices.
        val STAT_ENDPOINTS = NetBoxEndpointCatalog.coreModels.map { it.endpointPath }
    }
}

private fun JsonObject.hasChangeSnapshots(): Boolean =
    containsKey("prechange_data") || containsKey("postchange_data")
