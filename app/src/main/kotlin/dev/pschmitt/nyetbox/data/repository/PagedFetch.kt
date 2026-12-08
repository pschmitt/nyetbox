package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import java.io.IOException
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import timber.log.Timber

/** The page size a list call is retried with after a timeout/IO failure (NBC-464). */
internal const val RETRY_PAGE_SIZE = 50

/**
 * Outcome of a full or filtered list walk (NBC-457).
 *
 * @property upserted rows actually written to the cache (summaries without a numeric id and rows
 *   with a pending local change are not counted).
 * @property fetched rows the server returned, regardless of whether they were cacheable.
 * @property reportedCount the server's own `count` for the walked query (from the last page).
 */
data class ListSyncStats(val upserted: Int, val fetched: Int, val reportedCount: Int) {
    /**
     * Whether the walk saw everything the server reported. Only then is it safe to treat rows that
     * were not touched as deleted server-side: a short or partial walk must never prune.
     */
    val isComplete: Boolean
        get() = fetched >= reportedCount
}

/**
 * Fetches one list page. A transient I/O failure (timeout, dropped connection) is retried once with
 * a smaller [RETRY_PAGE_SIZE] limit, since a huge page is the most common reason a slow server
 * times out (NBC-464). HTTP errors and cancellation are never retried here.
 */
internal suspend fun <T> fetchPageWithRetry(
    limit: Int,
    fetch: suspend (limit: Int) -> PagedResponseDto<T>,
): PagedResponseDto<T> =
    try {
        fetch(limit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: IOException) {
        val smaller = minOf(limit, RETRY_PAGE_SIZE)
        Timber.w(error, "List page failed, retrying once with limit %d", smaller)
        fetch(smaller)
    }

/** HTTP statuses that mean the server rejected the (filtered) query itself (NBC-464). */
internal fun Throwable.isFilterRejection(): Boolean =
    this is HttpException && (code() == 400 || code() == 422)

/** HTTP statuses that will not fix themselves on retry for a list endpoint (NBC-463). */
internal fun Throwable.permanentHttpCode(): Int? =
    (this as? HttpException)?.code()?.takeIf { it == 401 || it == 403 || it == 404 }
