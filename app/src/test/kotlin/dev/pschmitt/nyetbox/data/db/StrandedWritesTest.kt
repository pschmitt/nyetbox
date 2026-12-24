package dev.pschmitt.nyetbox.data.db

import dev.pschmitt.nyetbox.data.repository.FakePendingEditDao
import dev.pschmitt.nyetbox.data.repository.FakeServerDaos
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.sync.MemDeviceDao
import dev.pschmitt.nyetbox.sync.MemObjectDao
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** NBC-511: changes a first run left in the unconfigured database. */
class StrandedWritesTest {
    private class Side {
        val objects = MemObjectDao()
        val pending = FakePendingEditDao().also { it.cacheSink = objects }
        val daos = FakeServerDaos(pending = pending, objects = objects, devices = MemDeviceDao())
    }

    private val devices = "api/dcim/devices/"
    private val journal = "api/extras/journal-entries/"
    private val source = Side()
    private val target = Side()
    private val home = profile("home", "https://netbox.example.org")
    private val lab = profile("lab", "https://lab.example.org/netbox")

    private fun profile(id: String, baseUrl: String) =
        ServerProfile(
            id = id,
            displayName = id,
            baseUrl = baseUrl,
            token = "token",
            cacheDatabaseName = "nyetbox-$id.db",
            cacheNamespace = id,
        )

    private fun edit(
        id: Int = 1,
        server: String = "http://netbox.example.org",
        state: String = PendingEditEntity.QUEUED,
        name: String = "renamed",
        createdAt: Long = 1L,
    ): PendingEditEntity {
        val base = """{"id":$id,"url":"$server/api/dcim/devices/$id/","name":"old"}"""
        return PendingEditEntity(
            endpointPath = devices,
            id = id,
            baseJson = base,
            localJson = base.replace("old", name),
            patchJson = """{"name":"$name"}""",
            state = state,
            serverJson = null,
            createdAt = createdAt,
        )
    }

    private fun create() =
        PendingEditEntity(
            endpointPath = journal,
            id = -5,
            baseJson = "{}",
            localJson = """{"id":-5,"comments":"seen"}""",
            patchJson = """{"comments":"seen"}""",
            state = PendingEditEntity.CREATE_QUEUED,
            serverJson = null,
            createdAt = 2L,
        )

    private fun cached(path: String, id: Int, json: String) =
        NetBoxObjectEntity(
            endpointPath = path,
            id = id,
            display = "object",
            secondaryLine = null,
            json = json,
            syncedAt = 1L,
        )

    private suspend fun owner(vararg profiles: ServerProfile) =
        strandedWritesOwner(source.daos, profiles.toList())

    @Test
    fun `an edit belongs to the only profile with its address`() = runTest {
        source.pending.upsert(edit())

        assertEquals(home, owner(lab, home))
    }

    @Test
    fun `a server below a path is told apart from its host`() = runTest {
        source.pending.upsert(edit(server = "https://lab.example.org:443/netbox"))

        assertEquals(lab, owner(home, lab))
        assertNull(owner(home, profile("root", "https://lab.example.org")))
    }

    @Test
    fun `the owner is unclear without exactly one match`() = runTest {
        assertNull(owner(home))

        source.pending.upsert(edit())
        assertNull(owner(lab))
        assertNull(owner(home, home.copy(id = "again")))

        source.pending.upsert(edit(id = 2, server = "https://lab.example.org/netbox"))
        assertNull(owner(home, lab))
    }

    @Test
    fun `a create is only assigned if everything cached next to it agrees`() = runTest {
        source.pending.upsert(create())
        assertNull(owner(home))

        source.objects.upsert(
            cached(journal, 9, """{"url":"https://netbox.example.org/api/extras/x/9/"}""")
        )
        assertEquals(home, owner(home, lab))

        source.objects.upsert(
            cached(journal, 10, """{"url":"https://lab.example.org/netbox/api/extras/x/10/"}""")
        )
        assertNull(owner(home, lab))
    }

    @Test
    fun `every kind of unsent change moves once`() = runTest {
        val placeholder = cached(journal, -5, """{"id":-5,"comments":"seen"}""")
        source.objects.upsert(placeholder)
        val rows =
            listOf(
                edit(),
                create(),
                edit(id = 3, state = PendingEditEntity.CONFLICT),
                edit(id = 4, state = PendingEditEntity.REJECTED),
                edit(id = 5, state = PendingEditEntity.DELETE_QUEUED),
            )
        rows.forEach { source.pending.upsert(it) }
        target.objects.upsert(cached(devices, 5, "{}"))

        assertEquals(5, moveStrandedWrites(source.daos, target.daos))

        rows.forEach { assertEquals(it, target.pending.get(it.endpointPath, it.id)) }
        rows.forEach { assertNull(source.pending.get(it.endpointPath, it.id)) }
        assertEquals(placeholder, target.objects.getById(journal, -5))
        assertNull(target.objects.getById(devices, 5))

        // Sent in the meantime: a second start must not bring anything back.
        rows.forEach { target.pending.delete(it.endpointPath, it.id) }
        assertEquals(0, moveStrandedWrites(source.daos, target.daos))
        assertNull(target.pending.get(devices, 1))
    }

    @Test
    fun `a newer change to the same object stays, and the old one is not lost`() = runTest {
        val newer = edit(name = "newer", createdAt = 50L)
        source.pending.upsert(edit())
        target.pending.upsert(newer)

        assertEquals(0, moveStrandedWrites(source.daos, target.daos))

        assertEquals(newer, target.pending.get(devices, 1))
        assertNotNull(source.pending.get(devices, 1))
    }

    @Test
    fun `an interrupted move is finished without a duplicate`() = runTest {
        source.pending.upsert(edit())
        target.pending.upsert(edit())

        assertEquals(0, moveStrandedWrites(source.daos, target.daos))

        assertEquals(edit(), target.pending.get(devices, 1))
        assertNull(source.pending.get(devices, 1))
    }
}
