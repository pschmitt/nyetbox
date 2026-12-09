package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NBC-497/NBC-499: [SvgDiagramRepository.refresh] pins the request to the server captured when it
 * started and writes the diagram into that server's namespace directory.
 */
class SvgDiagramRepositoryTest {
    private lateinit var root: File
    private val a = ServerPin("a")
    private val b = ServerPin("b")
    private var profiles =
        listOf(
            ServerProfile("a", "A", "https://a.example", "tok-a", "a.db", cacheNamespace = "ns-a"),
            ServerProfile("b", "B", "https://b.example", "tok-b", "b.db", cacheNamespace = "ns-b"),
        )
    private var activeId = "a"
    private lateinit var guard: SwitchableServerGuard
    private lateinit var files: FileDownloadRepository
    private lateinit var api: SvgApi
    private lateinit var repository: SvgDiagramRepository
    private val key = "rack-elevation:3:front"
    private val url = "api/dcim/racks/3/elevation/?face=front&render=svg"

    private class SvgApi : PinRecordingApi() {
        var body: () -> String = { "<svg id=\"default\"/>" }
        var failure: IOException? = null

        override suspend fun getSvg(url: String, server: ServerPin?): ResponseBody {
            pinsSeen += server
            onRequest()
            failure?.let { throw it }
            return body().toResponseBody()
        }
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("svg-diagram-pin").toFile()
        guard = SwitchableServerGuard(FakeServerDaos(), a)
        files =
            FileDownloadRepository(
                okHttpClient = OkHttpClient(),
                filesDir = { File(root, "files") },
                cacheDir = { File(root, "cache") },
                serverProfiles = { profiles },
                activeServer = { profiles.firstOrNull { it.id == activeId } },
                text = TestText,
                serverGuard = guard,
            )
        api = SvgApi()
        repository = SvgDiagramRepository(api, files, guard)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun switchToB() {
        activeId = "b"
        guard.switchTo(FakeServerDaos(), b)
    }

    private fun dir(namespace: String) =
        File(File(File(root, "files"), "offline-attachments"), namespace)

    @Test
    fun `the request carries the captured pin and the diagram is stored for that server`() =
        runTest {
            api.body = { "<svg id=\"a\"/>" }

            val result = repository.refresh(url, key)

            assertEquals("<svg id=\"a\"/>", result.getOrThrow())
            assertEquals(listOf<ServerPin?>(a), api.pinsSeen)
            assertEquals("<svg id=\"a\"/>", repository.cachedContent(key))
            assertTrue(dir("ns-a").listFiles().orEmpty().isNotEmpty())
        }

    @Test
    fun `a switch while the diagram downloads leaves it in the original namespace only`() =
        runTest {
            api.body = { "<svg id=\"a\"/>" }
            api.onRequest = { switchToB() }

            val result = repository.refresh(url, key)

            assertTrue(result.isSuccess)
            assertEquals(listOf<ServerPin?>(a), api.pinsSeen)
            assertTrue(dir("ns-a").listFiles().orEmpty().isNotEmpty())
            assertFalse(dir("ns-b").exists())
            // The active server (B) has no diagram for the key, A's is not served as B's.
            assertNull(repository.cachedContent(key))
            assertFalse(repository.isCached(key))
        }

    @Test
    fun `a removed server fails the refresh and keeps the persisted copy`() = runTest {
        api.body = { "<svg id=\"old\"/>" }
        repository.refresh(url, key).getOrThrow()
        api.onRequest = {
            // The server is deleted while its request is in flight; B becomes the only profile.
            profiles = profiles.filterNot { it.id == "a" }
            switchToB()
        }
        api.failure = ServerChangedIOException("removed")

        val failure = repository.refresh(url, key)

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertEquals("<svg id=\"old\"/>", dir("ns-a").listFiles()!!.single().readText())
        assertFalse(dir("ns-b").exists())
    }

    @Test
    fun `a pin that no longer resolves to a profile fails before any request`() = runTest {
        profiles = profiles.filterNot { it.id == "a" }

        val failure = repository.refresh(url, key)

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertTrue(api.pinsSeen.isEmpty())
        assertFalse(dir("ns-a").exists())
    }

    @Test
    fun `a failed request leaves the existing diagram readable`() = runTest {
        api.body = { "<svg id=\"old\"/>" }
        repository.refresh(url, key).getOrThrow()
        api.failure = IOException("offline")

        val failure = repository.refresh(url, key)

        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals("<svg id=\"old\"/>", repository.cachedContent(key))
    }
}
