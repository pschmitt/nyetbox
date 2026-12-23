package dev.pschmitt.nyetbox.sync

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** NBC-502: the quick refreshes behind the dashboard's and the lists' pull-to-refresh. */
class QuickRefreshTest {
    private lateinit var root: File
    private lateinit var harness: FullPassHarness

    @Before
    fun setUp() {
        root = Files.createTempDirectory("quick-refresh").toFile()
        harness = FullPassHarness(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private suspend fun afterFullPass() {
        harness.seedBothServers()
        harness.runPass().getOrThrow()
        harness.log.calls.clear()
    }

    /** An object the server deleted after it was cached. */
    private suspend fun cacheDeletedRack() {
        val rack = harness.sideA.objects.getById(RACKS_PATH, 1)!!
        harness.sideA.objects.upsert(rack.copy(id = 77, syncedAt = 1L))
    }

    private fun walks(path: String) =
        harness.log.calls.filter { it.url == path && it.query["limit"] == "200" }

    private fun listRefresher() =
        ListRefresher(
            EndpointSyncer(
                harness.deviceRepository,
                harness.genericObjectRepository,
                harness.sideA.syncState,
            ),
            harness.genericObjectRepository,
            harness.deviceRepository,
            harness.pendingEditRepository,
            harness.guard,
            harness.settings,
            { harness.unmetered },
        )

    @Test
    fun `an automatic pass is skipped while the cache is fresh, a requested one is not`() =
        runTest {
            afterFullPass()

            assertTrue(harness.repository.syncAll().getOrThrow().skipped)
            assertTrue(harness.log.calls.isEmpty())

            assertFalse(harness.repository.syncAll(userRequested = true).getOrThrow().skipped)
        }

    @Test
    fun `a requested quick pass removes objects deleted on the server`() = runTest {
        afterFullPass()
        cacheDeletedRack()

        val summary = harness.repository.syncAll(userRequested = true).getOrThrow()

        assertFalse(summary.isFullSync)
        assertNull(harness.sideA.objects.getById(RACKS_PATH, 77))
        assertNotNull(harness.sideA.objects.getById(RACKS_PATH, 1))
        // Only the endpoint whose count differs is walked in full.
        assertTrue(walks(RACKS_PATH).any { "last_updated__gte" !in it.query })
        assertTrue(walks(SITES_PATH).all { "last_updated__gte" in it.query })
    }

    @Test
    fun `refreshing an unchanged list only asks for its changes`() = runTest {
        afterFullPass()

        assertEquals(
            ListRefreshOutcome.UpToDate,
            listRefresher().refresh(RACKS_PATH).getOrThrow(),
        )

        assertEquals(1, walks(RACKS_PATH).size)
        assertTrue("last_updated__gte" in walks(RACKS_PATH).single().query)
        assertTrue(harness.log.calls.all { it.url == RACKS_PATH })
    }

    @Test
    fun `refreshing a list removes a deleted object`() = runTest {
        afterFullPass()
        cacheDeletedRack()

        assertEquals(
            ListRefreshOutcome.Updated,
            listRefresher().refresh(RACKS_PATH).getOrThrow(),
        )

        assertNull(harness.sideA.objects.getById(RACKS_PATH, 77))
    }

    @Test
    fun `refreshing a list sends queued changes first`() = runTest {
        harness.seedBothServers()

        listRefresher().refresh(RACKS_PATH).getOrThrow()

        assertTrue(harness.sideA.pending.getQueuedAndRejected().isEmpty())
        val kinds = harness.log.calls.map { it.kind }
        assertTrue(kinds.indexOf("patchObject") < kinds.indexOf("list"))
    }

    @Test
    fun `a failed list refresh is reported as such`() = runTest {
        afterFullPass()
        harness.log.onCall = { throw IOException("offline") }

        assertTrue(listRefresher().refresh(RACKS_PATH).isFailure)
    }

    @Test
    fun `a list that is not cached says so without a request`() = runTest {
        assertEquals(
            ListRefreshOutcome.NotKeptOffline,
            listRefresher().refresh(CHANGES_PATH).getOrThrow(),
        )
        assertTrue(harness.log.calls.isEmpty())
    }

    // NBC-508
    @Test
    fun `a list refresh uses mobile data only when allowed`() = runTest {
        afterFullPass()
        harness.unmetered = false
        assertEquals(
            ListRefreshOutcome.UpToDate,
            listRefresher().refresh(RACKS_PATH).getOrThrow(),
        )

        harness.log.calls.clear()
        harness.settings.setUseMobileData(false)
        assertEquals(
            ListRefreshOutcome.NeedsWifi,
            listRefresher().refresh(RACKS_PATH).getOrThrow(),
        )
        assertTrue(harness.log.calls.isEmpty())
    }

    // NBC-503
    @Test
    fun `after an edit only the typed copy of that object is fetched`() = runTest {
        val refresher =
            EditedObjectRefresher(harness.deviceRepository, harness.deviceTypeRepository)

        refresher.refresh(RACKS_PATH, 1)
        assertTrue(harness.log.calls.isEmpty())

        refresher.refresh(DEVICES_PATH, 5)
        assertEquals(listOf("getDevice"), harness.log.calls.map { it.kind })
        assertNotNull(harness.sideA.devices.getById(5))
    }
}
