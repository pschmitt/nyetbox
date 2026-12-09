package dev.pschmitt.nyetbox.data.db

import android.database.sqlite.SQLiteException
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.UserFacingError
import kotlin.coroutines.cancellation.CancellationException
import timber.log.Timber

/**
 * The DAO accessors of one cache database. [AppDatabase] implements it; tests supply fakes.
 * [DynamicDaoProxy] resolves the active database per call, whereas an [ActiveServerToken] holds one
 * fixed instance of this interface.
 */
interface CacheDaos {
    fun deviceDao(): DeviceDao

    fun netBoxModelDao(): NetBoxModelDao

    fun netBoxObjectDao(): NetBoxObjectDao

    fun deviceTypeDao(): DeviceTypeDao

    fun imageAttachmentDao(): ImageAttachmentDao

    fun bookmarkDao(): BookmarkDao

    fun objectChangeDao(): ObjectChangeDao

    fun dashboardStatDao(): DashboardStatDao

    fun customFieldDao(): CustomFieldDao

    fun pendingEditDao(): PendingEditDao

    fun recentVisitDao(): RecentVisitDao

    fun rackElevationDao(): RackElevationDao

    fun newsDao(): NewsDao

    fun cableTraceDao(): CableTraceDao

    fun syncStateDao(): SyncStateDao
}

/**
 * What a request captured at its start about the server it was issued for (NBC-489, NBC-493).
 *
 * [daos] is the very database that was active when the request started, so the post-request cache
 * write goes through it and can only ever land in that server's database, however late the response
 * arrives and whatever the user switched to in the meantime. [daos] is `null` for
 * [NoActiveServerGuard] (single-server tests), in which case [dao] falls back to the repository's
 * injected DAO. [epoch] still detects a switch for side effects that are not database writes.
 * [server] pins the outgoing request itself to the same server (see [ServerPin]), so the request
 * and the write can never target different servers.
 */
class ActiveServerToken(
    val epoch: Long,
    private val daos: CacheDaos?,
    /** Tag for the API calls of this request, so they are sent to this very server. */
    val server: ServerPin? = null,
) {
    /** The DAO of the captured database selected by [selector], or [fallback] without one. */
    fun <T> dao(selector: (CacheDaos) -> T, fallback: T): T = daos?.let(selector) ?: fallback
}

/**
 * Pins post-request cache writes to the server a request was started for. [DynamicDaoProxy]
 * resolves the active Room database per call, so a request started against server A that completes
 * after a switch to server B would otherwise write A's data into B's cache.
 */
interface ActiveServerGuard {
    /** A value that changes whenever the active cache database is swapped. */
    fun currentEpoch(): Long

    /** Captures the active database (and its epoch) atomically; call it before the request. */
    fun capture(): ActiveServerToken

    fun isCurrent(epoch: Long): Boolean = currentEpoch() == epoch
}

/**
 * Serializes the work that must not overlap a server switch (a sync pass); [CacheDatabaseManager]
 * holds the lock a switch also takes. A separate interface so a pass can be tested with a fake.
 */
interface ActiveServerLock {
    suspend fun <T> withActiveServer(block: suspend () -> T): T
}

/** Guard that never reports a switch; the default for tests and single-server call sites. */
object NoActiveServerGuard : ActiveServerGuard {
    override fun currentEpoch(): Long = 0L

    override fun capture(): ActiveServerToken = ActiveServerToken(0L, null)
}

/** Thrown by [requireStillActive]; surfaces as a normal failed [Result] from a repository. */
class ActiveServerChangedException(what: String) :
    Exception("The active server changed while $what was in flight"), UserFacingError {
    override val userText: UiText = UiText.of(R.string.error_active_server_changed)
}

/**
 * Throws [ActiveServerChangedException] (and logs) when the active server is no longer the one
 * [epoch] was captured for. For side effects that are not cache-database writes (those go through
 * the [ActiveServerToken]'s own DAOs and need no check).
 */
fun ActiveServerGuard.requireStillActive(epoch: Long, what: String) {
    staleOrNull(epoch, what)?.let { throw it }
}

/** Like [requireStillActive], but returns the exception (after logging) instead of throwing. */
fun ActiveServerGuard.staleOrNull(epoch: Long, what: String): ActiveServerChangedException? {
    if (isCurrent(epoch)) return null
    Timber.w("Dropping %s: the active server changed while the request was in flight", what)
    return ActiveServerChangedException(what)
}

/**
 * Runs [block] (a write through a captured token's DAOs) and returns its result, or `null` after
 * logging when the captured database was closed meanwhile (the server was deleted or its cache was
 * reset): the write is dropped, never redirected and never crashes the caller. Cancellation is
 * rethrown.
 */
inline fun <T> dropIfClosed(what: String, block: () -> T): T? =
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: IllegalStateException) {
        Timber.w(error, "Dropping %s: the cache database it was started for is closed", what)
        null
    } catch (error: SQLiteException) {
        Timber.w(error, "Dropping %s: the cache database it was started for is closed", what)
        null
    }
