package dev.pschmitt.nyetbox.sync

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val INTERFACES_PATH = "api/dcim/interfaces/"

/** NBC-504: what refreshing one object asks the server for. */
class TargetedSyncRequestsTest {
    private lateinit var root: File
    private lateinit var harness: FullPassHarness

    private fun child(path: String, id: Int, parentKey: String, parentId: Int): JsonObject =
        buildJsonObject {
            put("id", id)
            put("url", "$NB$path$id/")
            put("display", "object-$id")
            put("name", "object-$id")
            putJsonObject(parentKey) { put("id", parentId) }
        }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("targeted-sync").toFile()
        harness = FullPassHarness(root)
        harness.api.extraObjects[RACKS_PATH] =
            listOf(
                buildJsonObject {
                    put("id", 1)
                    put("display", "rack-1")
                }
            )
        harness.api.extraObjects[DEVICES_PATH] =
            listOf(11, 12).map { child(DEVICES_PATH, it, "rack", 1) }
        harness.api.extraObjects[INTERFACES_PATH] = listOf(child(INTERFACES_PATH, 21, "device", 11))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private suspend fun refreshRack(): TargetedSyncResult =
        TargetedSyncEngine(
                harness.genericObjectRepository,
                harness.deviceRepository,
                harness.deviceTypeRepository,
                harness.settings,
                Json { ignoreUnknownKeys = true },
                harness.guard,
            )
            .sync(RACKS_PATH, 1)

    private fun detailRequests() =
        harness.log.calls.filter { it.kind == "getObject" || it.kind == "getDevice" }

    @Test
    fun `listed children are not requested one by one`() = runTest {
        val result = refreshRack()

        assertTrue(result.rootSucceeded)
        assertEquals(0, result.otherFailureCount)
        assertEquals(listOf("${RACKS_PATH}1/"), detailRequests().map { it.url })
        // The children, their own children and the typed device table are filled all the same.
        assertNotNull(harness.sideA.objects.getById(DEVICES_PATH, 11))
        assertNotNull(harness.sideA.objects.getById(INTERFACES_PATH, 21))
        assertEquals("object-12", harness.sideA.devices.getById(12)?.name)
    }

    @Test
    fun `a cached child missing from the listing is still checked on its own`() = runTest {
        refreshRack()
        harness.log.calls.clear()
        val listed = harness.sideA.objects.getById(DEVICES_PATH, 12)!!
        harness.sideA.objects.upsert(
            listed.copy(id = 13, json = listed.json.replace("12", "13"), syncedAt = 1L)
        )

        refreshRack()

        assertTrue(detailRequests().any { it.url == "${DEVICES_PATH}13/" })
        assertTrue(detailRequests().none { it.url == "${DEVICES_PATH}12/" })
    }
}
