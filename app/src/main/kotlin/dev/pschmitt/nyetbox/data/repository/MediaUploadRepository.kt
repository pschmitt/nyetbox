package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.GenericNetBoxApi
import dev.pschmitt.nyetbox.data.api.MediaNetBoxApi
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.textResolver
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

data class MediaUploadReceipt(val id: Int?)

/** The bytes and metadata of one picked file; the app reads them from a `ContentResolver`. */
internal interface MediaContent {
    fun mimeType(): String?

    fun length(): Long?

    fun open(): InputStream?
}

private class ResolverMediaContent(
    private val resolver: android.content.ContentResolver,
    private val uri: Uri,
) : MediaContent {
    override fun mimeType(): String? = resolver.getType(uri)

    override fun length(): Long? = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }

    override fun open(): InputStream? = resolver.openInputStream(uri)
}

/** Explicit, online-only multipart uploads. All reads after a successful upload refresh Room. */
@Singleton
class MediaUploadRepository
internal constructor(
    private val api: MediaNetBoxApi,
    private val genericApi: GenericNetBoxApi,
    private val imageAttachmentRepository: ImageAttachmentRepository,
    private val genericObjectRepository: GenericObjectRepository,
    private val directoryRepository: DirectoryRepository,
    private val isOffline: () -> Boolean,
    private val text: TextResolver,
    private val contentFor: (Uri) -> MediaContent,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    // The offline flag, text and content access are what `SettingsRepository` and `Context`
    // provide; unit tests supply plain lambdas and in-memory content instead (NBC-499).
    @Inject
    constructor(
        api: MediaNetBoxApi,
        genericApi: GenericNetBoxApi,
        imageAttachmentRepository: ImageAttachmentRepository,
        genericObjectRepository: GenericObjectRepository,
        directoryRepository: DirectoryRepository,
        settingsRepository: SettingsRepository,
        @ApplicationContext context: Context,
        serverGuard: ActiveServerGuard = NoActiveServerGuard,
    ) : this(
        api,
        genericApi,
        imageAttachmentRepository,
        genericObjectRepository,
        directoryRepository,
        { settingsRepository.offlineMode.value },
        context.textResolver(),
        { uri -> ResolverMediaContent(context.contentResolver, uri) },
        serverGuard,
    )

    // The OPTIONS choices belong to one server, so each memo remembers the pin it was fetched for
    // and is refetched for another server (NBC-497).
    private var imageAttachmentContentTypesCache: Pair<ServerPin?, List<String>>? = null
    private var documentContentTypesCache: Triple<ServerPin?, String, List<String>>? = null

    /**
     * Whether NetBox's `api/extras/image-attachments/` endpoint accepts this object type - not
     * every model (e.g. `users.permission`) supports image attachments. Determined the same way
     * [JournalEntryRepository] resolves `assigned_object_type`: DRF's `OPTIONS` response enumerates
     * a `ChoiceField`'s valid values, here for `object_type`. Fails open (returns true) when the
     * choices can't be determined - e.g. offline - so the upload option isn't hidden by a transient
     * failure.
     */
    suspend fun supportsImageAttachments(endpointPath: String): Boolean {
        val objectType =
            runCatching { contentTypeForEndpoint(endpointPath) }.getOrNull() ?: return true
        val pin = serverGuard.capture().server
        val choices =
            imageAttachmentContentTypesCache?.takeIf { it.first == pin }?.second
                ?: objectTypeChoices(IMAGE_ATTACHMENTS_ENDPOINT_PATH, pin).also {
                    imageAttachmentContentTypesCache = pin to it
                }
        return choices.isEmpty() || objectType in choices
    }

    /** Same idea as [supportsImageAttachments], but for the (optional) NetBox Documents plugin. */
    suspend fun supportsDocuments(endpointPath: String): Boolean {
        val objectType =
            runCatching { contentTypeForEndpoint(endpointPath) }.getOrNull() ?: return true
        val docEndpointPath = documentEndpointPath() ?: return true
        val pin = serverGuard.capture().server
        val cached = documentContentTypesCache
        val choices =
            if (cached != null && cached.first == pin && cached.second == docEndpointPath)
                cached.third
            else
                objectTypeChoices(docEndpointPath, pin).also {
                    documentContentTypesCache = Triple(pin, docEndpointPath, it)
                }
        return choices.isEmpty() || objectType in choices
    }

    private suspend fun documentEndpointPath(): String? =
        directoryRepository
            .cachedModels()
            .filter { model ->
                model.appKey.contains("document", ignoreCase = true) &&
                    model.modelKey.contains("document", ignoreCase = true)
            }
            .firstOrNull { model -> !model.modelKey.contains("type", ignoreCase = true) }
            ?.endpointPath

    private suspend fun objectTypeChoices(endpointPath: String, pin: ServerPin?): List<String> =
        runCatching {
                val options = genericApi.getObjectOptions(endpointPath, pin)
                val actions = options["actions"]?.jsonObject
                (actions?.get("POST") ?: actions?.get("PUT"))
                    ?.jsonObject
                    ?.get("object_type")
                    ?.jsonObject
                    ?.get("choices")
                    ?.jsonArray
                    ?.mapNotNull { it.jsonObject["value"]?.jsonPrimitive?.contentOrNull }
                    .orEmpty()
            }
            .getOrDefault(emptyList())

    suspend fun uploadImageAttachment(
        endpointPath: String,
        objectId: Int,
        uri: Uri,
        filename: String,
    ): Result<MediaUploadReceipt> =
        uploadImageAttachmentContent(endpointPath, objectId, contentFor(uri), filename)

    internal suspend fun uploadImageAttachmentContent(
        endpointPath: String,
        objectId: Int,
        content: MediaContent,
        filename: String,
    ): Result<MediaUploadReceipt> =
        upload(
            operation = { pin ->
                val objectType = contentTypeForEndpoint(endpointPath)
                api.uploadFile(
                    "api/extras/image-attachments/",
                    filePart("image", content, filename),
                    fields(
                        "object_type" to objectType,
                        "object_id" to objectId.toString(),
                        "name" to filenameWithMimeExtension(filename, content.mimeType()),
                    ),
                    pin,
                )
            },
            afterUpload = {
                imageAttachmentRepository.refresh(contentTypeForEndpoint(endpointPath), objectId)
            },
        )

    suspend fun replaceImageAttachment(
        endpointPath: String,
        objectId: Int,
        attachmentId: Int,
        uri: Uri,
        filename: String,
    ): Result<MediaUploadReceipt> =
        replaceImageAttachmentContent(
            endpointPath,
            objectId,
            attachmentId,
            contentFor(uri),
            filename,
        )

    internal suspend fun replaceImageAttachmentContent(
        endpointPath: String,
        objectId: Int,
        attachmentId: Int,
        content: MediaContent,
        filename: String,
    ): Result<MediaUploadReceipt> =
        upload(
            operation = { pin ->
                api.patchFile(
                    "${IMAGE_ATTACHMENTS_ENDPOINT_PATH}$attachmentId/",
                    filePart("image", content, filename),
                    server = pin,
                )
            },
            afterUpload = {
                imageAttachmentRepository.refresh(contentTypeForEndpoint(endpointPath), objectId)
            },
        )

    suspend fun uploadDeviceTypePhoto(
        deviceTypeId: Int,
        face: DeviceTypePhotoFace,
        uri: Uri,
        filename: String,
    ): Result<MediaUploadReceipt> =
        uploadDeviceTypePhotoContent(deviceTypeId, face, contentFor(uri), filename)

    internal suspend fun uploadDeviceTypePhotoContent(
        deviceTypeId: Int,
        face: DeviceTypePhotoFace,
        content: MediaContent,
        filename: String,
    ): Result<MediaUploadReceipt> =
        upload(
            operation = { pin ->
                api.patchFile(
                    "${NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH}$deviceTypeId/",
                    filePart(face.fieldName, content, filename),
                    server = pin,
                )
            },
            afterUpload = {},
        )

    suspend fun uploadDocument(
        documentEndpointPath: String,
        objectEndpointPath: String,
        objectId: Int,
        uri: Uri,
        filename: String,
        documentTypeValue: String,
    ): Result<MediaUploadReceipt> =
        uploadDocumentContent(
            documentEndpointPath,
            objectEndpointPath,
            objectId,
            contentFor(uri),
            filename,
            documentTypeValue,
        )

    internal suspend fun uploadDocumentContent(
        documentEndpointPath: String,
        objectEndpointPath: String,
        objectId: Int,
        content: MediaContent,
        filename: String,
        documentTypeValue: String,
    ): Result<MediaUploadReceipt> =
        upload(
            operation = { pin ->
                api.uploadFile(
                    documentEndpointPath,
                    filePart("file", content, filename),
                    fields(
                        "name" to filenameWithMimeExtension(filename, content.mimeType()),
                        "document_type" to documentTypeValue,
                        "object_type" to contentTypeForEndpoint(objectEndpointPath),
                        "object_id" to objectId.toString(),
                    ),
                    pin,
                )
            },
            afterUpload = { genericObjectRepository.syncAll(documentEndpointPath) },
        )

    private suspend fun upload(
        operation: suspend (ServerPin?) -> kotlinx.serialization.json.JsonObject,
        afterUpload: suspend () -> Unit,
    ): Result<MediaUploadReceipt> =
        withContext(Dispatchers.IO) {
            if (isOffline()) {
                return@withContext Result.failure(
                    IllegalStateException(text.string(R.string.media_uploads_unavailable_offline))
                )
            }
            runCatching {
                // NBC-497: the upload is pinned to the server captured here. The follow-up cache
                // refreshes would fetch this object id from whichever server is active by then, so
                // they are skipped when the server changed meanwhile (the next sync catches up).
                val server = serverGuard.capture()
                val response = operation(server.server)
                if (serverGuard.isCurrent(server.epoch)) afterUpload()
                MediaUploadReceipt(response["id"]?.toString()?.toIntOrNull())
            }
        }

    private fun fields(vararg values: Pair<String, String>): Map<String, RequestBody> =
        values.associate { (key, value) ->
            key to value.toRequestBody("text/plain".toMediaTypeOrNull())
        }

    private fun filePart(
        field: String,
        content: MediaContent,
        filename: String,
    ): MultipartBody.Part {
        val mediaTypeName = content.mimeType()
        val mediaType = mediaTypeName?.toMediaTypeOrNull()
        val uploadFilename = filenameWithMimeExtension(filename, mediaTypeName)
        val body =
            object : RequestBody() {
                override fun contentType() = mediaType

                override fun contentLength(): Long = content.length() ?: super.contentLength()

                override fun writeTo(sink: okio.BufferedSink) {
                    content.open().use { input ->
                        requireNotNull(input) {
                            text.string(R.string.media_could_not_open_selected_file)
                        }
                        input.copyTo(sink.outputStream())
                    }
                }
            }
        return MultipartBody.Part.createFormData(field, uploadFilename.safeFilename(), body)
    }

    private fun String.safeFilename(): String =
        substringAfterLast('/').substringAfterLast('\\').ifBlank { "upload" }

    companion object {
        private const val IMAGE_ATTACHMENTS_ENDPOINT_PATH = "api/extras/image-attachments/"

        fun contentTypeForEndpoint(endpointPath: String): String {
            val segments = endpointPath.trim('/').split('/')
            require(segments.size >= 3) { "Unsupported NetBox endpoint: $endpointPath" }
            val app =
                if (segments[1] == "plugins" && segments.size >= 4) segments[2] else segments[1]
            val model = segments.last().removeSuffix("s").replace("-", "").replace("_", "")
            return "$app.$model"
        }

        /** Preserve a provider's filename, adding a MIME-derived extension when it is absent. */
        fun filenameWithMimeExtension(filename: String, mimeType: String?): String {
            val clean =
                filename.substringAfterLast('/').substringAfterLast('\\').ifBlank { "upload" }
            if (clean.substringAfterLast('.', "").isNotBlank()) return clean
            val extension =
                MIME_EXTENSIONS[mimeType?.substringBefore(';')?.lowercase()] ?: return clean
            return "$clean.$extension"
        }

        private val MIME_EXTENSIONS =
            mapOf(
                "application/pdf" to "pdf",
                "application/msword" to "doc",
                "application/rtf" to "rtf",
                "application/zip" to "zip",
                "application/x-7z-compressed" to "7z",
                "application/vnd.ms-excel" to "xls",
                "application/vnd.ms-powerpoint" to "ppt",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" to
                    "pptx",
                "image/avif" to "avif",
                "image/bmp" to "bmp",
                "image/gif" to "gif",
                "image/heic" to "heic",
                "image/heif" to "heif",
                "image/jpeg" to "jpg",
                "image/jpg" to "jpg",
                "image/png" to "png",
                "image/webp" to "webp",
                "text/csv" to "csv",
                "text/plain" to "txt",
            )
    }
}

enum class DeviceTypePhotoFace(val fieldName: String, @StringRes val labelRes: Int) {
    Front("front_image", R.string.media_front_photo),
    Rear("rear_image", R.string.media_rear_photo),
}
