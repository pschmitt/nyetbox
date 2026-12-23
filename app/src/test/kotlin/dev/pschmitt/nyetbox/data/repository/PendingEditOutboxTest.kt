package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** NBC-459/460/461/465: outbox rejection, idempotent creates, races and atomic cache writes. */
class PendingEditOutboxTest {
    private val json = Json
    private val devices = "api/dcim/devices/"
    private val interfaces = "api/dcim/interfaces/"

    private fun repository(
        api: FakeApi,
        pending: FakePendingEditDao,
        objectDao: FakeNetBoxObjectDao,
        reporter: SyncIssueReporter = SyncIssueReporter(),
    ): PendingEditRepository {
        pending.cacheSink = objectDao
        return PendingEditRepository(
            api,
            pending,
            GenericObjectRepository(api, objectDao, json, reporter),
            json,
            reporter,
            TestText,
        )
    }

    private fun http(code: Int, body: String = "bad request body") =
        HttpException(
            Response.error<JsonObject>(code, body.toResponseBody("application/json".toMediaType()))
        )

    private fun server(name: String, version: String = "v1"): JsonObject =
        JsonObject(
            mapOf(
                "id" to JsonPrimitive(1),
                "display" to JsonPrimitive(name),
                "name" to JsonPrimitive(name),
                "last_updated" to JsonPrimitive(version),
            )
        )

    private fun body(vararg pairs: Pair<String, Any>) =
        JsonObject(
            pairs.associate { (key, value) ->
                key to
                    when (value) {
                        is Int -> JsonPrimitive(value)
                        else -> JsonPrimitive(value.toString())
                    }
            }
        )

    @Test
    fun `a permanently refused create is rejected with the error and never retried`() = runTest {
        val api = FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to http(400)))
        val pending = FakePendingEditDao()
        val reporter = SyncIssueReporter()
        val repository = repository(api, pending, FakeNetBoxObjectDao(), reporter)
        repository.submitCreate(devices, body("name" to "dup"), offline = true)

        val first = repository.syncPending()

        assertNull(first.retryableFailure)
        val rejected = pending.getQueuedAndRejected().single()
        assertEquals(PendingEditEntity.REJECTED, rejected.state)
        assertTrue(rejected.errorMessage!!.startsWith("HTTP 400"))
        assertTrue(rejected.errorMessage!!.contains("bad request body"))
        assertEquals(PendingEditEntity.CREATE_QUEUED, rejected.originalKind)
        assertFalse(repository.hasQueuedMutations())
        val report = reporter.drain(TestText).single()
        assertTrue(report.contains("rejected"))
        // NBC-507: the object's type and name, not its API path.
        assertTrue(report, report.contains("dup"))
        assertFalse(report, report.contains("api/"))

        repository.syncPending()
        assertEquals("a rejected row must never be retried", 1, api.createCalls)
    }

    // NBC-507
    @Test
    fun `a rejected change can be sent again`() = runTest {
        val pending = FakePendingEditDao()
        val objectDao = FakeNetBoxObjectDao()
        val refusing = FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to http(403)))
        repository(refusing, pending, objectDao).run {
            submitCreate(devices, body("name" to "dup"), offline = true)
            syncPending()
        }
        val rejected = pending.getQueuedAndRejected().single()
        val api = FakeApi(server("x"))
        val repository = repository(api, pending, objectDao)

        assertTrue(repository.retryRejected(rejected))

        val queued = pending.getQueuedCreates().single()
        assertNull(queued.errorMessage)
        assertFalse("only a rejected change can be retried", repository.retryRejected(queued))
        assertNull(repository.syncPending().retryableFailure)
        assertEquals(1, api.createCalls)
        assertTrue(pending.getQueuedAndRejected().isEmpty())
    }

    @Test
    fun `reverting a rejected create discards it and its local placeholder`() = runTest {
        val api = FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to http(400)))
        val pending = FakePendingEditDao()
        val objectDao = FakeNetBoxObjectDao()
        val repository = repository(api, pending, objectDao)
        repository.submitCreate(devices, body("name" to "dup"), offline = true)
        repository.syncPending()
        val rejected = pending.getQueuedAndRejected().single()

        repository.revertPending(rejected)

        assertTrue(pending.getQueuedAndRejected().isEmpty())
        assertNull(objectDao.last)
    }

    @Test
    fun `a rejected edit keeps the local view and a rejected delete restores the object`() =
        runTest {
            val pending = FakePendingEditDao()
            val objectDao = FakeNetBoxObjectDao()
            val api =
                FakeApi(
                    server("server"),
                    failures = mapOf(FakeApiOperation.Delete to http(409, "still in use")),
                )
            val repository = repository(api, pending, objectDao)
            repository.deleteObject(devices, 1, offline = true)
            // The object is hidden while the DELETE is queued.
            assertNull(objectDao.last)
            pending.upsert(pending.get(devices, 1)!!.copy(baseJson = server("server").toString()))

            repository.syncPending()

            val rejected = pending.get(devices, 1)!!
            assertEquals(PendingEditEntity.REJECTED, rejected.state)
            assertEquals(PendingEditEntity.DELETE_QUEUED, rejected.originalKind)
            assertTrue(rejected.errorMessage!!.contains("still in use"))
            assertNotNull("rejected delete brings the object back", objectDao.last)
        }

    @Test
    fun `a transient server error keeps the row queued and stops the run`() = runTest {
        val api = FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to http(503)))
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())
        repository.submitCreate(devices, body("name" to "n"), offline = true)

        val result = repository.syncPending()

        assertNotNull(result.retryableFailure)
        assertEquals(PendingEditEntity.CREATE_QUEUED, pending.getQueuedCreates().single().state)
    }

    @Test
    fun `a created parent id is rewritten in the queued dependent create`() = runTest {
        val api = FakeApi(server("x"))
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())
        val parent =
            repository.submitCreate(devices, body("name" to "parent"), offline = true).getOrThrow()
        val parentLocalId = (parent.objectJson["id"] as JsonPrimitive).content.toInt()
        repository.submitCreate(
            interfaces,
            body("name" to "eth0", "device" to parentLocalId),
            offline = true,
        )

        val result = repository.syncPending()

        assertNull(result.retryableFailure)
        assertEquals(2, result.reconciliation.created.size)
        assertTrue(pending.getQueuedAndRejected().isEmpty())
        // FakeApi hands out 101 to the first create (the parent).
        assertEquals(JsonPrimitive(101), api.lastCreate!!["device"])
    }

    @Test
    fun `a create depending on a rejected create is itself rejected with a clear message`() =
        runTest {
            val api = FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to http(400)))
            val pending = FakePendingEditDao()
            val repository = repository(api, pending, FakeNetBoxObjectDao())
            val parent =
                repository
                    .submitCreate(devices, body("name" to "parent"), offline = true)
                    .getOrThrow()
            val parentLocalId = (parent.objectJson["id"] as JsonPrimitive).content.toInt()
            repository.submitCreate(
                interfaces,
                body("name" to "eth0", "device" to parentLocalId),
                offline = true,
            )

            repository.syncPending()

            val rows = pending.getQueuedAndRejected()
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.state == PendingEditEntity.REJECTED })
            assertTrue(rows.any { it.errorMessage!!.contains("Depends on a queued create") })
            assertEquals("the dependent must not be POSTed", 1, api.createCalls)
        }

    @Test
    fun `a create whose response was lost is reconciled by lookup instead of re-posted`() =
        runTest {
            val api =
                FakeApi(
                    server("x"),
                    failures = mapOf(FakeApiOperation.Create to IOException("lost")),
                )
            val pending = FakePendingEditDao()
            val repository = repository(api, pending, FakeNetBoxObjectDao())
            repository.submitCreate(devices, body("name" to "once"), offline = true)

            // First attempt: the POST "reaches" the server but the response never comes back.
            val first = repository.syncPending()
            assertNotNull(first.retryableFailure)
            val queued = pending.getQueuedCreates().single()
            assertNotNull("in-flight marker persisted before the POST", queued.inFlightAt)

            // The server did create it.
            api.listResults =
                listOf(
                    JsonObject(mapOf("id" to JsonPrimitive(555), "name" to JsonPrimitive("once")))
                )
            val second = repository.syncPending()

            assertNull(second.retryableFailure)
            assertEquals("no second POST", 1, api.createCalls)
            assertEquals(555, second.reconciliation.created.single().id)
            assertTrue(pending.getQueuedAndRejected().isEmpty())
            assertEquals("once", api.listQueries.last()["name"])
        }

    @Test
    fun `an interrupted create with no match on the server is posted again`() = runTest {
        val api =
            FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to IOException("down")))
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())
        repository.submitCreate(devices, body("name" to "retry"), offline = true)
        repository.syncPending()

        val recovered = FakeApi(server("x"))
        val retry = repository(recovered, pending, FakeNetBoxObjectDao())
        val result = retry.syncPending()

        assertNull(result.retryableFailure)
        assertEquals(1, recovered.createCalls)
        assertTrue(pending.getQueuedAndRejected().isEmpty())
    }

    @Test
    fun `an online create that times out is queued with its in-flight marker`() = runTest {
        val api =
            FakeApi(server("x"), failures = mapOf(FakeApiOperation.Create to IOException("t/o")))
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())

        val result = repository.submitCreate(devices, body("name" to "n"), offline = false)

        assertTrue(result.getOrThrow() is CreateSubmission.Queued)
        assertNotNull(pending.getQueuedCreates().single().inFlightAt)
    }

    @Test
    fun `an edit whose patch response was lost is treated as applied`() = runTest {
        val api = FakeApi(server("old")).apply { applyThenFailPatch = true }
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())

        val result =
            repository.submitEdit(
                devices,
                1,
                server("old").toString(),
                body("name" to "new"),
            )

        assertEquals(EditSubmission.Updated, result.getOrThrow())
        assertNull(pending.get(devices, 1))
    }

    @Test
    fun `an edit hitting a server error is queued and not surfaced as a failure`() = runTest {
        val api = FakeApi(server("old"), failures = mapOf(FakeApiOperation.Patch to http(503)))
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())

        val result =
            repository.submitEdit(devices, 1, server("old").toString(), body("name" to "new"))

        assertEquals(EditSubmission.Queued, result.getOrThrow())
        assertEquals(PendingEditEntity.QUEUED, pending.get(devices, 1)!!.state)
    }

    @Test
    fun `a queued edit already present on the server is not a conflict`() = runTest {
        // The server copy has a newer last_updated (our own earlier PATCH landed) and the patched
        // value, but the row is still queued locally.
        val api = FakeApi(server("new", "v2"))
        val pending = FakePendingEditDao()
        pending.upsert(
            PendingEditEntity(
                endpointPath = devices,
                id = 1,
                baseJson = server("old", "v1").toString(),
                localJson = server("new", "v1").toString(),
                patchJson = body("name" to "new").toString(),
                state = PendingEditEntity.QUEUED,
                serverJson = null,
                createdAt = 1,
            )
        )
        val repository = repository(api, pending, FakeNetBoxObjectDao())

        val result = repository.syncPending()

        assertNull(api.lastPatch)
        assertEquals(1, result.reconciliation.edited.size)
        assertNull(pending.get(devices, 1))
    }

    @Test
    fun `a second edit made during an in-flight upload is not lost`() = runTest {
        val api = FakeApi(server("old"))
        val gate = CompletableDeferred<Unit>()
        api.patchGate = gate
        val pending = FakePendingEditDao()
        val repository = repository(api, pending, FakeNetBoxObjectDao())
        pending.upsert(
            PendingEditEntity(
                endpointPath = devices,
                id = 1,
                baseJson = server("old").toString(),
                localJson = server("first").toString(),
                patchJson = body("name" to "first").toString(),
                state = PendingEditEntity.QUEUED,
                serverJson = null,
                createdAt = 1,
            )
        )

        val upload = launch { repository.syncPending() }
        runCurrent() // the upload is now parked inside PATCH
        val second = async {
            repository.submitEdit(devices, 1, server("first").toString(), body("name" to "second"))
        }
        runCurrent()
        assertFalse("the second edit waits for the upload", second.isCompleted)
        gate.complete(Unit)
        advanceUntilIdle()
        upload.join()

        assertEquals(EditSubmission.Updated, second.await().getOrThrow())
        assertEquals("second", (api.server["name"] as JsonPrimitive).content)
        assertNull(pending.get(devices, 1))
    }
}
