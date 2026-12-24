package dev.pschmitt.nyetbox.data.db

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.backup.SettingsBackupManager
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.ui.onboarding.OnboardingUiState
import dev.pschmitt.nyetbox.ui.onboarding.OnboardingViewModel
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** NBC-511: the first run after a login uses the same database as every later one. */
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

        fun onboarding() =
            OnboardingViewModel(
                context,
                settings,
                reachableApi(),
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

    private fun reachableApi(): GenericNetBoxApi =
        Proxy.newProxyInstance(
            GenericNetBoxApi::class.java.classLoader,
            arrayOf(GenericNetBoxApi::class.java),
        ) { _, method, _ ->
            check(method.name == "getApiRoot") { "unexpected request: ${method.name}" }
            emptyMap<String, String>()
        } as GenericNetBoxApi
}
