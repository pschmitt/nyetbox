package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.MediaCandidateRow
import dev.pschmitt.nyetbox.data.db.NetBoxObjectDao
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.ObjectFingerprintRow
import dev.pschmitt.nyetbox.data.db.ObjectLastUpdated
import dev.pschmitt.nyetbox.data.db.ObjectStamp
import dev.pschmitt.nyetbox.data.db.ObjectThumbnail
import dev.pschmitt.nyetbox.data.db.RelatedJsonRow
import dev.pschmitt.nyetbox.data.db.dropIfClosed
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class GenericObjectRepositoryTest {
    @Test
    fun `sorts numeric interface suffixes numerically instead of lexicographically`() {
        val names = listOf("Gi1/0/11", "Gi1/0/2", "Gi1/0/1", "Gi1/0/10")

        val sorted = names.sortedWith(::naturalCompare)

        assertEquals(listOf("Gi1/0/1", "Gi1/0/2", "Gi1/0/10", "Gi1/0/11"), sorted)
    }

    @Test
    fun `falls back to case-insensitive comparison for non-numeric chunks`() {
        val names = listOf("mgmt0", "Gi1/0/1", "vlan10", "Vlan2")

        val sorted = names.sortedWith(::naturalCompare)

        assertEquals(listOf("Gi1/0/1", "mgmt0", "Vlan2", "vlan10"), sorted)
    }

    @Test
    fun `shorter prefix sorts before longer name with same prefix`() {
        val names = listOf("Gi1/0/1", "Gi1/0")

        val sorted = names.sortedWith(::naturalCompare)

        assertEquals(listOf("Gi1/0", "Gi1/0/1"), sorted)
    }

    // NBC-372: GenericListScreen's search bar now understands the same `key:value` structured
    // filter syntax as NBC-13's Global Search.

    private val endpointPath = "api/dcim/sites/"

    @Test
    fun `structured filter matches a decoded JSON field, not just display`() = runTest {
        val dao =
            InMemoryNetBoxObjectDao(
                listOf(
                    siteObject(id = 1, name = "Site Alpha", description = "Primary datacenter"),
                    siteObject(id = 2, name = "Site Beta", description = "Secondary datacenter"),
                )
            )
        val repository = repository(dao)

        val result = repository.observeObjects(endpointPath, "description:primary").first()

        assertEquals(listOf(1), result.map { it.id })
    }

    @Test
    fun `a lone type filter is a no-op since the list is already scoped to one endpoint`() =
        runTest {
            val dao =
                InMemoryNetBoxObjectDao(
                    listOf(
                        siteObject(id = 1, name = "Site Alpha", description = "Primary"),
                        siteObject(id = 2, name = "Site Beta", description = "Secondary"),
                    )
                )
            val repository = repository(dao)

            val withTypeFilter = repository.observeObjects(endpointPath, "type:sites").first()
            val withoutQuery = repository.observeObjects(endpointPath, "").first()

            assertEquals(withoutQuery.map { it.id }, withTypeFilter.map { it.id })
            assertEquals(listOf(1, 2), withTypeFilter.map { it.id })
        }

    @Test
    fun `structured filter composes with the pre-existing route-level relation filter`() = runTest {
        val dao =
            InMemoryNetBoxObjectDao(
                listOf(
                    siteObject(id = 1, name = "Rack A1", description = "Primary", tenantId = 9),
                    siteObject(
                        id = 2,
                        name = "Rack A2",
                        description = "Primary",
                        tenantId = 10,
                    ),
                )
            )
        val repository = repository(dao)

        val result =
            repository
                .observeObjects(
                    endpointPath,
                    "description:primary",
                    filterKey = "tenant",
                    filterValue = 9,
                )
                .first()

        assertEquals(listOf(1), result.map { it.id })
    }

    // NBC-421: ActionTargetPickerDialog's per-endpoint, bounded, query-driven object choices -
    // replaces loading the entire netbox_objects table into the picker's composition.

    @Test
    fun `object choices are scoped to one endpoint and match the query`() = runTest {
        val dao =
            InMemoryNetBoxObjectDao(
                listOf(
                    siteObject(id = 1, name = "Site Alpha", description = "Primary"),
                    siteObject(id = 2, name = "Site Beta", description = "Secondary"),
                )
            )
        val repository = repository(dao)

        val result = repository.observeObjectChoices(endpointPath, "alpha").first()

        assertEquals(listOf(1), result.map { it.id })
    }

    @Test
    fun `object choices are bounded by limit`() = runTest {
        val dao =
            InMemoryNetBoxObjectDao(
                (1..5).map { id -> siteObject(id = id, name = "Site $id", description = "") }
            )
        val repository = repository(dao)

        val result = repository.observeObjectChoices(endpointPath, "", limit = 2).first()

        assertEquals(2, result.size)
    }

    // NBC-422: front_image is precomputed at write time for device-types rows only, so
    // dashboard/search thumbnail lookups never need to decode a row's JSON at read time.

    @Test
    fun `caching a device type precomputes its front image url`() = runTest {
        val dao = InMemoryNetBoxObjectDao()
        val repository = repository(dao)

        repository.cacheLocalObject(
            NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH,
            deviceTypeObject(
                id = 1,
                frontImage = "https://netbox.example/media/devicetype-images/x.jpg",
            ),
        )

        assertEquals(
            "https://netbox.example/media/devicetype-images/x.jpg",
            dao.stored(NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH, 1)?.frontImageUrl,
        )
    }

    @Test
    fun `front image url is not precomputed for other endpoints`() = runTest {
        val dao = InMemoryNetBoxObjectDao()
        val repository = repository(dao)

        repository.cacheLocalObject(
            endpointPath,
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(1),
                    "name" to JsonPrimitive("Site Alpha"),
                    "description" to JsonPrimitive("Primary"),
                )
            ),
        )

        assertEquals(null, dao.stored(endpointPath, 1)?.frontImageUrl)
    }

    private fun deviceTypeObject(id: Int, frontImage: String): JsonObject =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "model" to JsonPrimitive("Model $id"),
                "front_image" to JsonPrimitive(frontImage),
            )
        )

    // NBC-390: relation lookups used on every device-detail screen open (a device's interfaces,
    // ports, journal entries; a rack's devices) get an indexed shortcut computed once at
    // sync/write time instead of decoding every cached row of the endpoint on every read.

    @Test
    fun `caching a device-scoped object precomputes its device relation id`() = runTest {
        val dao = InMemoryNetBoxObjectDao()
        val repository = repository(dao)

        repository.cacheLocalObject(
            NetBoxRef.INTERFACES_ENDPOINT_PATH,
            interfaceObject(id = 1, name = "Gi1/0/1", deviceId = 42),
        )

        assertEquals(
            42,
            dao.stored(NetBoxRef.INTERFACES_ENDPOINT_PATH, 1)?.relatedObjectId,
        )
    }

    @Test
    fun `observeObjects filtered by device only returns that device's interfaces`() = runTest {
        val dao = InMemoryNetBoxObjectDao()
        val repository = repository(dao)
        val interfacesEndpoint = NetBoxRef.INTERFACES_ENDPOINT_PATH
        repository.cacheLocalObject(
            interfacesEndpoint,
            interfaceObject(id = 1, name = "Gi1/0/1", deviceId = 42),
        )
        repository.cacheLocalObject(
            interfacesEndpoint,
            interfaceObject(id = 2, name = "Gi1/0/2", deviceId = 99),
        )

        val result =
            repository
                .observeObjects(interfacesEndpoint, "", filterKey = "device", filterValue = 42)
                .first()

        assertEquals(listOf(1), result.map { it.id })
    }

    @Test
    fun `rows without a precomputed relation are not candidates for a relation lookup`() = runTest {
        val interfacesEndpoint = NetBoxRef.INTERFACES_ENDPOINT_PATH
        val legacyRow =
            NetBoxObjectEntity(
                endpointPath = interfacesEndpoint,
                id = 1,
                display = "Gi1/0/1",
                secondaryLine = null,
                json =
                    Json.encodeToString(
                        JsonObject.serializer(),
                        interfaceObject(id = 1, name = "Gi1/0/1", deviceId = 42),
                    ),
                syncedAt = 0,
                relatedObjectId = null,
            )
        val dao = InMemoryNetBoxObjectDao(listOf(legacyRow))
        val repository = repository(dao)

        val result =
            repository
                .observeObjects(interfacesEndpoint, "", filterKey = "device", filterValue = 42)
                .first()

        // The schema 20 -> 21 migration backfills legacy rows, so NULL no longer means "maybe".
        assertEquals(emptyList<Int>(), result.map { it.id })
    }

    private fun interfaceObject(id: Int, name: String, deviceId: Int): JsonObject =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(id),
                "name" to JsonPrimitive(name),
                "device" to
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(deviceId),
                            "name" to JsonPrimitive("device-$deviceId"),
                        )
                    ),
            )
        )

    private fun repository(dao: NetBoxObjectDao) =
        GenericObjectRepository(FakeGenericNetBoxApi(), dao, Json, SyncIssueReporter())

    // NBC-489/NBC-493: a server switch while a request is in flight must write the old server's
    // data into the old server's database and never into the new server's.

    private class FakeCacheDaos(val objects: InMemoryNetBoxObjectDao) :
        CacheDaos by UnusedCacheDaos {
        override fun netBoxObjectDao(): NetBoxObjectDao = objects
    }

    private class SwitchableGuard(var active: FakeCacheDaos) : ActiveServerGuard {
        var epoch = 0L

        override fun currentEpoch(): Long = epoch

        override fun capture(): ActiveServerToken = ActiveServerToken(epoch, active)

        fun switchTo(next: FakeCacheDaos) {
            epoch++
            active = next
        }
    }

    private fun siteJson(id: Int) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "name" to JsonPrimitive("Site $id")))

    @Test
    fun `refreshObject writes the response while the server is unchanged`() = runTest {
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val guard = SwitchableGuard(a)
        val api = FakeGenericNetBoxApi(onGetObject = { siteJson(7) })
        val repository = GenericObjectRepository(api, a.objects, Json, SyncIssueReporter(), guard)

        val result = repository.refreshObject(endpointPath, 7)

        assertTrue(result.isSuccess)
        assertEquals(7, a.objects.stored(endpointPath, 7)?.id)
    }

    @Test
    fun `refreshObject writes to the original server's database after a switch`() = runTest {
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val b = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val guard = SwitchableGuard(a)
        val api =
            FakeGenericNetBoxApi(
                onGetObject = {
                    guard.switchTo(b)
                    siteJson(7)
                }
            )
        // The injected DAO stands in for DynamicDaoProxy: it resolves to the now-active server B.
        val repository = GenericObjectRepository(api, b.objects, Json, SyncIssueReporter(), guard)

        val result = repository.refreshObject(endpointPath, 7)

        assertTrue(result.isSuccess)
        assertEquals(7, a.objects.stored(endpointPath, 7)?.id)
        assertNull(b.objects.stored(endpointPath, 7))
    }

    @Test
    fun `refreshObject drops cleanly when the original database was closed`() = runTest {
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val b = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val guard = SwitchableGuard(a)
        val api =
            FakeGenericNetBoxApi(
                onGetObject = {
                    guard.switchTo(b)
                    a.objects.closed = true
                    siteJson(7)
                }
            )
        val repository = GenericObjectRepository(api, b.objects, Json, SyncIssueReporter(), guard)

        val result = repository.refreshObject(endpointPath, 7)

        assertTrue(result.isSuccess)
        assertNull(a.objects.stored(endpointPath, 7))
        assertNull(b.objects.stored(endpointPath, 7))
    }

    @Test
    fun `refreshObject removes a 404 row from the original server's database only`() = runTest {
        val existing = siteObject(id = 7, name = "Site 7", description = "")
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao(listOf(existing)))
        val b = FakeCacheDaos(InMemoryNetBoxObjectDao(listOf(existing)))
        val guard = SwitchableGuard(a)
        val api =
            FakeGenericNetBoxApi(
                onGetObject = {
                    guard.switchTo(b)
                    throw HttpException(
                        Response.error<Any>(404, "".toResponseBody("text/plain".toMediaType()))
                    )
                }
            )
        val repository = GenericObjectRepository(api, b.objects, Json, SyncIssueReporter(), guard)

        val result = repository.refreshObject(endpointPath, 7)

        assertTrue(result.isFailure)
        assertEquals(listOf(endpointPath to 7), a.objects.deleted)
        assertEquals(emptyList<Pair<String, Int>>(), b.objects.deleted)
    }

    @Test
    fun `cacheSearchResults writes to the server captured before the request`() = runTest {
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val b = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val guard = SwitchableGuard(a)
        val repository =
            GenericObjectRepository(
                FakeGenericNetBoxApi(),
                b.objects,
                Json,
                SyncIssueReporter(),
                guard,
            )
        val captured = guard.capture()
        guard.switchTo(b)

        repository.cacheSearchResults(endpointPath, listOf(siteJson(3)), captured)

        assertEquals(3, a.objects.stored(endpointPath, 3)?.id)
        assertNull(b.objects.stored(endpointPath, 3))
    }

    @Test
    fun `cacheSearchResults drops results whose database was closed`() = runTest {
        val a = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val b = FakeCacheDaos(InMemoryNetBoxObjectDao())
        val guard = SwitchableGuard(a)
        val repository =
            GenericObjectRepository(
                FakeGenericNetBoxApi(),
                b.objects,
                Json,
                SyncIssueReporter(),
                guard,
            )
        val captured = guard.capture()
        guard.switchTo(b)
        a.objects.closed = true

        repository.cacheSearchResults(endpointPath, listOf(siteJson(3)), captured)

        assertNull(a.objects.stored(endpointPath, 3))
        assertNull(b.objects.stored(endpointPath, 3))
    }

    @Test
    fun `dropIfClosed swallows closed-database errors but rethrows cancellation`() {
        assertNull(dropIfClosed("test") { throw IllegalStateException("closed") })
        assertEquals(1, dropIfClosed("test") { 1 })
        val cancelled =
            runCatching { dropIfClosed("test") { throw CancellationException("stop") } }
                .exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }

    private fun siteObject(
        id: Int,
        name: String,
        description: String,
        tenantId: Int? = null,
    ): NetBoxObjectEntity {
        val fields =
            buildMap<String, JsonElement> {
                put("id", JsonPrimitive(id))
                put("name", JsonPrimitive(name))
                put("description", JsonPrimitive(description))
                if (tenantId != null) {
                    put(
                        "tenant",
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(tenantId),
                                "name" to JsonPrimitive("Tenant $tenantId"),
                            )
                        ),
                    )
                }
            }
        return NetBoxObjectEntity(
            endpointPath = endpointPath,
            id = id,
            display = name,
            secondaryLine = null,
            json = Json.encodeToString(JsonObject.serializer(), JsonObject(fields)),
            syncedAt = 0,
        )
    }
}

/**
 * In-memory approximation of `NetBoxObjectDao.observeAll`/`search` (same `display`-only `LIKE`
 * behavior), so [GenericObjectRepository.observeObjects]'s free-text + structured-filter split can
 * be exercised without a real Room database.
 */
private class InMemoryNetBoxObjectDao(initial: List<NetBoxObjectEntity> = emptyList()) :
    NetBoxObjectDao {
    private val objects = initial.associateBy { it.endpointPath to it.id }.toMutableMap()

    fun stored(endpointPath: String, id: Int): NetBoxObjectEntity? = objects[endpointPath to id]

    override fun observeAll(endpointPath: String): Flow<List<NetBoxObjectEntity>> =
        flowOf(objects.values.filter { it.endpointPath == endpointPath })

    override fun search(endpointPath: String, query: String): Flow<List<NetBoxObjectEntity>> =
        flowOf(
            objects.values.filter {
                it.endpointPath == endpointPath && it.display.contains(query, ignoreCase = true)
            }
        )

    override fun searchAllInEndpoint(
        endpointPath: String,
        query: String,
        limit: Int,
    ): Flow<List<NetBoxObjectEntity>> =
        flowOf(
            objects.values
                .filter {
                    it.endpointPath == endpointPath &&
                        (it.display.contains(query, ignoreCase = true) ||
                            it.secondaryLine.orEmpty().contains(query, ignoreCase = true) ||
                            it.json.contains(query, ignoreCase = true))
                }
                .sortedBy { it.display.lowercase() }
                .take(limit)
        )

    override fun observeByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): Flow<List<NetBoxObjectEntity>> =
        flowOf(
            objects.values.filter {
                it.endpointPath == endpointPath && it.relatedObjectId == relatedObjectId
            }
        )

    override suspend fun getByRelatedObjectId(
        endpointPath: String,
        relatedObjectId: Int,
    ): List<NetBoxObjectEntity> =
        objects.values.filter {
            it.endpointPath == endpointPath && it.relatedObjectId == relatedObjectId
        }

    override fun observeById(endpointPath: String, id: Int): Flow<NetBoxObjectEntity?> =
        flowOf(objects[endpointPath to id])

    override fun observeAllObjects(): Flow<List<NetBoxObjectEntity>> =
        flowOf(objects.values.toList())

    override fun observeAllEndpointPaths(): Flow<List<String>> =
        flowOf(objects.values.map { it.endpointPath }.distinct())

    override fun observeThumbnails(endpointPath: String): Flow<List<ObjectThumbnail>> =
        flowOf(
            objects.values.mapNotNull {
                if (it.endpointPath != endpointPath || it.frontImageUrl == null) null
                else ObjectThumbnail(it.id, it.frontImageUrl)
            }
        )

    override suspend fun getById(endpointPath: String, id: Int): NetBoxObjectEntity? =
        objects[endpointPath to id]

    override suspend fun getAll(endpointPath: String): List<NetBoxObjectEntity> =
        objects.values.filter { it.endpointPath == endpointPath }

    override fun searchAll(query: String, limit: Int): Flow<List<NetBoxObjectEntity>> =
        flowOf(emptyList())

    override suspend fun upsertAll(objects: List<NetBoxObjectEntity>) {
        objects.forEach { upsert(it) }
    }

    /** Simulates a database closed by a server delete or cache reset. */
    var closed = false

    override suspend fun upsert(obj: NetBoxObjectEntity) {
        check(!closed) { "Cannot perform this operation because the database is closed" }
        objects[obj.endpointPath to obj.id] = obj
    }

    val deleted = mutableListOf<Pair<String, Int>>()

    override suspend fun delete(endpointPath: String, id: Int) {
        deleted += endpointPath to id
        objects.remove(endpointPath to id)
    }

    override suspend fun count(endpointPath: String): Int =
        objects.values.count { it.endpointPath == endpointPath }

    override suspend fun countAll(): Int = objects.size

    override suspend fun getAll(): List<NetBoxObjectEntity> = objects.values.toList()

    override suspend fun pendingIds(endpointPath: String): List<Int> = emptyList()

    override fun observeInterfaceIpAddressRows(
        ipEndpointPath: String,
        interfaceEndpointPath: String,
        deviceId: Int,
    ): Flow<List<RelatedJsonRow>> = flowOf(emptyList())

    override fun observeFingerprints(): Flow<List<ObjectFingerprintRow>> = flowOf(emptyList())

    override suspend fun stamps(endpointPath: String): List<ObjectStamp> = emptyList()

    override suspend fun getByIds(endpointPath: String, ids: List<Int>): List<NetBoxObjectEntity> =
        emptyList()

    override suspend fun lastUpdatedFor(
        endpointPath: String,
        ids: List<Int>,
    ): List<ObjectLastUpdated> = emptyList()

    override suspend fun mediaCandidatePage(
        afterRowId: Long,
        limit: Int,
    ): List<MediaCandidateRow> = emptyList()

    override suspend fun pruneStale(endpointPath: String, cutoff: Long) = error("unused")
}

private class FakeGenericNetBoxApi(
    private val onGetObject: suspend (String) -> JsonObject = { error("unused") }
) : GenericNetBoxApi {
    override suspend fun getAuthenticationCheck(server: ServerPin?): JsonObject = error("unused")

    override suspend fun getApiRoot(server: ServerPin?): Map<String, String> = error("unused")

    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> =
        error("unused")

    override suspend fun listObjects(
        url: String,
        query: Map<String, String>,
        server: ServerPin?,
    ): PagedResponseDto<JsonObject> = error("unused")

    override suspend fun getObject(url: String, server: ServerPin?): JsonObject = onGetObject(url)

    override suspend fun getObjectOptions(url: String, server: ServerPin?): JsonObject =
        error("unused")

    override suspend fun getJsonArray(
        url: String,
        server: ServerPin?,
    ): kotlinx.serialization.json.JsonArray = error("unused")

    override suspend fun getSvg(url: String, server: ServerPin?): okhttp3.ResponseBody =
        error("unused")

    override suspend fun patchObject(
        url: String,
        body: JsonObject,
        server: ServerPin?,
    ): JsonObject = error("unused")

    override suspend fun createObject(
        url: String,
        body: JsonObject,
        server: ServerPin?,
    ): JsonObject = error("unused")

    override suspend fun deleteObject(url: String, server: ServerPin?) = error("unused")

    override suspend fun getJournalEntryOptions(server: ServerPin?): JsonObject = error("unused")
}

/** A [CacheDaos] whose accessors all fail; tests override only the DAO they exercise. */
private object UnusedCacheDaos : CacheDaos {
    override fun deviceDao() = error("unused")

    override fun netBoxModelDao() = error("unused")

    override fun netBoxObjectDao() = error("unused")

    override fun deviceTypeDao() = error("unused")

    override fun imageAttachmentDao() = error("unused")

    override fun bookmarkDao() = error("unused")

    override fun objectChangeDao() = error("unused")

    override fun dashboardStatDao() = error("unused")

    override fun customFieldDao() = error("unused")

    override fun pendingEditDao() = error("unused")

    override fun recentVisitDao() = error("unused")

    override fun rackElevationDao() = error("unused")

    override fun newsDao() = error("unused")

    override fun cableTraceDao() = error("unused")

    override fun syncStateDao() = error("unused")
}
