package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The devices ticked in unfinished rack stocktakes. They stay on this phone until the stocktake is
 * finished, so leaving the page, a phone call or a flat battery does not cost a whole rack.
 */
@Singleton
class StocktakeRepository internal constructor(private val prefs: SharedPreferences) {
    @Inject
    constructor(
        @ApplicationContext context: Context
    ) : this(context.getSharedPreferences("stocktakes", Context.MODE_PRIVATE))

    /** Serialises [finish], so tapping twice cannot write a device's entry twice. */
    private val finishing = Mutex()

    // The address and not the profile id: ids say nothing about which NetBox the numbers are from.
    private fun key(baseUrl: String, rackId: Int) = "$baseUrl|$rackId"

    fun found(baseUrl: String, rackId: Int): Set<Int> =
        prefs.getString(key(baseUrl, rackId), null).orEmpty().split(',').mapNotNullTo(
            linkedSetOf()
        ) {
            it.toIntOrNull()
        }

    fun save(baseUrl: String, rackId: Int, found: Set<Int>) {
        prefs
            .edit()
            .apply {
                if (found.isEmpty()) remove(key(baseUrl, rackId))
                else putString(key(baseUrl, rackId), found.joinToString(","))
            }
            .apply()
    }

    /**
     * Calls [write] for every ticked device out of [inRack] and forgets each one that was written,
     * so trying again after an error only does the rest. Returns how many were written.
     */
    suspend fun finish(
        baseUrl: String,
        rackId: Int,
        inRack: Set<Int>,
        write: suspend (deviceId: Int) -> Result<Unit>,
    ): Result<Int> = finishing.withLock {
        var written = 0
        for (id in found(baseUrl, rackId).filter { it in inRack }) {
            write(id).onFailure {
                return@withLock Result.failure(it)
            }
            save(baseUrl, rackId, found(baseUrl, rackId) - id)
            written++
        }
        // What is left was moved out of the rack in the meantime.
        save(baseUrl, rackId, emptySet())
        Result.success(written)
    }
}
