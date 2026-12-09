package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NBC-497/NBC-499: [FileDownloadRepository] resolves its directories by the pinned profile's cache
 * namespace and tags its requests with the pin, whichever server is active when it finishes.
 */
class FileDownloadServerPinningTest {
    private lateinit var server: MockWebServer
    private lateinit var root: File
    private val pinsOnTheWire = mutableListOf<ServerPin?>()
    private val a = ServerPin("a")
    private val b = ServerPin("b")
    private var profiles =
        listOf(
            ServerProfile("a", "A", "https://a.example", "tok-a", "a.db", cacheNamespace = "ns-a"),
            ServerProfile("b", "B", "https://b.example", "tok-b", "b.db", cacheNamespace = "ns-b"),
        )
    private var activeId = "a"
    private lateinit var guard: SwitchableServerGuard
    private lateinit var repository: FileDownloadRepository

    private val filesDir
        get() = File(root, "files")

    private val cacheDir
        get() = File(root, "cache")

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        root = Files.createTempDirectory("file-download-pin").toFile()
        guard = SwitchableServerGuard(FakeServerDaos(), a)
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    pinsOnTheWire += chain.request().tag(ServerPin::class.java)
                    chain.proceed(chain.request())
                }
                .build()
        repository =
            FileDownloadRepository(
                okHttpClient = client,
                filesDir = { filesDir },
                cacheDir = { cacheDir },
                serverProfiles = { profiles },
                activeServer = { profiles.firstOrNull { it.id == activeId } },
                text = TestText,
                serverGuard = guard,
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
        root.deleteRecursively()
    }

    private fun switchToB() {
        activeId = "b"
        guard.switchTo(FakeServerDaos(), b)
    }

    private fun dir(namespace: String) = File(File(filesDir, "offline-attachments"), namespace)

    @Test
    fun `a download captured before a switch is tagged and lands in the original namespace`() =
        runTest {
            server.enqueue(MockResponse().setBody("from-a"))
            val token = guard.capture()
            switchToB()

            val file =
                repository
                    .downloadToPersistent(
                        server.url("/media/x.png").toString(),
                        "x.png",
                        server = token,
                    )
                    .getOrThrow()

            assertEquals(listOf<ServerPin?>(a), pinsOnTheWire)
            assertEquals(dir("ns-a"), file.parentFile)
            assertEquals("from-a", file.readText())
            assertFalse(dir("ns-b").exists())
            // The active (B) namespace does not see A's file.
            assertEquals(null, repository.persistentFile(server.url("/media/x.png").toString()))
        }

    @Test
    fun `without a token argument the download follows the server active at the call`() = runTest {
        server.enqueue(MockResponse().setBody("from-b"))
        switchToB()

        val file =
            repository
                .downloadToPersistent(server.url("/media/y.png").toString(), "y.png")
                .getOrThrow()

        assertEquals(listOf<ServerPin?>(b), pinsOnTheWire)
        assertEquals(dir("ns-b"), file.parentFile)
        assertNotNull(repository.persistentFile(server.url("/media/y.png").toString()))
    }

    @Test
    fun `directory resolution is by the pinned profile, not the active one`() {
        val token = guard.capture()
        switchToB()

        assertEquals(dir("ns-a"), repository.persistentDirectoryFor(token))
        assertEquals(dir("ns-b"), repository.persistentDirectoryFor(guard.capture()))
        assertEquals(dir("ns-b"), repository.activePersistentDirectory())
    }

    @Test
    fun `the legacy namespace maps to the root directory`() {
        profiles = listOf(ServerProfile("a", "A", "https://a.example", "t", "a.db", "legacy"))

        assertEquals(
            File(filesDir, "offline-attachments"),
            repository.persistentDirectoryFor(guard.capture()),
        )
    }

    @Test
    fun `a removed server fails the download without a request or a file`() = runTest {
        val token = guard.capture()
        profiles = profiles.filterNot { it.id == "a" }
        switchToB()

        val failure =
            repository.downloadToPersistent(
                server.url("/media/z.png").toString(),
                "z.png",
                server = token,
            )

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertEquals(0, server.requestCount)
        assertTrue(pinsOnTheWire.isEmpty())
        assertFalse(dir("ns-a").exists())
        assertFalse(dir("ns-b").exists())
        assertTrue(
            runCatching { repository.persistentDirectoryFor(token) }.exceptionOrNull()
                is ServerChangedIOException
        )
    }

    @Test
    fun `a transient download is tagged and kept per namespace`() = runTest {
        server.enqueue(MockResponse().setBody("tmp"))
        val token = guard.capture()
        switchToB()

        val file =
            repository
                .downloadToCache(server.url("/media/t.pdf").toString(), "t.pdf", token)
                .getOrThrow()

        assertEquals(listOf<ServerPin?>(a), pinsOnTheWire)
        assertEquals(File(File(cacheDir, "downloads"), "ns-a"), file.parentFile)
        assertEquals("tmp", file.readText())
    }

    @Test
    fun `a transient download for a removed server fails before any request`() = runTest {
        val token = guard.capture()
        profiles = emptyList()

        val failure =
            repository.downloadToCache(server.url("/media/t.pdf").toString(), "t.pdf", token)

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `writeToPersistent honours the captured directory`() = runTest {
        val token = guard.capture()
        val captured = repository.persistentDirectoryFor(token)
        switchToB()

        val file =
            repository
                .writeToPersistent("diagram-key", "diagram.svg", "<svg/>", captured)
                .getOrThrow()

        assertEquals(captured, file.parentFile)
        assertEquals("<svg/>", file.readText())
        assertFalse(dir("ns-b").exists())
    }
}
