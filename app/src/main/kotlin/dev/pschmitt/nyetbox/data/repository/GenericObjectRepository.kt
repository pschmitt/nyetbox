package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.DEVICE_SCOPED_ENDPOINTS
import dev.pschmitt.nyetbox.data.db.NetBoxObjectDao
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.db.RelatedJsonRow
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import dev.pschmitt.nyetbox.data.db.precomputedRelatedObjectId
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.data.schema.frontImageUrl
import dev.pschmitt.nyetbox.data.schema.jsonInt
import dev.pschmitt.nyetbox.data.schema.jsonString
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException
import timber.log.Timber

private const val CONTENT_TYPES_ENDPOINT_PATH = "api/contenttypes/content-types/"
private val JSON_FORM_KEYS = setOf("default", "related_object_filter")
private const val MEDIA_SCAN_PAGE_SIZE = 200
private const val SQL_ID_CHUNK = 500

/**
 * A live search hit is only worth writing when the cache has no copy yet, or the copy's
 * `last_updated` differs from (or cannot be compared to) the hit's.
 */
internal fun shouldCacheSearchResult(
    existingLastUpdated: Map<Int, String?>,
    candidate: NetBoxObjectEntity,
): Boolean {
    if (candidate.id !in existingLastUpdated) return true
    val cached = existingLastUpdated[candidate.id]
    return cached == null || candidate.lastUpdated == null || cached != candidate.lastUpdated
}

/**
 * The relation key [observeObjects] callers must pass for [precomputedRelatedObjectId] to have
 * computed the right value at sync time - anything else (e.g. the related-items bottom sheet's
 * arbitrary `_count`-field relations) still falls back to a full in-memory scan, unchanged.
 */
private fun precomputedRelationKeyFor(endpointPath: String): String? =
    when {
        endpointPath in DEVICE_SCOPED_ENDPOINTS -> "device"
        endpointPath == NetBoxRef.DEVICES_ENDPOINT_PATH -> "rack"
        endpointPath == JOURNAL_ENTRY_ENDPOINT_PATH -> "assigned_object_id"
        else -> null
    }

private val NATURAL_SORT_CHUNK = Regex("\\d+|\\D+")

/**
 * Splits into alternating digit/non-digit chunks and compares digit chunks numerically, so
 * "Gi1/0/2" sorts before "Gi1/0/10" instead of after it - matching NetBox's own
 * `naturalize_interface()` ordering instead of a plain lexicographic string sort.
 */
internal fun naturalCompare(a: String, b: String): Int {
    val chunksA = NATURAL_SORT_CHUNK.findAll(a).map { it.value }.iterator()
    val chunksB = NATURAL_SORT_CHUNK.findAll(b).map { it.value }.iterator()
    while (chunksA.hasNext() && chunksB.hasNext()) {
        val x = chunksA.next()
        val y = chunksB.next()
        val cmp =
            x.toLongOrNull()?.let { xNum -> y.toLongOrNull()?.let { yNum -> xNum.compareTo(yNum) } }
                ?: x.compareTo(y, ignoreCase = true)
        if (cmp != 0) return cmp
    }
    return chunksA.hasNext().compareTo(chunksB.hasNext())
}

private val naturalDisplayComparator =
    Comparator<NetBoxObjectEntity> { a, b -> naturalCompare(a.display, b.display) }

/** Cache-first list/detail access for any NetBox object type, keyed by its endpoint path. */
data class CreateChoice(
    val value: String,
    val label: String,
    val frontImageUrl: String? = null,
    val rearImageUrl: String? = null,
    val searchFields: Map<String, String> = emptyMap(),
)

data class CreateFieldDefinition(
    val key: String,
    val label: String,
    val type: String,
    val required: Boolean,
    val defaultValue: JsonElement?,
    val choices: List<CreateChoice>,
    val referenceEndpointPath: String?,
    val customFieldName: String? = null,
    val markdown: Boolean = false,
    val multiple: Boolean = false,
    val helpText: String? = null,
)

/** See [GenericObjectRepository.syncAllAndFetchChildren]. */
data class SyncedChildren(
    val fresh: List<NetBoxObjectEntity>,
    /** Deleted or moved on the server, or shadowed by a pending local change. */
    val unconfirmedIds: List<Int>,
)

@Singleton
class GenericObjectRepository
@Inject
constructor(
    private val api: GenericNetBoxApi,
    private val dao: NetBoxObjectDao,
    private val json: Json,
    private val syncIssueReporter: SyncIssueReporter,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {

    /**
     * Understands the same `key:value` structured filter syntax as NBC-13's Global Search
     * (`parseGlobalSearchQuery`) - e.g. `status:active site:hq` narrows to objects whose `status`
     * field contains "active" and whose `site` field contains "hq", plus free-text against the
     * existing [NetBoxObjectDao.search] `display` match. The `type:`/`tpe:` collection-scoping
     * token is a no-op here (excluded from `ParsedGlobalSearchQuery.objectFilters` already) - this
     * list is already scoped to one endpoint, so there is nothing left for it to select. Free text
     * still goes through Room's `LIKE` query; structured filters are applied in-memory afterwards
     * by decoding each row's cached `json` and reusing [createChoiceSearchFields] - the same
     * field-flattening Global Search uses for arbitrary NetBox objects - since `LIKE` can't express
     * field-scoped matching. This is a separate concern from [filterKey]/[filterValue], the
     * route-level single fixed relation filter (`Route.GenericList`) applied last, unchanged.
     */
    fun observeObjects(
        endpointPath: String,
        query: String,
        filterKey: String? = null,
        filterValue: Int? = null,
    ): Flow<List<NetBoxObjectEntity>> {
        val parsed = parseGlobalSearchQuery(query)
        val source =
            when {
                parsed.freeText.isNotBlank() -> dao.search(endpointPath, parsed.freeText)
                filterValue != null && precomputedRelationKeyFor(endpointPath) == filterKey ->
                    dao.observeByRelatedObjectId(endpointPath, filterValue)
                else -> dao.observeAll(endpointPath)
            }.map { objects -> objects.sortedWith(naturalDisplayComparator) }
        val filtered =
            if (parsed.objectFilters.isEmpty()) source
            else
                source.map { objects ->
                    objects.filter { it.matchesSearchFilters(json, parsed.objectFilters) }
                }
        if (filterKey == null || filterValue == null) return filtered
        return filtered.map { objects ->
            objects.filter { it.matchesRelation(json, filterKey, filterValue) }
        }
    }

    fun observeObject(endpointPath: String, id: Int): Flow<NetBoxObjectEntity?> =
        dao.observeById(endpointPath, id)

    fun observeAllObjects(): Flow<List<NetBoxObjectEntity>> = dao.observeAllObjects()

    /**
     * Bounded, endpoint-scoped choices for
     * [dev.pschmitt.nyetbox.ui.settings.ActionTargetPickerDialog] (NBC-421) - unlike
     * [observeAllObjects], never loads more than [limit] rows or more than one endpoint's worth of
     * cached objects, since the picker always has a concrete endpoint selected before it shows any
     * instances.
     */
    fun observeObjectChoices(
        endpointPath: String,
        query: String,
        limit: Int = 50,
    ): Flow<List<NetBoxObjectEntity>> = dao.searchAllInEndpoint(endpointPath, query, limit)

    /**
     * `id -> frontImageUrl` for one endpoint's precomputed thumbnails (NBC-422) - a narrow
     * projection query, no `json` column transfer and no in-memory decode/sort.
     */
    fun observeThumbnails(endpointPath: String): Flow<Map<Int, String>> =
        dao.observeThumbnails(endpointPath).map { rows ->
            rows.associate { it.id to it.frontImageUrl }
        }

    /**
     * Refreshes one object from the server. A pending local change (queued edit/create/delete,
     * conflict or rejection) is never overwritten by the server copy (NBC-458); a 404 removes the
     * cached row unless it has a pending change (NBC-465).
     */
    suspend fun refreshObject(endpointPath: String, id: Int): Result<NetBoxObjectEntity> {
        val server = serverGuard.capture()
        val target = server.dao(CacheDaos::netBoxObjectDao, dao)
        return try {
            val entity =
                api.getObject("$endpointPath$id/", server = server.server).toEntity(endpointPath)
            Result.success(
                dropIfClosed("refresh of $endpointPath$id") {
                    if (target.upsertRespectingPending(entity)) entity
                    else target.getById(endpointPath, id) ?: entity
                } ?: entity
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error is HttpException && error.code() == 404) {
                dropIfClosed("removal of deleted $endpointPath$id") {
                    if (id !in target.pendingIds(endpointPath)) target.delete(endpointPath, id)
                }
            }
            Result.failure(error)
        }
    }

    suspend fun syncAll(
        endpointPath: String,
        pageSize: Int = 200,
        filters: Map<String, String> = emptyMap(),
    ): Result<Int> = syncAllWithStats(endpointPath, pageSize, filters).map { it.upserted }

    /**
     * Walks [endpointPath] page by page and upserts everything (NBC-457). The offset advances by
     * the number of rows the server actually returned, not by the requested [pageSize]: a server
     * that caps `limit` lower than requested would otherwise skip rows between pages. The returned
     * [ListSyncStats] lets the caller tell a complete walk from a partial one.
     */
    suspend fun syncAllWithStats(
        endpointPath: String,
        pageSize: Int = 200,
        filters: Map<String, String> = emptyMap(),
        server: ActiveServerToken = serverGuard.capture(),
    ): Result<ListSyncStats> = runCatching {
        val target = server.dao(CacheDaos::netBoxObjectDao, dao)
        var offset = 0
        var upserted = 0
        var fetched = 0
        var reported = 0
        while (true) {
            val page =
                fetchPageWithRetry(pageSize) { limit ->
                    api.listObjects(
                        endpointPath,
                        buildMap {
                            put("limit", limit.toString())
                            put("offset", offset.toString())
                            putAll(filters)
                        },
                        server = server.server,
                    )
                }
            reported = page.count
            if (page.results.isEmpty()) break
            var skippedCount = 0
            val entities =
                page.results.mapNotNull { objectJson ->
                    runCatching { objectJson.toEntity(endpointPath) }
                        .onFailure { error ->
                            skippedCount++
                            Timber.w(
                                error,
                                "Skipping non-object response from %s during sync",
                                endpointPath,
                            )
                        }
                        .getOrNull()
                }
            // A collection made entirely of non-ID summaries (for example NetBox's
            // core/background-queues endpoint) is not an inventory object type and is safely
            // ignored. A partial mix is suspicious and remains visible as a sync warning.
            if (skippedCount > 0 && entities.isNotEmpty()) {
                syncIssueReporter.report(
                    UiText.of(R.string.sync_skipped_records_without_id, skippedCount, endpointPath)
                )
            }
            // A closed database aborts the walk: the sync's server is gone.
            target.upsertAllRespectingPending(entities)
            upserted += entities.size
            fetched += page.results.size
            offset += page.results.size
            if (page.next == null) break
        }
        Timber.i("Synced %d objects from %s", upserted, endpointPath)
        ListSyncStats(upserted, fetched, reported)
    }

    /**
     * Syncs [endpointPath] filtered to [filterQueryParam]=[filterValue] (a real, live-verified
     * NetBox API filter param - see
     * [TargetedSyncEngine][dev.pschmitt.nyetbox.sync.TargetedSyncEngine]), then returns the rows
     * that actually belong to that parent, for the caller to recurse into: [SyncedChildren.fresh]
     * were just written from the server's answer and need no request of their own (NBC-504);
     * [SyncedChildren.unconfirmedIds] are cached but were not in that answer. Uses the precomputed
     * [NetBoxObjectDao.getByRelatedObjectId] index when [relationKey] matches
     * [precomputedRelationKeyFor] for this endpoint (today only `rack` on devices), else falls back
     * to a full-endpoint scan - same shape [observeObjects] already uses reactively, just as a
     * one-shot suspend read over the small set [syncAll] just wrote. [matchesRelation] is always
     * re-applied on top regardless of which candidate set was used, since the precomputed column is
     * only ever a narrowing index, never the correctness authority.
     */
    suspend fun syncAllAndFetchChildren(
        endpointPath: String,
        filterQueryParam: String,
        filterValue: Int,
        relationKey: String,
    ): Result<SyncedChildren> {
        val startedAt = System.currentTimeMillis()
        return syncAll(
                endpointPath,
                filters = mapOf(filterQueryParam to filterValue.toString()),
            )
            .map {
                val candidates =
                    if (precomputedRelationKeyFor(endpointPath) == relationKey) {
                        dao.getByRelatedObjectId(endpointPath, filterValue)
                    } else {
                        dao.getAll(endpointPath)
                    }
                val (fresh, unconfirmed) =
                    candidates
                        .filter { it.matchesRelation(json, relationKey, filterValue) }
                        .partition { it.syncedAt >= startedAt }
                SyncedChildren(fresh, unconfirmed.map { it.id })
            }
    }

    /** See [NetBoxObjectDao.pruneStale]. Call only after a full sync of this endpoint succeeds. */
    suspend fun pruneStale(
        endpointPath: String,
        cutoff: Long,
        server: ActiveServerToken = serverGuard.capture(),
    ) {
        // NBC-497: pruned in the database the full fetch ran against (see the sync pass).
        server.dao(CacheDaos::netBoxObjectDao, dao).pruneStale(endpointPath, cutoff)
    }

    /** The cached name of one object, without decoding anything. */
    suspend fun cachedDisplay(endpointPath: String, id: Int): String? =
        dao.getById(endpointPath, id)?.display

    /** The name of the object a cached journal entry was written for. */
    suspend fun cachedJournalObjectName(journalEntryId: Int): String? {
        val cached = dao.getById(JOURNAL_ENTRY_ENDPOINT_PATH, journalEntryId) ?: return null
        val entry = runCatching { json.parseToJsonElement(cached.json).jsonObject }.getOrNull()
        val target = entry?.get("assigned_object") as? JsonObject
        return (target?.get("display") as? JsonPrimitive)?.contentOrNull
    }

    suspend fun cachedCount(endpointPath: String): Int = dao.count(endpointPath)

    /** How many objects [endpointPath] has on the server right now (one tiny request). */
    suspend fun fetchCount(
        endpointPath: String,
        server: ActiveServerToken = serverGuard.capture(),
    ): Result<Int> = runCatching {
        api.listObjects(endpointPath, mapOf("limit" to "1"), server = server.server).count
    }

    /**
     * How many objects of [endpointPath] the cache believes exist on the server: a queued local
     * create does not yet, an object hidden by a queued delete still does.
     */
    suspend fun cachedServerSideCount(
        endpointPath: String,
        server: ActiveServerToken = serverGuard.capture(),
    ): Int {
        val target = server.dao(CacheDaos::netBoxObjectDao, dao)
        val ids = target.stamps(endpointPath).mapTo(HashSet()) { it.id }
        ids += target.pendingIds(endpointPath)
        return ids.count { it > 0 }
    }

    suspend fun cachedObjects(
        endpointPath: String,
        server: ActiveServerToken = serverGuard.capture(),
    ): List<NetBoxObjectEntity> = server.dao(CacheDaos::netBoxObjectDao, dao).getAll(endpointPath)

    /**
     * Returns content-type choices from the cache for metadata such as custom-field `object_types`.
     * This deliberately does not query the server: an empty cache falls back to the form's
     * free-form JSON/list input, preserving offline-first behavior.
     */
    suspend fun cachedContentTypeChoices(): List<CreateChoice> =
        cachedObjects(CONTENT_TYPES_ENDPOINT_PATH)
            .mapNotNull { entity ->
                val objectJson =
                    runCatching {
                            json.decodeFromString(JsonObject.serializer(), entity.json)
                        }
                        .getOrNull() ?: return@mapNotNull null
                val appLabel = (objectJson["app_label"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val model = (objectJson["model"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (appLabel.isBlank() || model.isBlank()) return@mapNotNull null
                CreateChoice(
                    value = "$appLabel.$model",
                    label =
                        (objectJson["display"] as? JsonPrimitive)?.contentOrNull
                            ?: "$appLabel > $model",
                )
            }
            .distinctBy(CreateChoice::value)
            .sortedBy { it.label.lowercase() }

    /**
     * Every `/media/` attachment URL found in the cache (NBC-481). Paged by SQLite rowid with a
     * `LIKE '%/media/%'` pre-filter in SQL, so only rows that can carry an attachment are decoded
     * and at most [MEDIA_SCAN_PAGE_SIZE] raw JSON payloads are in memory at a time - instead of
     * loading and decoding the whole table on every sync pass. The result is the same set a full
     * scan would produce (a media URL necessarily contains the literal `/media/`), so incremental
     * passes still retry attachments that failed earlier.
     */
    suspend fun cachedMediaAttachments(
        server: ActiveServerToken = serverGuard.capture()
    ): List<OfflineAttachment> {
        val target = server.dao(CacheDaos::netBoxObjectDao, dao)
        val found = LinkedHashMap<String, OfflineAttachment>()
        var afterRowId = Long.MIN_VALUE
        while (true) {
            val page = target.mediaCandidatePage(afterRowId, MEDIA_SCAN_PAGE_SIZE)
            if (page.isEmpty()) break
            page.forEach { row ->
                runCatching { json.decodeFromString(JsonObject.serializer(), row.json) }
                    .getOrNull()
                    ?.mediaAttachments()
                    ?.forEach { found.putIfAbsent(it.url, it) }
            }
            afterRowId = page.last().rowId
            if (page.size < MEDIA_SCAN_PAGE_SIZE) break
        }
        return found.values.toList()
    }

    /**
     * Upserts arbitrary already-fetched objects (e.g. [GlobalSearchRepository]'s `?q=` hits) into
     * the same cache [observeObjects] reads from, so a live search result is also offline-findable
     * from then on - reuses the same [toEntity] mapping [syncAll] uses, not a separate path.
     *
     * Rows already cached with the same non-null `last_updated` are skipped (NBC-482): rewriting an
     * identical row only re-stamps `syncedAt`, which invalidates every observer of the table
     * (search index, lists) for nothing.
     *
     * [server] is the [ActiveServerGuard] capture taken before the request that produced [objects]
     * started; the write goes to that server's database, never to the current one (NBC-489,
     * NBC-493).
     */
    suspend fun cacheSearchResults(
        endpointPath: String,
        objects: List<JsonObject>,
        server: ActiveServerToken = serverGuard.capture(),
    ) {
        if (objects.isEmpty()) return
        val target = server.dao(CacheDaos::netBoxObjectDao, dao)
        dropIfClosed("cached search results for $endpointPath") {
            val candidates = objects.map { it.toEntity(endpointPath) }
            val existing =
                candidates
                    .map { it.id }
                    .chunked(SQL_ID_CHUNK)
                    .flatMap { target.lastUpdatedFor(endpointPath, it) }
                    .associate { it.id to it.lastUpdated }
            val changed = candidates.filter { shouldCacheSearchResult(existing, it) }
            if (changed.isNotEmpty()) target.upsertAllRespectingPending(changed)
        }
    }

    /**
     * Observes the rows whose precomputed relation column equals [relatedObjectId]: an indexed
     * lookup (see [NetBoxObjectDao.observeByRelatedObjectId]) for the endpoints [observeObjects]
     * already understands plus ip-addresses and Documents plugin documents (NBC-480/NBC-477).
     */
    fun observeRelated(endpointPath: String, relatedObjectId: Int): Flow<List<NetBoxObjectEntity>> =
        dao.observeByRelatedObjectId(endpointPath, relatedObjectId)

    /** IP addresses assigned to interfaces of [deviceId], see [NetBoxObjectDao]. */
    fun observeInterfaceIpAddressRows(deviceId: Int): Flow<List<RelatedJsonRow>> =
        dao.observeInterfaceIpAddressRows(
            NetBoxRef.IP_ADDRESSES_ENDPOINT_PATH,
            NetBoxRef.INTERFACES_ENDPOINT_PATH,
            deviceId,
        )

    /** Writes a locally merged object into the same cache used by the detail screen. */
    suspend fun cacheLocalObject(endpointPath: String, objectJson: JsonObject) {
        dao.upsert(objectJson.toEntity(endpointPath))
    }

    /** Like [cacheLocalObject], but into the database [server] was captured for (NBC-493). */
    suspend fun cacheLocalObject(
        endpointPath: String,
        objectJson: JsonObject,
        server: ActiveServerToken,
    ) {
        dropIfClosed("cache of $endpointPath object") {
            server.dao(CacheDaos::netBoxObjectDao, dao).upsert(objectJson.toEntity(endpointPath))
        }
    }

    /**
     * The cache row [cacheLocalObject] would write, for callers that persist it transactionally.
     */
    fun localEntity(endpointPath: String, objectJson: JsonObject): NetBoxObjectEntity =
        objectJson.toEntity(endpointPath)

    suspend fun removeCachedObject(endpointPath: String, id: Int) {
        dao.delete(endpointPath, id)
    }

    suspend fun createFieldDefinitions(endpointPath: String): Result<List<CreateFieldDefinition>> =
        runCatching {
            val options = api.getObjectOptions(endpointPath, serverGuard.capture().server)
            parseCreateFieldDefinitions(options)
        }

    suspend fun createObject(endpointPath: String, body: JsonObject): Result<JsonObject> =
        runCatching {
            val server = serverGuard.capture()
            api.createObject(endpointPath, body, server = server.server).also {
                cacheLocalObject(endpointPath, it, server)
            }
        }

    private fun JsonObject.toEntity(endpointPath: String): NetBoxObjectEntity {
        val id =
            jsonInt("id")
                ?: throw UserFacingException(
                    R.string.generic_error_object_has_no_id,
                    "NetBox object at $endpointPath has no id",
                    endpointPath,
                )
        val display = jsonString("display") ?: jsonString("name") ?: "#$id"
        val secondaryLine =
            (this["status"] as? JsonObject)?.jsonString("label")
                ?: jsonString("description")?.takeIf { it.isNotBlank() }
        return NetBoxObjectEntity(
            endpointPath = endpointPath,
            id = id,
            display = display,
            secondaryLine = secondaryLine,
            json = json.encodeToString(JsonObject.serializer(), this),
            syncedAt = System.currentTimeMillis(),
            lastUpdated = jsonString("last_updated"),
            relatedObjectId = precomputedRelatedObjectId(endpointPath),
            frontImageUrl =
                if (endpointPath == NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH) frontImageUrl() else null,
        )
    }
}

internal fun parseCreateFieldDefinitions(response: JsonObject): List<CreateFieldDefinition> {
    val actions = response["actions"] as? JsonObject ?: return emptyList()
    // NetBox normally exposes POST on a collection OPTIONS response. A few deployments/proxies
    // only advertise the equivalent PUT serializer, however; its writable field metadata is still
    // useful for building the form, and the eventual POST will surface any actual permission
    // restriction instead of presenting a misleading empty screen.
    val postFields = (actions["POST"] ?: actions["PUT"]) as? JsonObject ?: return emptyList()
    return postFields.mapNotNull { (key, element) ->
        val definition = element as? JsonObject ?: return@mapNotNull null
        val rawType =
            (definition["type"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val type = if (rawType == "field" && key in JSON_FORM_KEYS) "json" else rawType
        val readOnly = (definition["read_only"] as? JsonPrimitive)?.booleanOrNull ?: false
        if (
            readOnly ||
                key in setOf("id", "url", "display", "display_url", "created", "last_updated")
        ) {
            return@mapNotNull null
        }
        val label = (definition["label"] as? JsonPrimitive)?.contentOrNull ?: key
        val required = (definition["required"] as? JsonPrimitive)?.booleanOrNull ?: false
        val choices =
            (definition["choices"] as? JsonArray).orEmpty().mapNotNull { choice ->
                val obj = choice as? JsonObject ?: return@mapNotNull null
                val value =
                    (obj["value"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val choiceLabel =
                    (obj["display_name"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["display"] as? JsonPrimitive)?.contentOrNull
                        ?: value
                CreateChoice(value, choiceLabel)
            }
        CreateFieldDefinition(
            key = key,
            label = label,
            type = type,
            required = required,
            defaultValue = definition["default"]?.takeUnless { it is JsonNull },
            choices = choices,
            referenceEndpointPath = createReferenceEndpoint(key, type),
            markdown = type in setOf("longtext", "markdown"),
            multiple =
                key == "object_types" ||
                    type in
                        setOf(
                            "multiple choice",
                            "multiple_choice",
                            "multiple-choice",
                            "multiple object",
                            "multiple_object",
                            "multiobject",
                            "multiselect",
                        ),
            helpText = (definition["help_text"] as? JsonPrimitive)?.contentOrNull,
        )
    }
}

/**
 * Minimal first-class forms for the two typed workflows if a restrictive API token cannot read
 * OPTIONS.
 */
internal fun fallbackCreateFieldDefinitions(
    endpointPath: String,
    text: TextResolver,
): List<CreateFieldDefinition> =
    when (endpointPath) {
        "api/dcim/devices/" ->
            listOf(
                CreateFieldDefinition(
                    "name",
                    text.string(R.string.generic_create_name),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "device_type",
                    text.string(R.string.generic_create_device_type),
                    "nested object",
                    true,
                    null,
                    emptyList(),
                    "api/dcim/device-types/",
                ),
                CreateFieldDefinition(
                    "role",
                    text.string(R.string.generic_create_role),
                    "nested object",
                    true,
                    null,
                    emptyList(),
                    "api/dcim/device-roles/",
                ),
                CreateFieldDefinition(
                    "site",
                    text.string(R.string.generic_create_site),
                    "nested object",
                    true,
                    null,
                    emptyList(),
                    "api/dcim/sites/",
                ),
                CreateFieldDefinition(
                    "serial",
                    text.string(R.string.generic_create_serial_number),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "asset_tag",
                    text.string(R.string.generic_create_asset_tag),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "status",
                    text.string(R.string.generic_create_status),
                    "field",
                    false,
                    JsonPrimitive("active"),
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "comments",
                    text.string(R.string.generic_create_comments),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
            )
        "api/dcim/device-types/" ->
            listOf(
                CreateFieldDefinition(
                    "model",
                    text.string(R.string.generic_create_model),
                    "string",
                    true,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "manufacturer",
                    text.string(R.string.generic_create_manufacturer),
                    "nested object",
                    true,
                    null,
                    emptyList(),
                    "api/dcim/manufacturers/",
                ),
                CreateFieldDefinition(
                    "slug",
                    text.string(R.string.generic_create_slug),
                    "slug",
                    true,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "description",
                    text.string(R.string.generic_create_description),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
            )
        in DEVICE_COMPONENT_ENDPOINTS ->
            listOf(
                CreateFieldDefinition(
                    "device",
                    text.string(R.string.generic_create_device),
                    "nested object",
                    true,
                    null,
                    emptyList(),
                    "api/dcim/devices/",
                ),
                CreateFieldDefinition(
                    "name",
                    text.string(R.string.generic_create_name),
                    "string",
                    true,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "label",
                    text.string(R.string.generic_create_label),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
                CreateFieldDefinition(
                    "type",
                    text.string(R.string.generic_create_type),
                    "string",
                    false,
                    null,
                    emptyList(),
                    null,
                ),
            )
        else -> emptyList()
    }

private val DEVICE_COMPONENT_ENDPOINTS =
    setOf(
        "api/dcim/interfaces/",
        "api/dcim/front-ports/",
        "api/dcim/rear-ports/",
        "api/dcim/console-ports/",
        "api/dcim/power-ports/",
        "api/dcim/power-outlets/",
        "api/dcim/module-bays/",
        "api/dcim/device-bays/",
        "api/dcim/inventory-items/",
    )

private fun createReferenceEndpoint(key: String, type: String): String? {
    if (type != "nested object") return null
    return mapOf(
        "device" to "api/dcim/devices/",
        "device_type" to "api/dcim/device-types/",
        "manufacturer" to "api/dcim/manufacturers/",
        "site" to "api/dcim/sites/",
        "location" to "api/dcim/locations/",
        "rack" to "api/dcim/racks/",
        "role" to "api/dcim/device-roles/",
        "device_role" to "api/dcim/device-roles/",
        "platform" to "api/dcim/platforms/",
        "tenant" to "api/tenancy/tenants/",
        "cluster" to "api/virtualization/clusters/",
        "owner" to "api/tenancy/contacts/",
        "choice_set" to "api/extras/custom-field-choice-sets/",
    )[key]
}

internal fun buildCreateBody(
    fields: List<CreateFieldDefinition>,
    values: Map<String, String>,
    text: TextResolver,
): Result<JsonObject> {
    val missing =
        fields.filter { it.required && values[it.key].orEmpty().isBlank() }.map { it.label }
    if (missing.isNotEmpty())
        return Result.failure(
            IllegalArgumentException(
                text.string(R.string.generic_create_required, missing.joinToString(", "))
            )
        )
    val body = linkedMapOf<String, JsonElement>()
    fields.forEach { field ->
        val value = values[field.key]?.trim().orEmpty()
        if (value.isEmpty()) return@forEach
        val jsonValue =
            when {
                field.multiple ->
                    runCatching { Json.decodeFromString(JsonArray.serializer(), value) }
                        .getOrElse {
                            JsonArray(
                                value
                                    .split(',')
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                                    .map(::JsonPrimitive)
                            )
                        }
                field.type == "json" ->
                    runCatching {
                            Json.decodeFromString(JsonElement.serializer(), value)
                        }
                        .getOrElse {
                            return Result.failure(
                                IllegalArgumentException(
                                    text.string(
                                        R.string.generic_create_must_contain_valid_json,
                                        field.label,
                                    )
                                )
                            )
                        }
                field.type == "boolean" -> JsonPrimitive(value.toBooleanStrictOrNull() ?: false)
                field.type == "integer" ->
                    value.toIntOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(value)
                field.type in setOf("decimal", "float") ->
                    value.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(value)
                field.type in setOf("nested object", "object") ->
                    value.toIntOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(value)
                else -> JsonPrimitive(value)
            }
        if (field.customFieldName != null) {
            val customFields =
                (body["custom_fields"] as? JsonObject)?.toMutableMap() ?: linkedMapOf()
            customFields[field.customFieldName] = jsonValue
            body["custom_fields"] = JsonObject(customFields)
        } else {
            body[field.key] = jsonValue
        }
    }
    return Result.success(JsonObject(body))
}

/** NBC-372: matches this cached object's decoded `json` against structured `key:value` filters. */
private fun NetBoxObjectEntity.matchesSearchFilters(
    parser: Json,
    filters: List<SearchQueryFilter>,
): Boolean {
    val objectJson =
        runCatching { parser.decodeFromString(JsonObject.serializer(), json) }.getOrNull()
            ?: return false
    return objectJson.createChoiceSearchFields().matchesFilters(filters)
}

private fun NetBoxObjectEntity.matchesRelation(
    parser: Json,
    relationKey: String,
    expectedId: Int,
): Boolean {
    val objectJson =
        runCatching { parser.decodeFromString(JsonObject.serializer(), json) }.getOrNull()
            ?: return false
    return when (val relation = objectJson[relationKey]) {
        is JsonObject -> relation["id"]?.jsonPrimitive?.intOrNull == expectedId
        is JsonArray ->
            relation.any { (it as? JsonObject)?.get("id")?.jsonPrimitive?.intOrNull == expectedId }
        is JsonPrimitive -> relation.intOrNull == expectedId
        else -> false
    }
}

data class OfflineAttachment(val url: String, val filename: String)

internal fun JsonObject.mediaAttachments(): List<OfflineAttachment> {
    val attachments = linkedMapOf<String, OfflineAttachment>()

    fun visit(element: JsonElement, fallbackName: String?) {
        when (element) {
            is JsonPrimitive -> {
                val value = element.contentOrNull
                if (value != null && value.startsWith("http") && "/media/" in value) {
                    val filename =
                        fallbackName?.takeIf { '.' in it && '/' !in it }
                            ?: value.substringAfterLast('/').substringBefore('?')
                    attachments.putIfAbsent(
                        value,
                        OfflineAttachment(value, filename.ifBlank { "attachment" }),
                    )
                }
            }
            is JsonObject ->
                element.forEach { (key, child) ->
                    visit(child, (element["filename"] as? JsonPrimitive)?.contentOrNull ?: key)
                }
            is JsonArray -> element.forEach { child -> visit(child, fallbackName) }
        }
    }

    val filename = (this["filename"] as? JsonPrimitive)?.contentOrNull
    for ((key, value) in this) visit(value, filename ?: key)
    return attachments.values.toList()
}
