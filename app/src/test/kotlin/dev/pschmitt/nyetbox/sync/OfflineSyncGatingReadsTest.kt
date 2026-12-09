package dev.pschmitt.nyetbox.sync

import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.api.dto.NestedRefDto
import dev.pschmitt.nyetbox.data.db.DeviceTypeEntity
import dev.pschmitt.nyetbox.data.db.ImageAttachmentEntity
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import dev.pschmitt.nyetbox.data.repository.toEntity
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NBC-500: the reads a sync pass uses to decide what to fetch, download or prune are made through
 * the pass's captured token, so a switch just before the read cannot change the decision. Each test
 * gives A and B different caches, captures A, switches to B and reads: the token answers from A,
 * the unpinned read (what the pass used before) from B. The pass-level cases are
 * [OfflineSyncSwitchDuringStepTest], which seeds B with different data too.
 */
internal class OfflineSyncGatingReadsTest {
    private lateinit var root: File
    private lateinit var h: FullPassHarness

    @Before
    fun setUp() {
        root = Files.createTempDirectory("offline-sync-gating").toFile()
        h = FullPassHarness(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val now
        get() = System.currentTimeMillis()

    /** Captures A, then switches to B: the read that follows is "just after the switch". */
    private fun captureAThenSwitch() = h.guard.capture().also { h.switchToB() }

    @Test
    fun `hasQueuedMutations decides from the pass's outbox`() = runTest {
        h.sideA.pending.upsert(queuedDeviceEdit())
        val pass = captureAThenSwitch()

        assertTrue(h.pendingEditRepository.hasQueuedMutations(pass))
        assertFalse(h.pendingEditRepository.hasQueuedMutations())
    }

    @Test
    fun `cachedDevices and countChangedInRack read the pass's devices`() = runTest {
        h.sideA.devices.upsert(
            DeviceDto(id = 1, name = "a", rack = NestedRefDto(id = 1)).toEntity()
        )
        h.sideB.devices.upsert(
            DeviceDto(id = 2, name = "b", rack = NestedRefDto(id = 2)).toEntity()
        )
        val pass = captureAThenSwitch()

        assertEquals(listOf(1), h.deviceRepository.cachedDevices(pass).map { it.id })
        assertEquals(listOf(2), h.deviceRepository.cachedDevices().map { it.id })
        assertEquals(1, h.deviceRepository.countChangedInRack(1, 0L, pass))
        assertEquals(0, h.deviceRepository.countChangedInRack(1, 0L))
    }

    @Test
    fun `cachedObjects and cachedMediaAttachments read the pass's objects`() = runTest {
        h.sideA.objects.upsert(
            NetBoxObjectEntity(RACKS_PATH, 1, "a", null, """{"image":"${NB}media/a.png"}""", now)
        )
        h.sideB.objects.upsert(
            NetBoxObjectEntity(RACKS_PATH, 2, "b", null, """{"image":"${NB}media/b.png"}""", now)
        )
        val pass = captureAThenSwitch()

        assertEquals(
            listOf(1),
            h.genericObjectRepository.cachedObjects(RACKS_PATH, pass).map { it.id },
        )
        assertEquals(
            listOf(2),
            h.genericObjectRepository.cachedObjects(RACKS_PATH).map { it.id },
        )
        assertEquals(
            listOf("${NB}media/a.png"),
            h.genericObjectRepository.cachedMediaAttachments(pass).map { it.url },
        )
        assertEquals(
            listOf("${NB}media/b.png"),
            h.genericObjectRepository.cachedMediaAttachments().map { it.url },
        )
    }

    @Test
    fun `hasCached decides from the pass's rack elevations`() = runTest {
        h.sideA.elevations.upsertAll(
            listOf(RackElevationEntity(1, "front", "U1", 1.0, null, null, false, now))
        )
        val pass = captureAThenSwitch()

        assertTrue(h.rackElevationRepository.hasCached(1, pass))
        assertFalse(h.rackElevationRepository.hasCached(1))
    }

    @Test
    fun `cachedAll of device types and image attachments read the pass's cache`() = runTest {
        h.sideA.deviceTypes.upsert(DeviceTypeEntity(10, "a", null, null, now))
        h.sideB.deviceTypes.upsert(DeviceTypeEntity(66, "b", null, null, now))
        h.sideA.imageAttachments.upsertAll(listOf(attachment(1)))
        h.sideB.imageAttachments.upsertAll(listOf(attachment(5)))
        val pass = captureAThenSwitch()

        assertEquals(listOf(10), h.deviceTypeRepository.cachedAll(pass).map { it.id })
        assertEquals(listOf(66), h.deviceTypeRepository.cachedAll().map { it.id })
        assertEquals(listOf(1), h.imageAttachmentRepository.cachedAll(pass).map { it.id })
        assertEquals(listOf(5), h.imageAttachmentRepository.cachedAll().map { it.id })
    }

    @Test
    fun `isCached decides from the pass's namespace directory, either way round`() = runTest {
        val directoryA = File(root, "files/offline-attachments/$DIR_A")
        val directoryB = File(root, "files/offline-attachments/$DIR_B")
        // A has the diagram B lacks, B has the one A lacks.
        h.files.writeToPersistent("only-a", "diagram.svg", "<svg/>", directoryA).getOrThrow()
        h.files.writeToPersistent("only-b", "diagram.svg", "<svg/>", directoryB).getOrThrow()
        val pass = captureAThenSwitch()

        assertTrue(h.svgDiagramRepository.isCached("only-a", pass))
        assertFalse(h.svgDiagramRepository.isCached("only-b", pass))
        assertFalse(h.svgDiagramRepository.isCached("only-a"))
        assertTrue(h.svgDiagramRepository.isCached("only-b"))
    }

    private fun attachment(id: Int) =
        ImageAttachmentEntity(
            id = id,
            objectType = "dcim.device",
            objectId = 1,
            name = null,
            display = null,
            imageUrl = null,
            description = null,
            imageHeight = null,
            imageWidth = null,
            created = null,
            lastUpdated = null,
            syncedAt = now,
        )

    private companion object {
        const val DIR_A = "ns-a"
        const val DIR_B = "ns-b"
    }
}
