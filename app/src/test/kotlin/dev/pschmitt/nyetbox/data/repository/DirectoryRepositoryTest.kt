package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryRepositoryTest {

    @Test
    fun `discovery keeps paginated collections and skips action routes`() = runTest {
        val dao = FakeModelDao()
        val api = FakeDirectoryApi()
        val result =
            DirectoryRepository(api, dao, dev.pschmitt.nyetbox.sync.SyncIssueReporter()).refresh()

        assertEquals(1, result.getOrThrow())
        assertEquals(listOf("api/dcim/racks/"), dao.models.map(NetBoxModelEntity::endpointPath))
        assertEquals(
            listOf(
                "api/dcim/racks/",
                "api/dcim/connected-device/",
                "api/dcim/background-queues/",
                "api/plugins/netbox_topology_views/xml-export/",
            ),
            api.probedPaths,
        )
    }

    @Test
    fun `failed app discovery preserves the previous complete model cache`() = runTest {
        val dao =
            FakeModelDao().apply {
                models += NetBoxModelEntity("dcim", "DCIM", "racks", "Racks", "api/dcim/racks/")
            }
        val api = FailingDirectoryApi()

        val result =
            DirectoryRepository(api, dao, dev.pschmitt.nyetbox.sync.SyncIssueReporter()).refresh()

        assertFalse(result.isSuccess)
        assertEquals(listOf("api/dcim/racks/"), dao.models.map(NetBoxModelEntity::endpointPath))
    }

    // NBC-497: the whole discovery walk is pinned to, and written into, the server it started for.

    private fun racksApi() =
        PinRecordingApi().apply {
            apiRoot = mapOf("dcim" to "https://netbox.example/api/dcim/")
            urlMaps =
                mapOf("api/dcim/" to mapOf("racks" to "https://netbox.example/api/dcim/racks/"))
        }

    @Test
    fun `discovery tags every request and writes to the server it started for`() = runTest {
        val a = FakeModelDao()
        val b = FakeModelDao()
        val guard = SwitchableServerGuard(FakeServerDaos(models = a), ServerPin("a"))
        val api = racksApi()
        // The user switches to B as soon as the first request goes out.
        var switched = false
        api.onRequest = {
            if (!switched) {
                switched = true
                guard.switchTo(FakeServerDaos(models = b), ServerPin("b"))
            }
        }
        // The injected DAO stands in for DynamicDaoProxy, which resolves to the now-active B.
        val repository =
            DirectoryRepository(api, b, dev.pschmitt.nyetbox.sync.SyncIssueReporter(), guard)

        val result = repository.refresh()

        assertEquals(1, result.getOrThrow())
        assertEquals(listOf("api/dcim/racks/"), a.models.map(NetBoxModelEntity::endpointPath))
        assertEquals(emptyList<NetBoxModelEntity>(), b.models)
        // getApiRoot, getUrlMap, and the collection probe: all for A.
        assertEquals(List(3) { ServerPin("a") }, api.pinsSeen)
    }

    @Test
    fun `a pinned server removed mid-discovery fails the refresh and keeps the old directory`() =
        runTest {
            val dao =
                FakeModelDao().apply {
                    models += NetBoxModelEntity("dcim", "DCIM", "racks", "Racks", "api/dcim/racks/")
                }
            val api =
                racksApi().apply {
                    onList = { throw ServerChangedIOException("removed") }
                }
            val repository =
                DirectoryRepository(
                    api,
                    dao,
                    dev.pschmitt.nyetbox.sync.SyncIssueReporter(),
                    SwitchableServerGuard(FakeServerDaos(models = dao), ServerPin("a")),
                )

            val result = repository.refresh()

            // Not swallowed as "not a collection", which would have persisted an empty directory.
            assertTrue(result.exceptionOrNull() is ServerChangedIOException)
            assertEquals(listOf("api/dcim/racks/"), dao.models.map(NetBoxModelEntity::endpointPath))
        }

    @Test
    fun `discovery drops the directory cleanly when the original database was closed`() = runTest {
        val closedDao = FakeModelDao().apply { closed = true }
        val b = FakeModelDao()
        val guard = SwitchableServerGuard(FakeServerDaos(models = closedDao), ServerPin("a"))
        val api = racksApi()
        api.onRequest = { guard.switchTo(FakeServerDaos(models = b), ServerPin("b")) }

        val result =
            DirectoryRepository(api, b, dev.pschmitt.nyetbox.sync.SyncIssueReporter(), guard)
                .refresh()

        assertTrue(result.exceptionOrNull() is ActiveServerChangedException)
        assertEquals(emptyList<NetBoxModelEntity>(), b.models)
    }

    @Test
    fun `createFieldDefinitions is pinned to the server it was started for`() = runTest {
        val guard = SwitchableServerGuard(FakeServerDaos(), ServerPin("a"))
        val api = PinRecordingApi()
        val repository =
            GenericObjectRepository(
                api,
                FakeNetBoxObjectDao(),
                kotlinx.serialization.json.Json,
                dev.pschmitt.nyetbox.sync.SyncIssueReporter(),
                guard,
            )

        repository.createFieldDefinitions("api/dcim/sites/")
        guard.switchTo(FakeServerDaos(), ServerPin("b"))
        repository.createFieldDefinitions("api/dcim/sites/")

        assertEquals(listOf(ServerPin("a"), ServerPin("b")), api.pinsSeen)
    }

    @Test
    fun `optional plugin capability predicates are specific and cache friendly`() {
        assertEquals(
            true,
            isTopologyPluginModel(
                NetBoxModelEntity(
                    "plugins/netbox_topology_views",
                    "NetBox Topology Views",
                    "topology",
                    "Topology",
                    "api/plugins/netbox_topology_views/topology/",
                )
            ),
        )
        assertEquals(
            true,
            isDocumentsPluginModel(
                NetBoxModelEntity(
                    "plugins/netbox_documents",
                    "NetBox Documents",
                    "documents",
                    "Documents",
                    "api/plugins/netbox_documents/documents/",
                )
            ),
        )
        assertEquals(
            false,
            isDocumentsPluginModel(
                NetBoxModelEntity(
                    "extras",
                    "Extras",
                    "documents",
                    "Documents",
                    "api/extras/documents/",
                )
            ),
        )
    }
}

private open class FakeDirectoryApi : GenericNetBoxApi {
    val probedPaths = mutableListOf<String>()

    override suspend fun getAuthenticationCheck(server: ServerPin?): JsonObject = error("unused")

    override suspend fun getApiRoot(server: ServerPin?): Map<String, String> =
        mapOf(
            "dcim" to "https://netbox.example/api/dcim/",
            "plugins" to "https://netbox.example/api/plugins/",
        )

    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> =
        when (url) {
            "api/dcim/" ->
                mapOf(
                    "racks" to "https://netbox.example/api/dcim/racks/",
                    "connected-device" to "https://netbox.example/api/dcim/connected-device/",
                    "background-queues" to "https://netbox.example/api/dcim/background-queues/",
                )
            "api/plugins/" ->
                mapOf(
                    "netbox_topology_views" to
                        "https://netbox.example/api/plugins/netbox_topology_views/"
                )
            "api/plugins/netbox_topology_views/" ->
                mapOf(
                    "xml-export" to
                        "https://netbox.example/api/plugins/netbox_topology_views/xml-export/"
                )
            else -> error("Unexpected URL map request: $url")
        }

    override suspend fun listObjects(
        url: String,
        query: Map<String, String>,
        server: ServerPin?,
    ): PagedResponseDto<JsonObject> {
        probedPaths += url
        if (url == "api/dcim/background-queues/") {
            return PagedResponseDto(
                results = listOf(JsonObject(mapOf("name" to JsonPrimitive("running"))))
            )
        }
        if (url != "api/dcim/racks/") throw IOException("not a paginated collection")
        return PagedResponseDto()
    }

    override suspend fun getObject(url: String, server: ServerPin?): JsonObject = error("unused")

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

private class FakeModelDao : NetBoxModelDao {
    val models = mutableListOf<NetBoxModelEntity>()
    var closed = false

    override fun observeAll(): Flow<List<NetBoxModelEntity>> = flowOf(models)

    override fun observeByPaths(endpointPaths: Set<String>): Flow<List<NetBoxModelEntity>> =
        flowOf(emptyList())

    override suspend fun count(): Int = models.size

    override suspend fun getAll(): List<NetBoxModelEntity> = models.toList()

    override suspend fun upsertAll(models: List<NetBoxModelEntity>) {
        check(!closed) { "Cannot perform this operation because the database is closed" }
        this.models.clear()
        this.models.addAll(models)
    }

    override suspend fun clear() {
        check(!closed) { "Cannot perform this operation because the database is closed" }
        models.clear()
    }
}

private class FailingDirectoryApi : FakeDirectoryApi() {
    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> =
        error("temporary outage")
}
