package dev.pschmitt.nyetbox.ui.common

import android.content.Context
import dev.pschmitt.nyetbox.data.repository.CachedDocument
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Everything a detail screen needs to render its documents that depends on files on disk (NBC-480):
 * the persisted copy per document id, and the full-screen viewer entry for each readable PDF. It is
 * resolved off the main thread by [documentMediaFlow] and handed to the UI as plain state, instead
 * of the screens probing the file system - and counting PDF pages - once per document on every
 * recomposition.
 */
data class DocumentMediaState(
    val localFiles: Map<Int, File> = emptyMap(),
    val viewerItems: Map<CachedDocument, ImageViewerItem> = emptyMap(),
)

/**
 * [documents] resolved against the persistent file cache on the IO dispatcher. [refreshTrigger]
 * re-resolves (e.g. after an on-demand download finished) without the documents changing.
 */
fun documentMediaFlow(
    context: Context,
    documents: Flow<List<CachedDocument>>,
    refreshTrigger: Flow<Int>,
    fileDownloadRepository: FileDownloadRepository,
): Flow<DocumentMediaState> =
    combine(documents, refreshTrigger) { docs, _ -> docs }
        .map { docs -> resolveDocumentMedia(context, docs, fileDownloadRepository::persistentFile) }
        .flowOn(Dispatchers.IO)

internal fun resolveDocumentMedia(
    context: Context,
    documents: List<CachedDocument>,
    persistentFile: (url: String, filename: String) -> File?,
): DocumentMediaState {
    val localFiles = HashMap<Int, File>()
    val viewerItems = LinkedHashMap<CachedDocument, ImageViewerItem>()
    documents.forEach { document ->
        val file = document.documentUrl?.let { persistentFile(it, document.filename) }
        if (file != null) localFiles[document.id] = file
        document.toDocumentViewerItem(context, file)?.let { viewerItems[document] = it }
    }
    return DocumentMediaState(localFiles, viewerItems)
}
