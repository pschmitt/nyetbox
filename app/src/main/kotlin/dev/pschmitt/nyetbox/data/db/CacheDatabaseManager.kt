package dev.pschmitt.nyetbox.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Owns one Room file per saved server and exposes the currently selected database. */
@Singleton
class CacheDatabaseManager
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) : ActiveServerGuard, ActiveServerLock {
    private val databases = mutableMapOf<String, AppDatabase>()
    private val unconfiguredKey = "__unconfigured__"
    private val operationMutex = Mutex()

    private val _activeDatabase =
        MutableStateFlow(
            openDatabase(
                settingsRepository.activeServer.value
                    ?: ServerProfile(
                        id = unconfiguredKey,
                        displayName = "",
                        baseUrl = "",
                        token = "",
                        cacheDatabaseName = UNCONFIGURED_DATABASE,
                    )
            )
        )
    val activeDatabase: StateFlow<AppDatabase> = _activeDatabase.asStateFlow()

    /**
     * The active database and its epoch, published together so [capture] reads a consistent pair.
     */
    private class ActiveState(
        val epoch: Long,
        val database: AppDatabase,
        val serverId: String?,
    )

    @Volatile
    private var state =
        ActiveState(0L, _activeDatabase.value, settingsRepository.activeServer.value?.id)

    /** Bumped every time [activeDatabase] is swapped to a different database (NBC-489). */
    override fun currentEpoch(): Long = state.epoch

    /** The active database right now; the capturing request writes through it (NBC-493). */
    override fun capture(): ActiveServerToken = state.let {
        ActiveServerToken(it.epoch, it.database, it.serverId?.let(::ServerPin))
    }

    private fun publishActive(database: AppDatabase, serverId: String) {
        // The server id is published with the database, so a capture never pairs one server's
        // database with another's pin. Two profiles can share one database instance (the first
        // profile adopts the unconfigured cache): then only the id changes, not the epoch.
        val swapped = _activeDatabase.value !== database
        state = ActiveState(if (swapped) state.epoch + 1 else state.epoch, database, serverId)
        // Publish the state first: a request that captured the old one writes to the old
        // database regardless, and one starting now must capture the new one.
        if (swapped) _activeDatabase.value = database
    }

    /**
     * Makes [profile]'s database the active one. [afterSwitch] runs inside the same lock right
     * after the swap, so the caller can flip the active credentials in the same breath: DAO calls
     * resolve [activeDatabase] at call time while requests resolve credentials at call time, and
     * the two must never disagree for longer than this critical section (NBC-466).
     */
    suspend fun switchTo(profile: ServerProfile, afterSwitch: () -> Unit = {}) {
        operationMutex.withLock {
            val database = withContext(Dispatchers.IO) { openDatabase(profile) }
            publishActive(database, profile.id)
            afterSwitch()
        }
    }

    /**
     * Opens the database of the profile that is active in the settings (NBC-511). Needed wherever a
     * profile becomes active without [switchTo]: this manager is created before the first login, so
     * it would otherwise stay on the unconfigured database until the next process start.
     */
    suspend fun switchToActiveServer() {
        settingsRepository.activeServer.value?.let { switchTo(it) }
    }

    /**
     * Moves unsent changes out of cache files no saved server uses any more to the server they
     * belong to, and returns how many. Such files are left by a first run before NBC-511, by
     * logging out and by restoring a backup (NBC-517). Needed at start and after connecting to an
     * address in any way. If the owner is unclear, see [strandedWritesOwner], the file stays as it
     * is.
     */
    suspend fun recoverStrandedWrites(): Int = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            val profiles = settingsRepository.serverProfiles.value
            if (profiles.isEmpty()) return@withContext 0
            val used = profiles.map { it.cacheDatabaseName }.toSet()
            context
                .databaseList()
                .filter { it.startsWith("nyetbox") && it.endsWith(".db") && it !in used }
                .sumOf { recoverFrom(it, profiles) }
        }
    }

    /** One unreadable file must not keep the others from being recovered. */
    private suspend fun recoverFrom(name: String, profiles: List<ServerProfile>): Int =
        try {
            val open = openByFile(name)
            if (open === _activeDatabase.value || (open == null && isFromNewerVersion(name))) 0
            else
                withCache(name) { source ->
                    strandedWritesOwner(source, profiles)?.let {
                        moveStrandedWrites(source, openDatabase(it))
                    }
                } ?: 0
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Couldn't look for unsent changes in an old cache")
            0
        }

    /** Opening such a file would empty it, see [buildDatabase]. */
    private fun isFromNewerVersion(name: String): Boolean =
        SQLiteDatabase.openDatabase(
                context.getDatabasePath(name).path,
                null,
                SQLiteDatabase.OPEN_READWRITE,
                // The default one deletes a damaged file.
                {},
            )
            .use { it.version > MIGRATIONS.last().endVersion }

    /**
     * Whether the cache file named in [profile] has data of another address in it. Logging out
     * keeps the files, and [profile] may come from the backup of another phone (NBC-516).
     */
    suspend fun holdsOtherServer(profile: ServerProfile): Boolean = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            withCache(profile.cacheDatabaseName) { it.holdsOtherServer(profile.baseUrl) } ?: false
        }
    }

    /** How many changes made for [profile] NetBox does not have yet, active server or not. */
    suspend fun unsentChangeCount(profile: ServerProfile): Int = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            withCache(profile.cacheDatabaseName) { it.unsentWrites().size } ?: 0
        }
    }

    private fun openByFile(name: String): AppDatabase? =
        databases.values.firstOrNull { it.openHelper.databaseName == name }

    /** Runs [block] on the cache file [name], or returns `null` if there is no such file. */
    private suspend fun <T> withCache(name: String, block: suspend (AppDatabase) -> T): T? {
        openByFile(name)?.let {
            return block(it)
        }
        if (!context.getDatabasePath(name).exists()) return null
        val database = buildDatabase(name)
        return try {
            block(database)
        } finally {
            database.close()
        }
    }

    suspend fun delete(profile: ServerProfile) {
        operationMutex.withLock { withContext(Dispatchers.IO) { deleteFiles(profile) } }
    }

    /**
     * Wipes [profile]'s whole cache database - rows, outbox and sync state - and reopens it empty
     * (NBC-466), swapping the active database in the same critical section when it was the active
     * one so readers never see a closed database.
     */
    suspend fun reset(profile: ServerProfile) {
        operationMutex.withLock {
            withContext(Dispatchers.IO) {
                val wasActive = databases[profile.id]?.let { it === _activeDatabase.value } ?: false
                deleteFiles(profile)
                val fresh = openDatabase(profile)
                if (wasActive) publishActive(fresh, profile.id)
            }
        }
    }

    private fun deleteFiles(profile: ServerProfile) {
        val databaseKeys =
            databases.keys.filter { key ->
                key == profile.id ||
                    (profile.cacheDatabaseName == UNCONFIGURED_DATABASE && key == unconfiguredKey)
            }
        val databasesToClose = databaseKeys.mapNotNull { databases.remove(it) }.distinct()
        databasesToClose.forEach { it.close() }
        context.deleteDatabase(profile.cacheDatabaseName)
        // Room may leave these sidecars behind if a process was interrupted during a write.
        context.getDatabasePath("${profile.cacheDatabaseName}-wal").delete()
        context.getDatabasePath("${profile.cacheDatabaseName}-shm").delete()
    }

    override suspend fun <T> withActiveServer(block: suspend () -> T): T = operationMutex.withLock {
        block()
    }

    private fun openDatabase(profile: ServerProfile): AppDatabase {
        if (profile.cacheDatabaseName == UNCONFIGURED_DATABASE) {
            databases[unconfiguredKey]?.let {
                databases[profile.id] = it
                return it
            }
        }
        return databases.getOrPut(profile.id) { buildDatabase(profile.cacheDatabaseName) }
    }

    private fun buildDatabase(name: String): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*MIGRATIONS)
            // The cache is a disposable, sync-repopulated mirror of NetBox (see
            // GenericObjectRepository) - never the source of truth - so a schema downgrade
            // (e.g. switching between worktrees/branches with different Room versions on the
            // same device during development) can safely drop and rebuild it instead of
            // crashing the app on launch.
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()

    private companion object {
        const val UNCONFIGURED_DATABASE = "nyetbox.db"

        val MIGRATIONS =
            arrayOf(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
                MIGRATION_13_14,
                MIGRATION_14_15,
                MIGRATION_15_16,
                MIGRATION_16_17,
                MIGRATION_17_18,
                MIGRATION_18_19,
                MIGRATION_19_20,
                MIGRATION_20_21,
            )
    }
}
