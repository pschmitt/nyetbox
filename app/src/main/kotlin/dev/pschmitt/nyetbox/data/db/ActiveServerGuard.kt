package dev.pschmitt.nyetbox.data.db

import timber.log.Timber

/**
 * Detects a server switch that happens while a network request is in flight (NBC-489).
 *
 * [DynamicDaoProxy] resolves the active Room database per call, so a request started against
 * server A that completes after the user switched to server B would otherwise write A's data into
 * B's cache. A write path captures [currentEpoch] before it starts the request and uses
 * [ifStillActive] to drop the write when the epoch moved on (the active database was swapped).
 *
 * The epoch check and the following DAO call are not atomic; the remaining window is a single DAO
 * call, which is the same order as the switch itself and accepted here.
 */
interface ActiveServerGuard {
    /** A token that changes whenever the active cache database is swapped. */
    fun currentEpoch(): Long

    fun isCurrent(epoch: Long): Boolean = currentEpoch() == epoch
}

/** Guard that never reports a switch; the default for tests and single-server call sites. */
object NoActiveServerGuard : ActiveServerGuard {
    override fun currentEpoch(): Long = 0L
}

/** Thrown by [requireStillActive]; surfaces as a normal failed [Result] from a repository. */
class ActiveServerChangedException(what: String) :
    Exception("The active server changed while $what was in flight")

/**
 * Throws [ActiveServerChangedException] (and logs) when the active server is no longer the one
 * [epoch] was captured for. Meant for use inside `runCatching`/`try` blocks of repository methods
 * that return a [Result], so a stale write turns into a failure instead of polluting the cache.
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
 * Runs [block] only if the active server is still the one [epoch] was captured for. Returns
 * `null` and logs when the write was dropped; callers that need to distinguish a `null` [block]
 * result should use [ActiveServerGuard.isCurrent] directly.
 */
inline fun <T> ActiveServerGuard.ifStillActive(epoch: Long, what: String, block: () -> T): T? {
    if (!isCurrent(epoch)) {
        Timber.w("Dropping %s: the active server changed while the request was in flight", what)
        return null
    }
    return block()
}
