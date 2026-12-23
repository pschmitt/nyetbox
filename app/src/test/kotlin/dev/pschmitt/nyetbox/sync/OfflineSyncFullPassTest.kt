package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.schema.NetBoxEndpointCatalog
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * NBC-500: a real full [OfflineSyncRepository] pass, every step, against fakes. The step a switch
 * is injected in is the request that triggers it: the fake API that serves it flips the active
 * server when it is called. The declaration order is the order of the pass.
 */
internal enum class Step(val matches: (ApiCall) -> Boolean) {
    /** Outbox flush: the queued edit's GET (the PATCH follows). */
    OUTBOX({ it.kind == "getObject" && it.url == "${DEVICES_PATH}1/" }),
    /** Dashboard: bookmarks, then changelog (and its notification cursor), then stats. */
    DASHBOARD_BOOKMARKS({ it.kind == "list" && it.url == "api/extras/bookmarks/" }),
    DASHBOARD_CHANGELOG({ it.kind == "list" && it.url == CHANGES_PATH && "ordering" in it.query }),
    DASHBOARD_STATS({ it.kind == "list" && it.query == mapOf("limit" to "1") }),
    CUSTOM_FIELDS({ it.kind == "list" && it.url == "api/extras/custom-fields/" }),
    /** Devices, then their pruning and watermark. */
    DEVICES({ it.kind == "listDevices" }),
    DEVICE_TYPES({ it.kind == "getDeviceType" }),
    /** Directory discovery, then the pruning of the excluded changelog endpoint. */
    DIRECTORY({ it.kind == "getApiRoot" }),
    /**
     * The generic model loop: the first model, and the last one (so pruning and watermarks run).
     */
    MODELS_FIRST({ it.kind == "list" && it.url == RACKS_PATH && it.query["limit"] == "200" }),
    MODELS_LAST({ it.kind == "list" && it.url == NODES_PATH && it.query["limit"] == "200" }),
    RACK_ELEVATIONS({ it.kind == "list" && "/elevation/" in it.url }),
    RACK_SVG({ it.kind == "getSvg" && "/elevation/" in it.url }),
    CABLE_TRACE_SVG({ it.kind == "getSvg" && "/trace/" in it.url }),
    TOPOLOGY({ it.kind == "export" }),
    IMAGE_ATTACHMENTS({ it.kind == "listImageAttachments" }),
    ATTACHMENT_DOWNLOAD({ it.kind == "download" }),
}

private const val DIR_A = "ns-a"
private const val DIR_B = "ns-b"
private const val PENDING_TOKEN = "pending:$DEVICES_PATH:1:${PendingEditEntity.QUEUED}"

private val STAT_TOKENS = NetBoxEndpointCatalog.coreModels.map { "stat:${it.endpointPath}" }

/**
 * What server A's cache holds when the pass ended in [step] (or after the whole pass for `null`). A
 * step's in-flight item completes against A; items of a concurrent step that had not started do
 * not.
 */
internal fun expectedInventory(step: Step?): Set<String> {
    val ord = step?.ordinal ?: Int.MAX_VALUE

    fun reached(s: Step) = ord >= s.ordinal

    fun passed(s: Step) = ord > s.ordinal
    val tokens = SEED_TOKENS.toMutableSet()
    if (reached(Step.OUTBOX)) {
        tokens -= PENDING_TOKEN
        tokens += "object:$DEVICES_PATH:1"
    }
    if (reached(Step.DASHBOARD_BOOKMARKS)) {
        // The rest of the dashboard step is still A's (its calls carry the pass's token).
        tokens += setOf("bookmark:1", "change:7", "object:__cache/object-changes/:7")
        tokens += STAT_TOKENS
    }
    if (reached(Step.CUSTOM_FIELDS)) tokens += "customField:cf1"
    if (reached(Step.DEVICES)) {
        tokens -= "device:99"
        tokens += setOf("device:1", "device:2", "syncState:typed:devices")
    }
    if (reached(Step.DEVICE_TYPES)) tokens += "deviceType:10"
    if (passed(Step.DEVICE_TYPES)) tokens += "deviceType:11"
    if (reached(Step.DIRECTORY)) {
        tokens -= "object:$CHANGES_PATH:99"
        tokens +=
            listOf(RACKS_PATH, CABLES_PATH, SITES_PATH, CHANGES_PATH, NODES_PATH).map {
                "model:$it"
            }
    }
    if (reached(Step.MODELS_FIRST)) {
        tokens += setOf("object:$RACKS_PATH:1", "object:$RACKS_PATH:2", "syncState:$RACKS_PATH")
    }
    if (reached(Step.MODELS_LAST)) {
        tokens -= "object:$RACKS_PATH:99"
        tokens +=
            setOf(
                "object:$CABLES_PATH:1",
                "object:$CABLES_PATH:2",
                "object:$SITES_PATH:1",
                "syncState:$CABLES_PATH",
                "syncState:$SITES_PATH",
                "syncState:$NODES_PATH",
            )
    }
    if (reached(Step.RACK_ELEVATIONS)) tokens += setOf("elevation:1:front", "elevation:1:rear")
    if (passed(Step.RACK_ELEVATIONS)) tokens += setOf("elevation:2:front", "elevation:2:rear")
    if (reached(Step.IMAGE_ATTACHMENTS)) tokens += "imageAttachment:1"
    return tokens
}

/** The notification cursors recorded before the pass ended in [step]. */
internal fun expectedCursors(step: Step?): List<Int> =
    if ((step?.ordinal ?: Int.MAX_VALUE) > Step.DASHBOARD_CHANGELOG.ordinal) listOf(7)
    else emptyList()

/** The files in A's namespace directory when the pass ended in [step]. */
internal fun expectedFiles(step: Step?): Set<String> {
    val ord = step?.ordinal ?: Int.MAX_VALUE

    fun reached(s: Step) = ord >= s.ordinal

    fun passed(s: Step) = ord > s.ordinal

    fun rackSvg(rack: Int, face: String) = hashedName("rack-elevation:$rack:$face", ".svg")
    val files = linkedSetOf<String>()
    if (reached(Step.RACK_SVG)) files += setOf(rackSvg(1, "front"), rackSvg(1, "rear"))
    if (passed(Step.RACK_SVG)) files += setOf(rackSvg(2, "front"), rackSvg(2, "rear"))
    if (reached(Step.CABLE_TRACE_SVG)) {
        files += hashedName("cable-trace:api/dcim/interfaces/5", ".svg")
    }
    if (passed(Step.CABLE_TRACE_SVG))
        files += hashedName("cable-trace:api/dcim/interfaces/6", ".svg")
    if (reached(Step.TOPOLOGY)) files += hashedName("netbox-topology-views/xml-export", ".xml")
    if (reached(Step.ATTACHMENT_DOWNLOAD)) files += hashedName(SITE_MEDIA, ".png")
    if (step == null) {
        files +=
            setOf(
                hashedName(TYPE_10_FRONT, ""),
                hashedName(TYPE_11_FRONT, ""),
                hashedName(IMAGE_MEDIA, ".png"),
            )
    }
    return files
}

/** A pass nobody interrupts: every step runs, writes and pins to the one server it started for. */
internal class OfflineSyncFullPassTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("offline-sync-full-pass").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private suspend fun undisturbed(): Pair<FullPassHarness, Result<OfflineSyncSummary>> {
        val harness = FullPassHarness(root)
        harness.seedBothServers()
        return harness to harness.runPass()
    }

    @Test
    fun `an undisturbed full pass writes the expected rows and files of every step`() = runTest {
        val (harness, result) = undisturbed()

        val summary = result.getOrThrow()
        assertEquals(emptyList<String>(), summary.warnings)
        assertTrue(summary.isFullSync)
        assertEquals(1, harness.lockEntries)
        // Rows (outbox, dashboard, custom fields, devices + prune + watermark, device types,
        // directory + excluded-endpoint prune, models + prune + watermarks, rack elevations,
        // image attachments) ...
        assertEquals(expectedInventory(null), harness.sideA.inventory())
        // ... and files (rack SVGs, cable-trace SVGs, topology, media).
        assertEquals(expectedFiles(null), harness.filesOf(DIR_A))
        assertEquals(11, harness.filesOf(DIR_A).size)
        assertEquals(listOf(7), harness.cursorRecords)
    }

    @Test
    fun `an undisturbed full pass records its success, summary and full-sync time`() = runTest {
        val (harness, result) = undisturbed()

        assertTrue(result.isSuccess)
        assertNotNull(harness.settings.lastSuccessfulSyncAt.value)
        assertNull(harness.settings.syncIssue.value)
        val summary = harness.settings.lastSyncSummary.value
        assertNotNull(summary)
        assertTrue(summary!!.isFullSync)
        // Devices (2) plus the generic objects of racks, cables and sites (5).
        assertEquals(7, summary.itemsRefreshed)
        assertTrue(harness.settings.lastFullSyncAt > 0L)
    }

    // NBC-502: one missing file must not keep the sync from ever counting as done.
    @Test
    fun `a file that cannot be downloaded is reported but the pass still succeeds`() = runTest {
        val harness = FullPassHarness(root)
        harness.seedBothServers()
        harness.log.onCall = { if (it.kind == "download") throw IOException("no such file") }

        val summary = harness.runPass().getOrThrow()

        assertTrue(summary.warnings.isNotEmpty())
        assertNotNull(harness.settings.syncIssue.value)
        assertNotNull(harness.settings.lastSuccessfulSyncAt.value)
        assertTrue(harness.settings.lastFullSyncAt > 0L)
    }

    @Test
    fun `inventory that cannot be refreshed still keeps the pass from succeeding`() = runTest {
        val harness = FullPassHarness(root)
        harness.seedBothServers()
        harness.log.onCall = {
            if (it.url == RACKS_PATH && it.query["limit"] == "200") error("racks are broken")
        }

        harness.runPass()

        assertNotNull(harness.settings.syncIssue.value)
        assertNull(harness.settings.lastSuccessfulSyncAt.value)
        assertEquals(0L, harness.settings.lastFullSyncAt)
    }

    @Test
    fun `every request of every step carries the pass's pin`() = runTest {
        val (harness, _) = undisturbed()

        assertTrue(harness.log.calls.isNotEmpty())
        assertTrue(harness.log.calls.all { it.pin == harness.a })
        for (step in Step.values()) {
            val calls = harness.log.calls.filter(step.matches)
            assertTrue("$step made no request", calls.isNotEmpty())
            assertTrue("$step: ${calls.map { it.pin }}", calls.all { it.pin == harness.a })
        }
    }

    @Test
    fun `an undisturbed full pass leaves the other server's cache and directory untouched`() =
        runTest {
            val (harness, _) = undisturbed()

            assertEquals(SEED_TOKENS, harness.sideB.inventory())
            assertTrue(harness.filesOf(DIR_B).isEmpty())
            val directoryA = File(root, "files/offline-attachments/$DIR_A")
            assertTrue(harness.allFiles().all { it.parentFile == directoryA })
        }
}

/** A switch injected into each step of the pass in turn (see [Step]). */
@RunWith(Parameterized::class)
internal class OfflineSyncSwitchDuringStepTest(private val step: Step) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun steps(): List<Array<Any>> = Step.values().map { arrayOf<Any>(it) }
    }

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("offline-sync-switch-step").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `a switch during the step aborts the pass without touching the new server`() = runTest {
        val harness = FullPassHarness(root)
        harness.seedBothServers()
        // B differs from A (own devices, racks, media, elevations and a cached SVG), so a gating
        // read that followed the active server would decide differently.
        harness.sideB.seedDistinct()
        harness.files
            .writeToPersistent(
                "rack-elevation:1:front",
                "diagram.svg",
                "<svg/>",
                File(root, "files/offline-attachments/$DIR_B"),
            )
            .getOrThrow()
        val bInventory = harness.sideB.inventory()
        val bFiles = harness.filesOf(DIR_B)
        val fired = AtomicBoolean(false)
        harness.log.onCall = { call ->
            if (step.matches(call) && fired.compareAndSet(false, true)) harness.switchToB()
        }

        val result = harness.runPass()

        assertTrue("the switch was never injected", fired.get())
        // The pass ends at the next boundary as a switch, not as a sync failure.
        assertTrue(
            result.exceptionOrNull().toString(),
            result.exceptionOrNull() is ActiveServerChangedException,
        )
        assertEquals(1, harness.lockEntries)
        // a) every request, also the ones after the switch, went to the pass's server.
        assertTrue(
            harness.log.calls.map { it.pin }.toString(),
            harness.log.calls.all { it.pin == harness.a },
        )
        // b) nothing was written to B: rows and directory.
        assertEquals(bInventory, harness.sideB.inventory())
        assertEquals(bFiles, harness.filesOf(DIR_B))
        val directoryA = File(root, "files/offline-attachments/$DIR_A")
        val directoryB = File(root, "files/offline-attachments/$DIR_B")
        assertTrue(
            harness.allFiles().all { it.parentFile == directoryA || it.parentFile == directoryB }
        )
        // c) A has the steps before and the in-flight item(s) of this step, nothing later.
        assertEquals(expectedInventory(step), harness.sideA.inventory())
        assertEquals(expectedFiles(step), harness.filesOf(DIR_A))
        assertEquals(expectedCursors(step), harness.cursorRecords)
        // c) nothing was recorded for the (now active) server.
        assertNull(harness.settings.lastSuccessfulSyncAt.value)
        assertNull(harness.settings.lastSyncSummary.value)
        assertNull(harness.settings.syncIssue.value)
        assertEquals(0L, harness.settings.lastFullSyncAt)
    }
}
