package dev.pschmitt.nyetbox.data.repository

import dev.pschmitt.nyetbox.data.api.MediaNetBoxApi
import dev.pschmitt.nyetbox.data.api.NetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import dev.pschmitt.nyetbox.data.db.ImageAttachmentDao
import dev.pschmitt.nyetbox.data.db.NetBoxModelDao
import dev.pschmitt.nyetbox.sync.SyncIssueReporter
import dev.pschmitt.nyetbox.ui.common.TestText
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MultipartBody
import okhttp3.RequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NBC-497/NBC-499: [MediaUploadRepository] pins its multipart requests and OPTIONS lookups to the
 * server captured when the operation started, and skips its follow-up cache refresh once that
 * server is no longer the active one.
 */
class MediaUploadServerPinningTest {
    private val a = ServerPin("a")
    private val b = ServerPin("b")
    private val docs = "api/plugins/netbox_documents/documents/"

    private class Side {
        val objects = FakeNetBoxObjectDao()
        val daos = FakeServerDaos(objects = objects)
    }

    private class UploadApi : MediaNetBoxApi {
        val calls = mutableListOf<Pair<String, ServerPin?>>()
        var onRequest: () -> Unit = {}
        var failure: Exception? = null

        private fun record(url: String, server: ServerPin?): JsonObject {
            calls += url to server
            onRequest()
            failure?.let { throw it }
            return JsonObject(mapOf("id" to JsonPrimitive(77)))
        }

        override suspend fun uploadFile(
            url: String,
            file: MultipartBody.Part,
            fields: Map<String, RequestBody>,
            server: ServerPin?,
        ): JsonObject = record(url, server)

        override suspend fun patchFile(
            url: String,
            file: MultipartBody.Part,
            fields: Map<String, RequestBody>,
            server: ServerPin?,
        ): JsonObject = record(url, server)
    }

    private class Content : MediaContent {
        override fun mimeType() = "image/png"

        override fun length() = 3L

        override fun open(): InputStream = ByteArrayInputStream(byteArrayOf(1, 2, 3))
    }

    private val sideA = Side()
    private val sideB = Side()
    private val guard = SwitchableServerGuard(sideA.daos, a)
    private val genericApi = PinRecordingApi()
    private val uploadApi = UploadApi()
    private var offline = false

    private val repository =
        MediaUploadRepository(
            api = uploadApi,
            genericApi = genericApi,
            imageAttachmentRepository =
                ImageAttachmentRepository(
                    unusedStub<NetBoxApi>(),
                    unusedStub<ImageAttachmentDao>(),
                    guard,
                ),
            genericObjectRepository =
                GenericObjectRepository(
                    genericApi,
                    sideB.objects,
                    Json,
                    SyncIssueReporter(),
                    guard,
                ),
            directoryRepository =
                DirectoryRepository(
                    genericApi,
                    unusedStub<NetBoxModelDao>(),
                    SyncIssueReporter(),
                    guard,
                ),
            isOffline = { offline },
            text = TestText,
            contentFor = { error("a test passes its own content") },
            serverGuard = guard,
        )

    private suspend fun uploadDocument() =
        repository.uploadDocumentContent(
            documentEndpointPath = docs,
            objectEndpointPath = "api/dcim/devices/",
            objectId = 4,
            content = Content(),
            filename = "manual",
            documentTypeValue = "manual",
        )

    private fun documentList() =
        PagedResponseDto(
            count = 1,
            results =
                listOf(
                    JsonObject(
                        mapOf("id" to JsonPrimitive(9), "display" to JsonPrimitive("a-document"))
                    )
                ),
        )

    @Test
    fun `an upload carries the captured pin and refreshes the cache of that server`() = runTest {
        genericApi.onList = { documentList() }

        val receipt = uploadDocument().getOrThrow()

        assertEquals(77, receipt.id)
        assertEquals(listOf(docs to a), uploadApi.calls)
        // The follow-up refresh asked the same server and wrote into its database, not the
        // injected (stand-in for the active) one.
        assertEquals(listOf<ServerPin?>(a), genericApi.pinsSeen)
        assertNotNull(sideA.objects.last)
        assertNull(sideB.objects.last)
    }

    @Test
    fun `a switch during the upload keeps the request on A and skips the follow-up refresh`() =
        runTest {
            genericApi.onList = { documentList() }
            uploadApi.onRequest = { guard.switchTo(sideB.daos, b) }

            val receipt = uploadDocument().getOrThrow()

            assertEquals(77, receipt.id)
            assertEquals(listOf(docs to a), uploadApi.calls)
            // No refresh ran, so no request was made for (or on behalf of) B and B's cache is
            // clean.
            assertTrue(genericApi.pinsSeen.isEmpty())
            assertNull(sideA.objects.last)
            assertNull(sideB.objects.last)
        }

    @Test
    fun `a removed server fails the upload without a refresh`() = runTest {
        uploadApi.failure = ServerChangedIOException("removed")
        genericApi.onList = { documentList() }

        val failure = uploadDocument()

        assertTrue(failure.exceptionOrNull() is ServerChangedIOException)
        assertEquals(listOf(docs to a), uploadApi.calls)
        assertTrue(genericApi.pinsSeen.isEmpty())
        assertNull(sideB.objects.last)
    }

    @Test
    fun `device type photos and attachment replacements are pinned too`() = runTest {
        repository.uploadDeviceTypePhotoContent(12, DeviceTypePhotoFace.Front, Content(), "front")
        guard.switchTo(sideB.daos, b)
        // A replacement with the new server active is pinned to B, and its refresh runs for B.
        uploadApi.failure = IllegalStateException("stop before the unused image repository")
        repository.replaceImageAttachmentContent("api/dcim/devices/", 4, 8, Content(), "photo")

        assertEquals(
            listOf<ServerPin?>(a, b),
            uploadApi.calls.map { it.second },
        )
        assertEquals("api/dcim/device-types/12/", uploadApi.calls.first().first)
    }

    @Test
    fun `offline mode refuses the upload before any request`() = runTest {
        offline = true

        val failure = uploadDocument()

        assertTrue(failure.exceptionOrNull() is IllegalStateException)
        assertTrue(uploadApi.calls.isEmpty())
    }

    @Test
    fun `the image attachment choices memo is keyed by the pin`() = runTest {
        genericApi.options =
            JsonObject(
                mapOf(
                    "actions" to
                        JsonObject(
                            mapOf(
                                "POST" to
                                    JsonObject(
                                        mapOf(
                                            "object_type" to
                                                JsonObject(
                                                    mapOf(
                                                        "choices" to
                                                            JsonArray(
                                                                listOf(
                                                                    JsonObject(
                                                                        mapOf(
                                                                            "value" to
                                                                                JsonPrimitive(
                                                                                    "dcim.device"
                                                                                )
                                                                        )
                                                                    )
                                                                )
                                                            )
                                                    )
                                                )
                                        )
                                    )
                            )
                        )
                )
            )

        assertTrue(repository.supportsImageAttachments("api/dcim/devices/"))
        assertTrue(repository.supportsImageAttachments("api/dcim/devices/"))
        assertEquals(listOf<ServerPin?>(a), genericApi.pinsSeen)

        // Another server's OPTIONS are fetched afresh (A's memo is not reused), pinned to B.
        guard.switchTo(sideB.daos, b)
        assertTrue(repository.supportsImageAttachments("api/dcim/devices/"))
        assertEquals(listOf<ServerPin?>(a, b), genericApi.pinsSeen)
    }
}
