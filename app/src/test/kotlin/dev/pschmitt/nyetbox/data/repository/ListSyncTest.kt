package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** NBC-457/458/464: paging by returned rows, completeness, retries and pending-row protection. */
class ListSyncTest {
    private val endpoint = "api/dcim/sites/"

    private fun repository(
        api: GenericNetBoxApi,
        dao: FakeNetBoxObjectDao = FakeNetBoxObjectDao(),
    ) = GenericObjectRepository(api, dao, Json, SyncIssueReporter())

    @Test
    fun `offset advances by the rows returned when the server caps the page size`() = runTest {
        // The caller asks for 200 per page, the server hands out at most 3.
        val api = PagingApi(total = 8, serverCap = 3)

        val stats = repository(api).syncAllWithStats(endpoint, pageSize = 200).getOrThrow()

        assertEquals(listOf(0, 3, 6), api.offsets)
        assertEquals(8, stats.fetched)
        assertEquals(8, stats.upserted)
        assertEquals(8, stats.reportedCount)
        assertTrue(stats.isComplete)
    }

    @Test
    fun `a walk that stops short is reported incomplete so it can never prune`() = runTest {
        // The server claims 10 rows but the walk ends after one page with no `next` link.
        val api = PagingApi(total = 10, serverCap = 4, truncateAfterPages = 1)

        val stats = repository(api).syncAllWithStats(endpoint).getOrThrow()

        assertEquals(4, stats.fetched)
        assertEquals(10, stats.reportedCount)
        assertFalse(stats.isComplete)
        assertFalse(
            "short walk must not prune",
            dev.pschmitt.nyetbox.sync.shouldPruneAfterFetch(wasFullFetch = true, stats = stats),
        )
    }

    @Test
    fun `a timed out page is retried once with a smaller limit`() = runTest {
        val api =
            PagingApi(total = 5, serverCap = 1000, failFirstLargeRequestWith = IOException("t/o"))

        val stats = repository(api).syncAllWithStats(endpoint, pageSize = 200).getOrThrow()

        assertEquals(listOf(200, RETRY_PAGE_SIZE), api.limits.take(2))
        assertEquals(5, stats.fetched)
    }

    @Test
    fun `an http error is not retried and fails the walk`() = runTest {
        val api =
            PagingApi(
                total = 5,
                serverCap = 1000,
                failFirstLargeRequestWith =
                    HttpException(Response.error<JsonObject>(500, "x".toResponseBody())),
            )

        val result = repository(api).syncAllWithStats(endpoint, pageSize = 200)

        assertTrue(result.isFailure)
        assertEquals(1, api.limits.size)
    }

    @Test
    fun `sync never overwrites a row with a pending local change`() = runTest {
        val dao = FakeNetBoxObjectDao().apply { pending = setOf(endpoint to 1) }
        val api = PagingApi(total = 1, serverCap = 10)

        repository(api, dao).syncAllWithStats(endpoint).getOrThrow()

        assertNull("pending id 1 must not be written", dao.last)
    }

    @Test
    fun `a 404 on refresh drops the cached object unless it has a pending change`() = runTest {
        val api = PagingApi(total = 0, serverCap = 10, getFails = notFound())
        val dao = FakeNetBoxObjectDao()
        val repo = repository(api, dao)
        repo.cacheLocalObject(endpoint, JsonObject(mapOf("id" to JsonPrimitive(7))))
        assertEquals(7, dao.last!!.id)

        assertTrue(repo.refreshObject(endpoint, 7).isFailure)
        assertNull(dao.last)

        repo.cacheLocalObject(endpoint, JsonObject(mapOf("id" to JsonPrimitive(8))))
        dao.pending = setOf(endpoint to 8)
        assertTrue(repo.refreshObject(endpoint, 8).isFailure)
        assertEquals("pending row survives a 404", 8, dao.last!!.id)
    }

    @Test
    fun `status helpers classify filter rejection and permanent failures`() {
        fun http(code: Int) = HttpException(Response.error<JsonObject>(code, "".toResponseBody()))
        assertTrue(http(400).isFilterRejection())
        assertTrue(http(422).isFilterRejection())
        assertFalse(http(500).isFilterRejection())
        assertFalse(IOException().isFilterRejection())
        assertEquals(403, http(403).permanentHttpCode())
        assertEquals(404, http(404).permanentHttpCode())
        assertNull(http(500).permanentHttpCode())
        assertNull(IOException().permanentHttpCode())
        assertTrue(isRetryableHttpStatus(503))
        assertTrue(isRetryableHttpStatus(429))
        assertFalse(isRetryableHttpStatus(400))
    }

    private fun notFound() = HttpException(Response.error<JsonObject>(404, "".toResponseBody()))
}

/** A list endpoint with [total] rows, a per-page cap, and optional truncation/failure. */
private class PagingApi(
    private val total: Int,
    private val serverCap: Int,
    private val truncateAfterPages: Int = Int.MAX_VALUE,
    private val failFirstLargeRequestWith: Throwable? = null,
    private val getFails: Throwable? = null,
) : GenericNetBoxApi {
    val offsets = mutableListOf<Int>()
    val limits = mutableListOf<Int>()
    private var failed = false

    override suspend fun listObjects(
        url: String,
        query: Map<String, String>,
        server: ServerPin?,
    ): PagedResponseDto<JsonObject> {
        val limit = query.getValue("limit").toInt()
        val offset = query.getValue("offset").toInt()
        limits += limit
        if (failFirstLargeRequestWith != null && !failed) {
            failed = true
            throw failFirstLargeRequestWith
        }
        offsets += offset
        val size = minOf(limit, serverCap, total - offset).coerceAtLeast(0)
        val results =
            (offset until offset + size).map { JsonObject(mapOf("id" to JsonPrimitive(it + 1))) }
        val hasMore = offset + size < total && offsets.size < truncateAfterPages
        return PagedResponseDto(
            count = total,
            next = if (hasMore) "next" else null,
            results = results,
        )
    }

    override suspend fun getObject(url: String, server: ServerPin?): JsonObject =
        getFails?.let { throw it } ?: error("unused")

    override suspend fun getAuthenticationCheck(server: ServerPin?): JsonObject = error("unused")

    override suspend fun getApiRoot(server: ServerPin?): Map<String, String> = error("unused")

    override suspend fun getUrlMap(url: String, server: ServerPin?): Map<String, String> =
        error("unused")

    override suspend fun getObjectOptions(url: String, server: ServerPin?): JsonObject =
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

    override suspend fun getJsonArray(url: String, server: ServerPin?): JsonArray = error("unused")

    override suspend fun getSvg(url: String, server: ServerPin?): ResponseBody = error("unused")
}
