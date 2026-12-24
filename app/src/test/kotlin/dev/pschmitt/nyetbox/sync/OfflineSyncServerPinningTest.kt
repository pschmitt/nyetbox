package dev.pschmitt.nyetbox.sync

import android.content.Context
import android.content.ContextWrapper
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.TopologyApi
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.ActiveServerLock
import dev.pschmitt.nyetbox.data.db.DeviceDao
import dev.pschmitt.nyetbox.data.db.DeviceTypeDao
import dev.pschmitt.nyetbox.data.db.ImageAttachmentDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.data.db.NewsDao
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.data.db.RackElevationDao
import dev.pschmitt.nyetbox.data.db.SyncStateDao
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationRepository
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationSettings
import dev.pschmitt.nyetbox.data.repository.ChangeNotificationSink
import dev.pschmitt.nyetbox.data.repository.CustomFieldRepository
import dev.pschmitt.nyetbox.data.repository.DashboardRepository
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.DirectoryRepository
import dev.pschmitt.nyetbox.data.repository.FakeApi
import dev.pschmitt.nyetbox.data.repository.FakeApiOperation
import dev.pschmitt.nyetbox.data.repository.FakeNetBoxObjectDao
import dev.pschmitt.nyetbox.data.repository.FakePendingEditDao
import dev.pschmitt.nyetbox.data.repository.FakeServerDaos
import dev.pschmitt.nyetbox.data.repository.FakeSharedPreferences
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.ImageAttachmentRepository
import dev.pschmitt.nyetbox.data.repository.NewsRepository
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.RackElevationRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.SettingsStorage
import dev.pschmitt.nyetbox.data.repository.SvgDiagramRepository
import dev.pschmitt.nyetbox.data.repository.SwitchableServerGuard
import dev.pschmitt.nyetbox.data.repository.TopologyRepository
import dev.pschmitt.nyetbox.data.repository.unusedStub
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NBC-497/NBC-499: a sync pass is bound to the server it started for. The first step (the outbox
 * flush) makes pinned requests and writes through the captured database; if the active server
 * changes meanwhile the pass ends at the next step boundary (before any other step touches a
 * collaborator) without recording anything in the settings, which are keyed by the active server.
 */
class OfflineSyncServerPinningTest {
    private val a = ServerPin("a")
    private val b = ServerPin("b")
    private val devices = "api/dcim/devices/"
    private lateinit var root: File

    private class Side {
        val pending = FakePendingEditDao()
        val objects = FakeNetBoxObjectDao().also { pending.cacheSink = it }
        val daos = FakeServerDaos(models = MemModelDao(), pending = pending, objects = objects)
    }

    private val sideA = Side()
    private val sideB = Side()
    private val guard = SwitchableServerGuard(sideA.daos, a)
    private var lockEntries = 0
    private lateinit var settings: SettingsRepository
    private lateinit var repository: OfflineSyncRepository
    private lateinit var api: FakeApi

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

    // The settings only touch the Context lazily (strings for sync issues).
    private fun stubContext(): Context {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(ContextWrapper::class.java) as Context
    }

    private fun build(api: FakeApi) {
        val reporter = SyncIssueReporter()
        val failingClient =
            OkHttpClient.Builder().addInterceptor { throw IOException("no network") }.build()
        settings =
            SettingsRepository(
                stubContext(),
                SettingsStorage(
                    plain = FakeSharedPreferences(),
                    secureProvider = { FakeSharedPreferences() },
                    legacyStoreExists = { false },
                    isMainThread = { true },
                ),
            )
        val files =
            FileDownloadRepository(
                okHttpClient = failingClient,
                filesDir = { File(root, "files") },
                cacheDir = { File(root, "cache") },
                serverProfiles = { emptyList() },
                activeServer = { null },
                text = TestText,
                serverGuard = guard,
            )
        val genericApi: GenericNetBoxApi = api
        val genericObjects =
            GenericObjectRepository(genericApi, sideB.objects, Json, reporter, guard)
        // The injected DAOs stand in for DynamicDaoProxy, which resolves to the now-active B.
        repository =
            OfflineSyncRepository(
                deviceRepository =
                    DeviceRepository(unusedStub<NetBoxApi>(), unusedStub<DeviceDao>(), guard),
                dashboardRepository =
                    DashboardRepository(
                        genericApi,
                        unusedStub(),
                        unusedStub(),
                        sideB.objects,
                        unusedStub(),
                        ChangeNotificationRepository(
                            unusedStub<ChangeNotificationSettings>(),
                            ChangeNotificationSink {},
                            guard,
                        ),
                        NewsRepository(unusedStub<NewsDao>(), failingClient),
                        settings,
                        Json,
                        guard,
                    ),
                customFieldRepository = CustomFieldRepository(genericApi, unusedStub(), guard),
                directoryRepository =
                    DirectoryRepository(genericApi, unusedStub<NetBoxModelDao>(), reporter, guard),
                genericObjectRepository = genericObjects,
                deviceTypeRepository =
                    DeviceTypeRepository(
                        unusedStub<NetBoxApi>(),
                        unusedStub<DeviceTypeDao>(),
                        guard,
                    ),
                imageAttachmentRepository =
                    ImageAttachmentRepository(
                        unusedStub<NetBoxApi>(),
                        unusedStub<ImageAttachmentDao>(),
                        guard,
                    ),
                rackElevationRepository =
                    RackElevationRepository(genericApi, unusedStub<RackElevationDao>(), guard),
                svgDiagramRepository = SvgDiagramRepository(genericApi, files, guard),
                fileDownloadRepository = files,
                settingsRepository = settings,
                pendingEditRepository =
                    PendingEditRepository(
                        genericApi,
                        sideB.pending,
                        genericObjects,
                        Json,
                        reporter,
                        TestText,
                        guard,
                    ),
                topologyRepository = TopologyRepository(unusedStub<TopologyApi>(), files, guard),
                syncIssueReporter = reporter,
                serverGuard = guard,
                serverLock =
                    object : ActiveServerLock {
                        override suspend fun <T> withActiveServer(block: suspend () -> T): T {
                            lockEntries++
                            return block()
                        }
                    },
                syncStateDao = unusedStub<SyncStateDao>(),
                text = TestText,
                networkMeter = { true },
            )
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("offline-sync-pin").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `a switch during the outbox flush ends the pass without recording anything`() = runTest {
        api = FakeApi(serverJson())
        build(api)
        sideA.pending.upsert(queuedEdit(1))
        sideA.pending.upsert(queuedEdit(2))
        var switched = false
        api.onRequest = {
            if (!switched) {
                switched = true
                guard.switchTo(sideB.daos, b)
            }
        }

        val result = repository.syncAll(forceFullSync = true)

        // The pass failed as a switch, not as a sync failure (no SyncPassException).
        assertTrue(result.exceptionOrNull() is ActiveServerChangedException)
        assertEquals(1, lockEntries)
        // The in-flight item completed against its own server: pinned requests, A's outbox/cache.
        assertTrue(api.pinsSeen.isNotEmpty() && api.pinsSeen.all { it == a })
        assertNotNull(sideA.objects.last)
        assertEquals(1, sideA.pending.getQueuedEdits().size)
        // B saw nothing.
        assertTrue(sideB.pending.getQueuedAndRejected().isEmpty())
        assertNull(sideB.objects.last)
        // Nothing was filed under the (now active) server: no success, no issue.
        assertNull(settings.lastSuccessfulSyncAt.value)
        assertNull(settings.syncIssue.value)
    }

    @Test
    fun `a pinned server that was removed keeps the row queued and records nothing`() = runTest {
        api =
            FakeApi(
                serverJson(),
                failures = mapOf(FakeApiOperation.Get to ServerChangedIOException("removed")),
            )
        build(api)
        sideA.pending.upsert(queuedEdit(1))
        // Removing the active server switches the app to another one as the request fails.
        api.onRequest = { guard.switchTo(sideB.daos, b) }

        val result = repository.syncAll(forceFullSync = true)

        assertTrue(result.exceptionOrNull() is ActiveServerChangedException)
        assertEquals(listOf<ServerPin?>(a), api.pinsSeen)
        assertEquals(PendingEditEntity.QUEUED, sideA.pending.get(devices, 1)?.state)
        assertTrue(sideB.pending.getQueuedAndRejected().isEmpty())
        assertNull(settings.lastSuccessfulSyncAt.value)
        assertNull(settings.syncIssue.value)
    }
}
