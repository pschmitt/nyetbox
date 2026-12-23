package dev.pschmitt.nyetbox.sync

import androidx.work.NetworkType
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** NBC-508: photos and files wait for Wi-Fi, and nothing is missed once it is there. */
class DeferredFilesTest {
    private lateinit var root: File
    private lateinit var harness: FullPassHarness

    @Before
    fun setUp() {
        root = Files.createTempDirectory("deferred-files").toFile()
        harness = FullPassHarness(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun fileRequests() =
        harness.log.calls.filter { it.kind == "download" || "render=svg" in it.url }

    @Test
    fun `mobile data refreshes the inventory but no photos and files`() = runTest {
        harness.seedBothServers()
        harness.unmetered = false

        val summary = harness.runPass().getOrThrow()

        assertTrue(summary.genericObjects > 0)
        assertEquals(0, summary.durableAttachments)
        assertTrue(fileRequests().isEmpty())
        assertTrue(harness.settings.filesDeferredSince > 0L)
    }

    @Test
    fun `the next pass on Wi-Fi fetches them even though the cache is fresh`() = runTest {
        harness.seedBothServers()
        harness.unmetered = false
        harness.runPass().getOrThrow()
        // Still on mobile data: nothing to do.
        assertTrue(harness.repository.syncAll().getOrThrow().skipped)

        harness.unmetered = true
        harness.log.calls.clear()
        val summary = harness.repository.syncAll().getOrThrow()

        assertFalse(summary.skipped)
        assertTrue(summary.durableAttachments > 0)
        assertEquals(0L, harness.settings.filesDeferredSince)
        assertTrue(harness.repository.syncAll().getOrThrow().skipped)
    }

    @Test
    fun `diagrams already stored are refreshed after a full pass without files`() = runTest {
        harness.seedBothServers()
        harness.runPass().getOrThrow()
        harness.unmetered = false
        harness.runPass().getOrThrow()

        harness.unmetered = true
        harness.log.calls.clear()
        harness.repository.syncAll().getOrThrow()

        assertTrue(fileRequests().any { "api/dcim/racks/1/elevation" in it.url })
    }

    @Test
    fun `with the switch off nothing is owed`() = runTest {
        harness.seedBothServers()
        harness.settings.setSyncAttachmentsToDisk(false)
        harness.unmetered = false

        harness.runPass().getOrThrow()

        assertEquals(0L, harness.settings.filesDeferredSince)
    }

    @Test
    fun `sync never runs while roaming, and waits for Wi-Fi without mobile data`() {
        assertEquals(NetworkType.NOT_ROAMING, SyncNetworkPolicy.requiredNetworkType(true))
        assertEquals(NetworkType.UNMETERED, SyncNetworkPolicy.requiredNetworkType(false))
        // Work queued with an older constraint is checked again when it starts.
        assertFalse(SyncNetworkPolicy.mayUseNetwork(useMobileData = false, isUnmetered = false))
        assertTrue(SyncNetworkPolicy.mayUseNetwork(useMobileData = false, isUnmetered = true))
        assertTrue(SyncNetworkPolicy.mayUseNetwork(useMobileData = true, isUnmetered = false))
    }
}
