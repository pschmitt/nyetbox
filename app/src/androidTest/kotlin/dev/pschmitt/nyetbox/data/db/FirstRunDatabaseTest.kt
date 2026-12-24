package dev.pschmitt.nyetbox.data.db

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.backup.SettingsBackupManager
import dev.pschmitt.nyetbox.data.backup.SettingsBackupSettings
import dev.pschmitt.nyetbox.data.repository.ServerProfile
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.ThemeMode
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.onboarding.OnboardingUiState
import dev.pschmitt.nyetbox.ui.onboarding.OnboardingViewModel
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NBC-511: the first run after a login uses the same database as every later one. NBC-513: a login
 * while connected (a scanned setup code) leaves the current server alone. NBC-516: so does a backup
 * whose profile has the same id but another address.
 */
@RunWith(AndroidJUnit4::class)
class FirstRunDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val baseUrl = "https://first-run.invalid"
    private val devices = "api/dcim/devices/"

    /** What one process of the app holds; a new instance stands for the next process start. */
    private inner class Process {
        val settings = SettingsRepository(context)
        val manager = CacheDatabaseManager(context, settings)
        val backups = SettingsBackupManager(settings, manager, context)
        val outbox
            get() = manager.activeDatabase.value.pendingEditDao()

        fun onboarding(onRequest: () -> Unit = {}) =
            OnboardingViewModel(
                context,
                settings,
                fakeApi(onRequest),
                SyncScheduler(WorkManager.getInstance(context), settings),
                backups,
                manager,
            )
    }

    @Before fun setUp() = cleanUp()

    @After
    fun cleanUp() {
        SettingsRepository(context).clear()
        context
            .databaseList()
            .filter { it.startsWith("nyetbox") && it.endsWith(".db") }
            .forEach { context.deleteDatabase(it) }
    }

    @Test
    fun aRestartAfterTheFirstLoginOpensTheSameDatabase() = runBlocking {
        val first = Process()
        // The setup QR code goes through the same call.
        first.onboarding().run {
            connect(baseUrl, "token")
            awaitSuccess()
        }
        first.outbox.upsert(edit())

        assertEquals(edit(), Process().outbox.get(devices, 1))
    }

    @Test
    fun aRestartAfterRestoringABackupOpensTheActiveServersDatabase() = runBlocking {
        val before = Process()
        before.settings.save("https://other.invalid", "other-token")
        val active = before.settings.addServer(baseUrl, "token")
        before.settings.switchServer(active.id)
        val file = File(context.cacheDir, "first-run-backup")
        try {
            before.backups.write(Uri.fromFile(file), null)
            before.settings.clear()

            val first = Process()
            first.onboarding().run {
                restoreBackup(Uri.fromFile(file))
                awaitSuccess()
            }
            first.outbox.upsert(edit())

            val next = Process()
            assertEquals(active.id, next.settings.activeServer.value?.id)
            assertEquals(baseUrl, next.settings.activeServer.value?.baseUrl)
            assertEquals(edit(), next.outbox.get(devices, 1))
        } finally {
            file.delete()
        }
    }

    private val otherUrl = "https://second.invalid"

    /** Connected to [baseUrl] with one unsent change. */
    private suspend fun connected() =
        Process().apply {
            onboarding().run {
                connect(baseUrl, "token")
                awaitSuccess()
            }
            outbox.upsert(edit())
        }

    @Test
    fun aCodeForAnotherAddressGetsItsOwnProfileAndKeepsUnsentChangesWhereTheyBelong() =
        runBlocking {
            val process = connected()
            val first = process.settings.activeServer.value!!
            val firstDatabase = process.manager.activeDatabase.value

            process
                .onboarding(
                    onRequest = {
                        // Nothing may change before the new server has answered.
                        assertEquals(listOf(first), process.settings.serverProfiles.value)
                        assertEquals(first, process.settings.activeServer.value)
                        assertSame(firstDatabase, process.manager.activeDatabase.value)
                    }
                )
                .run {
                    connect(otherUrl, "other-token")
                    awaitSuccess()
                }

            val second = process.settings.activeServer.value!!
            assertEquals(otherUrl, second.baseUrl)
            assertEquals("other-token", process.settings.credentials.value.token)
            assertEquals(listOf(first, second), process.settings.serverProfiles.value)
            assertNull(process.outbox.get(devices, 1))
            assertEquals(second.id, process.manager.capture().server?.serverId)

            // The same after a restart, and the change is still there for the first server.
            val next = Process()
            assertEquals(second.id, next.settings.activeServer.value?.id)
            assertNull(next.outbox.get(devices, 1))
            next.manager.switchTo(first) { next.settings.switchServer(first.id) }
            assertEquals(edit(), next.outbox.get(devices, 1))
        }

    @Test
    fun aCodeForTheSameAddressKeepsTheProfileAndItsUnsentChanges() = runBlocking {
        val process = connected()
        val before = process.settings.activeServer.value!!

        process.onboarding().run {
            connect("$baseUrl:443/", "new-token")
            awaitSuccess()
        }

        assertEquals(
            listOf(before.copy(token = "new-token")),
            process.settings.serverProfiles.value,
        )
        assertEquals("new-token", process.settings.credentials.value.token)
        assertEquals(edit(), process.outbox.get(devices, 1))
    }

    @Test
    fun aCodeForASavedServerSwitchesToIt() = runBlocking {
        val process = connected()
        val saved = process.settings.addServer(otherUrl, "old-token", "Second")

        process.onboarding().run {
            connect(otherUrl, "new-token")
            awaitSuccess()
        }

        assertEquals(saved.copy(token = "new-token"), process.settings.activeServer.value)
        assertEquals(2, process.settings.serverProfiles.value.size)
        assertNull(process.outbox.get(devices, 1))
    }

    @Test
    fun aFailedConnectionLeavesEverythingAsItWas() = runBlocking {
        val process = connected()
        process.settings.setThemeMode(ThemeMode.Dark)
        val profiles = process.settings.serverProfiles.value
        val database = process.manager.activeDatabase.value

        listOf(otherUrl, baseUrl, "not a url").forEach { url ->
            process.onboarding(onRequest = { throw IOException("unreachable") }).run {
                connect(url, "other-token")
                withTimeout(10_000) { uiState.first { it is OnboardingUiState.Error } }
            }
        }

        assertEquals(profiles, process.settings.serverProfiles.value)
        assertEquals(profiles.single(), process.settings.activeServer.value)
        assertEquals("token", process.settings.credentials.value.token)
        assertEquals(ThemeMode.Dark, process.settings.themeMode.value)
        assertSame(database, process.manager.activeDatabase.value)
        assertEquals(edit(), process.outbox.get(devices, 1))
        assertEquals(profiles, Process().settings.serverProfilesWithTokens())
    }

    @Test
    fun aBackupIsOnlyRestoredOnceItsServerAnswers() = runBlocking {
        val process = connected()
        val file = File(context.cacheDir, "unreachable-backup")
        try {
            process.backups.write(Uri.fromFile(file), null)
            process.settings.setThemeMode(ThemeMode.Dark)
            process.onboarding(onRequest = { throw IOException("unreachable") }).run {
                restoreBackup(Uri.fromFile(file))
                withTimeout(10_000) { uiState.first { it is OnboardingUiState.Error } }
            }
            assertEquals(ThemeMode.Dark, process.settings.themeMode.value)
            assertEquals(baseUrl, process.settings.activeServer.value?.baseUrl)
            assertEquals(edit(), process.outbox.get(devices, 1))
        } finally {
            file.delete()
        }
    }

    /** The original first profile: every phone that has one uses the same id and file name. */
    private suspend fun Process.useFirstProfile(address: String) {
        settings.restoreBackupSettings(
            SettingsBackupSettings(
                serverProfiles =
                    listOf(
                        ServerProfile("legacy", "First", address, "token", "nyetbox.db", "legacy")
                    )
            )
        )
        manager.switchToActiveServer()
    }

    /** Runs [block] with the backup of a phone whose first profile is [address]. */
    private suspend fun withBackupOf(address: String, block: suspend (Uri) -> Unit) {
        val file = File(context.cacheDir, "other-phone-backup")
        try {
            Process().run {
                useFirstProfile(address)
                backups.write(Uri.fromFile(file), null)
            }
            block(Uri.fromFile(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun aBackupWithTheSameProfileForAnotherAddressGetsItsOwnCache() = runBlocking {
        withBackupOf(otherUrl) { backup ->
            val process = Process()
            process.useFirstProfile(baseUrl)
            process.outbox.upsert(edit())

            process.backups.restore(backup, null)

            val restored = process.settings.activeServer.value!!
            assertEquals(otherUrl, restored.baseUrl)
            assertNotEquals("legacy", restored.id)
            assertNotEquals("nyetbox.db", restored.cacheDatabaseName)
            assertNull(process.outbox.get(devices, 1))
            assertEquals(restored.id, process.manager.capture().server?.serverId)

            // The change is neither sent nor lost: it returns with its own server.
            val next = Process()
            assertNull(next.outbox.get(devices, 1))
            assertEquals(0, next.manager.recoverStrandedWrites())
            next.onboarding().run {
                connect(baseUrl, "token")
                awaitSuccess()
            }
            assertEquals(1, next.manager.recoverStrandedWrites())
            assertEquals(edit(), next.outbox.get(devices, 1))
        }
    }

    @Test
    fun theSameHoldsAfterLoggingOut() = runBlocking {
        withBackupOf(otherUrl) { backup ->
            Process().run {
                useFirstProfile(baseUrl)
                outbox.upsert(edit())
                settings.clear()
            }

            val process = Process()
            process.onboarding().run {
                restoreBackup(backup)
                awaitSuccess()
            }

            assertEquals(otherUrl, process.settings.activeServer.value?.baseUrl)
            assertNull(process.outbox.get(devices, 1))
            assertNull(Process().outbox.get(devices, 1))
        }
    }

    @Test
    fun aBackupOfTheSameServerKeepsItsUnsentChanges() = runBlocking {
        withBackupOf(baseUrl) { backup ->
            val process = Process()
            process.useFirstProfile(baseUrl)
            process.outbox.upsert(edit())

            process.backups.restore(backup, null)
            assertEquals(edit(), process.outbox.get(devices, 1))

            process.settings.clear()
            val next = Process()
            next.backups.restore(backup, null)
            assertEquals(edit(), next.outbox.get(devices, 1))
        }
    }

    @Test
    fun aStrandedEditIsRecoveredOnce() = runBlocking {
        strand(edit())

        val next = Process()
        assertNull(next.outbox.get(devices, 1))
        assertEquals(1, next.manager.recoverStrandedWrites())
        assertEquals(edit(), next.outbox.get(devices, 1))

        next.outbox.delete(devices, 1)
        assertEquals(0, Process().manager.recoverStrandedWrites())
        assertNull(next.outbox.get(devices, 1))
    }

    @Test
    fun aStrandedEditOfAnUnknownServerIsLeftAlone() = runBlocking {
        val foreign = edit("https://elsewhere.invalid")
        strand(foreign)

        val next = Process()
        assertEquals(0, next.manager.recoverStrandedWrites())
        assertNull(next.outbox.get(devices, 1))

        next.settings.clear()
        assertNotNull(Process().outbox.get(devices, 1))
    }

    /** Leaves [row] behind the way the app did before the fix: logged in, database not switched. */
    private suspend fun strand(row: PendingEditEntity) {
        val old = Process()
        old.settings.save(baseUrl, "token")
        old.outbox.upsert(row)
    }

    private suspend fun OnboardingViewModel.awaitSuccess() =
        withTimeout(10_000) { uiState.first { it is OnboardingUiState.Success } }

    private fun edit(server: String = baseUrl): PendingEditEntity {
        val json = """{"id":1,"url":"$server/api/dcim/devices/1/","name":"switch"}"""
        return PendingEditEntity(
            endpointPath = devices,
            id = 1,
            baseJson = json,
            localJson = json,
            patchJson = """{"name":"switch"}""",
            state = PendingEditEntity.QUEUED,
            serverJson = null,
            createdAt = 1L,
        )
    }

    private fun fakeApi(onRequest: () -> Unit): GenericNetBoxApi =
        Proxy.newProxyInstance(
            GenericNetBoxApi::class.java.classLoader,
            arrayOf(GenericNetBoxApi::class.java),
        ) { _, method, _ ->
            check(method.name == "getApiRoot") { "unexpected request: ${method.name}" }
            onRequest()
            emptyMap<String, String>()
        } as GenericNetBoxApi
}
