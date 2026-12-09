package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.TestText
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NBC-497: the outbox flush ([PendingEditRepository.syncPending]) is one pass bound to the server
 * it started for - pinned requests, writes through that server's database, ended by a switch.
 */
class PendingEditSyncSwitchTest {
    private val json = Json
    private val devices = "api/dcim/devices/"
    private val a = ServerPin("a")
    private val b = ServerPin("b")

    private class Side {
        val pending = FakePendingEditDao()
        val objects = FakeNetBoxObjectDao().also { pending.cacheSink = it }
        val daos = FakeServerDaos(pending = pending, objects = objects)
    }

    private fun serverJson() =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(1),
                "display" to JsonPrimitive("device"),
                "name" to JsonPrimitive("device"),
                "last_updated" to JsonPrimitive("v1"),
            )
        )

    private fun queuedEdit(id: Int): PendingEditEntity {
        val base = serverJson().toString()
        return PendingEditEntity(
            endpointPath = devices,
            id = id,
            baseJson = base,
            localJson = base,
            patchJson = """{"name":"renamed-$id"}""",
            state = PendingEditEntity.QUEUED,
            serverJson = null,
            createdAt = 1L,
        )
    }

    private fun repository(
        api: FakeApi,
        activeDao: FakePendingEditDao,
        activeObjects: FakeNetBoxObjectDao,
        guard: SwitchableServerGuard,
    ): PendingEditRepository {
        val reporter = SyncIssueReporter()
        return PendingEditRepository(
            api,
            activeDao,
            GenericObjectRepository(api, activeObjects, json, reporter),
            json,
            reporter,
            TestText,
            guard,
        )
    }

    @Test
    fun `a switch mid-pass ends the pass without touching the new server`() = runTest {
        val sideA = Side()
        val sideB = Side()
        val guard = SwitchableServerGuard(sideA.daos, a)
        sideA.pending.upsert(queuedEdit(1))
        sideA.pending.upsert(queuedEdit(2))
        val api = FakeApi(serverJson())
        // The user switches to B while the first item's request is in flight.
        var switched = false
        api.onRequest = {
            if (!switched) {
                switched = true
                guard.switchTo(sideB.daos, b)
            }
        }
        // The injected DAOs stand in for DynamicDaoProxy, which resolves to the now-active B.
        val repository = repository(api, sideB.pending, sideB.objects, guard)

        val result = repository.syncPending()

        // The in-flight item completed on A: pinned requests, A's outbox and A's cache.
        assertEquals(listOf(a, a), api.pinsSeen)
        assertEquals(1, result.reconciliation.edited.size)
        assertEquals(1, sideA.pending.getQueuedEdits().size)
        assertNotNull(sideA.objects.last)
        // The pass ended at the step boundary: the second item was never sent anywhere.
        assertTrue(result.retryableFailure is ActiveServerChangedException)
        // B saw nothing: no outbox row, no cache row, no request.
        assertTrue(sideB.pending.getQueuedAndRejected().isEmpty())
        assertNull(sideB.objects.last)

        // The next pass starts normally for B, and leaves A's remaining row alone.
        api.onRequest = {}
        sideB.pending.upsert(queuedEdit(5))
        val next = repository.syncPending()

        assertNull(next.retryableFailure)
        assertEquals(listOf(a, a, b, b), api.pinsSeen)
        assertNull(sideB.pending.get(devices, 5))
        assertEquals(1, sideA.pending.getQueuedEdits().size)
    }

    @Test
    fun `a pass captured for a server that is no longer active sends nothing`() = runTest {
        val sideA = Side()
        val sideB = Side()
        val guard = SwitchableServerGuard(sideA.daos, a)
        sideA.pending.upsert(queuedEdit(1))
        val api = FakeApi(serverJson())
        val repository = repository(api, sideB.pending, sideB.objects, guard)
        val pass = guard.capture()
        guard.switchTo(sideB.daos, b)

        val result = repository.syncPending(pass)

        assertTrue(api.pinsSeen.isEmpty())
        assertTrue(result.retryableFailure is ActiveServerChangedException)
        assertEquals(1, sideA.pending.getQueuedEdits().size)
    }

    @Test
    fun `a pinned server that was removed keeps the row queued and reports the switch`() = runTest {
        val sideA = Side()
        val guard = SwitchableServerGuard(sideA.daos, a)
        sideA.pending.upsert(queuedEdit(1))
        val api =
            FakeApi(
                serverJson(),
                failures = mapOf(FakeApiOperation.Get to ServerChangedIOException("removed")),
            )
        val repository = repository(api, sideA.pending, sideA.objects, guard)

        val result = repository.syncPending()

        assertTrue(result.retryableFailure is ActiveServerChangedException)
        assertEquals(PendingEditEntity.QUEUED, sideA.pending.get(devices, 1)?.state)
    }

    @Test
    fun `every request of an undisturbed pass carries the captured pin`() = runTest {
        val sideA = Side()
        val guard = SwitchableServerGuard(sideA.daos, a)
        sideA.pending.upsert(queuedEdit(1))
        sideA.pending.upsert(queuedEdit(2))
        val api = FakeApi(serverJson())
        val repository = repository(api, sideA.pending, sideA.objects, guard)

        val result = repository.syncPending()

        assertNull(result.retryableFailure)
        assertEquals(2, result.reconciliation.edited.size)
        assertEquals(List(4) { a }, api.pinsSeen)
    }
}
