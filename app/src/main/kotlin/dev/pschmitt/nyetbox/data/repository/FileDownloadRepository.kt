package dev.pschmitt.nyetbox.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.api.ServerChangedIOException
import dev.pschmitt.nyetbox.data.api.ServerPin
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.NoActiveServerGuard
import dev.pschmitt.nyetbox.di.DownloadClient
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.UserFacingException
import dev.pschmitt.nyetbox.ui.common.textResolver
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The actual download-or-revalidate mechanics behind [FileDownloadRepository.downloadToPersistent]
 * (NBC-434), pulled out as a plain, `Context`-free function so it can be unit tested directly
 * against a [okhttp3.mockwebserver.MockWebServer] instead of needing an Android `Context` (this
 * project has no Robolectric) to reach a real cache directory. Must run on a background
 * dispatcher - callers are responsible for that, same as before this was extracted.
 *
 * Verified live against a real deployment (netbox.example.com): its media server ignores
 * `If-Modified-Since` entirely and always answers 200 with the full body, even when the file is
 * byte-for-byte identical - conditional GET alone would have turned every 24h full-sync pass into a
 * full re-download of every cached attachment (hundreds of files, hundreds of MB), the exact
 * bandwidth waste this ticket exists to avoid. [isUnchangedByHead] is tried first specifically to
 * cover that case: a HEAD carries no body either way, so a server that *does* honor conditional
 * requests answers 304 there too, and one that doesn't still lets us compare `Content-Length`
 * against the cached file size without ever pulling the body over the wire.
 */
internal fun downloadOrRevalidate(
    okHttpClient: OkHttpClient,
    url: String,
    target: File,
    revalidate: Boolean,
    onBytesDownloaded: (Long) -> Unit = {},
    server: ServerPin? = null,
): File {
    val existing = target.isFile && target.length() > 0L
    if (existing && !revalidate) return target
    if (existing && isUnchangedByHead(okHttpClient, url, target, server)) {
        target.setLastModified(System.currentTimeMillis())
        return target
    }
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, "${target.name}.part")
    okHttpClient.newCall(pinnedRequest(url, server).build()).execute().use { response ->
        if (!response.isSuccessful) {
            throw UserFacingException(
                R.string.file_download_failed_http,
                "Download failed: HTTP ${response.code}",
                response.code,
            )
        }
        response.body.byteStream().use { input ->
            temp.outputStream().use { output ->
                input.copyToWithProgress(output, onBytesDownloaded)
            }
        }
    }
    if (!temp.renameTo(target)) {
        throw UserFacingException(
            R.string.file_download_could_not_finalize_attachment,
            "Couldn't finalize downloaded attachment",
        )
    }
    return target
}

/**
 * Rate limiter for progress callbacks (NBC-484): [shouldEmit] is `true` at most once per
 * [intervalNanos] (4 Hz by default), so a download reading 8 KB chunks no longer pushes a progress
 * update - a worker `setProgress` plus a notification rebuild - for every chunk. Callers always
 * emit the final value themselves so the last reported total is exact.
 */
internal class ProgressThrottle(
    private val intervalNanos: Long = DEFAULT_PROGRESS_INTERVAL_NANOS,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var lastEmit = 0L
    private var hasEmitted = false

    fun shouldEmit(): Boolean {
        val now = nanoTime()
        if (hasEmitted && now - lastEmit < intervalNanos) return false
        hasEmitted = true
        lastEmit = now
        return true
    }

    companion object {
        const val DEFAULT_PROGRESS_INTERVAL_NANOS = 250_000_000L
    }
}

/**
 * Like [java.io.InputStream.copyTo], but reports the running byte count (NBC-331) so a caller can
 * surface live "N bytes downloaded" progress - throttled to ~4 Hz by [throttle] (NBC-484), with the
 * final total always reported.
 */
internal fun java.io.InputStream.copyToWithProgress(
    output: java.io.OutputStream,
    onBytesDownloaded: (Long) -> Unit,
    throttle: ProgressThrottle = ProgressThrottle(),
): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var bytesCopied = 0L
    var lastReported = -1L
    var bytes = read(buffer)
    while (bytes >= 0) {
        output.write(buffer, 0, bytes)
        bytesCopied += bytes
        if (throttle.shouldEmit()) {
            onBytesDownloaded(bytesCopied)
            lastReported = bytesCopied
        }
        bytes = read(buffer)
    }
    if (bytesCopied != lastReported) onBytesDownloaded(bytesCopied)
    return bytesCopied
}

/**
 * Cheap staleness check with zero body bytes transferred either way: a HEAD carrying the same
 * `If-Modified-Since` header a conditional GET would use, so a compliant server can still answer
 * 304 directly; otherwise falls back to comparing the HEAD response's `Content-Length` against the
 * cached file's size, which is the only signal a non-compliant server (confirmed live: NetBox's own
 * `/media/` static-file serving) gives us for free. A HEAD that fails outright (network error, 405
 * Method Not Allowed, no `Content-Length` header) is treated as "can't tell, redownload" rather
 * than risking silently keeping stale content.
 */
private fun isUnchangedByHead(
    okHttpClient: OkHttpClient,
    url: String,
    target: File,
    server: ServerPin?,
): Boolean =
    runCatching {
            val request =
                pinnedRequest(url, server)
                    .head()
                    .header("If-Modified-Since", httpDate(target.lastModified()))
                    .build()
            okHttpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 304 -> true
                    response.isSuccessful ->
                        response.header("Content-Length")?.toLongOrNull() == target.length()
                    else -> false
                }
            }
        }
        .getOrDefault(false)

/**
 * A request for [url] tagged with the [server] it was issued for (NBC-497), so [AuthInterceptor]
 * sends that server's token - not whichever server is active when the request is finally sent,
 * which would hand the other server's token to this URL's host.
 */
internal fun pinnedRequest(url: String, server: ServerPin?): Request.Builder =
    Request.Builder().url(url).apply { if (server != null) tag(ServerPin::class.java, server) }

/** RFC 1123 (`If-Modified-Since`-compatible) rendering of an epoch-millis timestamp. */
internal fun httpDate(epochMillis: Long): String =
    DateTimeFormatter.RFC_1123_DATE_TIME.format(
        Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC)
    )

/**
 * Downloads a NetBox attachment (document, image, ...) to the app's cache dir, ready to be opened
 * via FileProvider. Uses [DownloadClient] (auth only, no base-URL rewriting - the media URL NetBox
 * returned is already complete/correct) - NetBox media URLs commonly require the API token too, not
 * just the REST API itself (confirmed against a real instance: unauthenticated media requests 302
 * to the login page).
 */
@Singleton
class FileDownloadRepository
internal constructor(
    private val okHttpClient: OkHttpClient,
    private val filesDir: () -> File,
    private val cacheDir: () -> File,
    private val serverProfiles: () -> List<ServerProfile>,
    private val activeServer: () -> ServerProfile?,
    private val text: TextResolver,
    private val serverGuard: ActiveServerGuard = NoActiveServerGuard,
) {
    // The seams above (directories, profiles, text) are what `Context` and `SettingsRepository`
    // provide; unit tests supply temp directories and fake profiles instead (NBC-499).
    @Inject
    constructor(
        @DownloadClient okHttpClient: OkHttpClient,
        @ApplicationContext context: Context,
        settingsRepository: SettingsRepository,
        serverGuard: ActiveServerGuard = NoActiveServerGuard,
    ) : this(
        okHttpClient,
        { context.filesDir },
        { context.cacheDir },
        { settingsRepository.serverProfiles.value },
        { settingsRepository.activeServer.value },
        context.textResolver(),
        serverGuard,
    )

    data class PersistentStats(val fileCount: Int, val bytes: Long)

    fun persistentStats(): PersistentStats {
        val files = persistentDirectory().listFiles().orEmpty().filter { it.isFile }
        return PersistentStats(files.size, files.sumOf { it.length() })
    }

    /**
     * Returns a previously synced durable copy, if one exists for this exact media URL.
     *
     * Some callers use a generated logical name (for example, `device-type-72-front`) while the
     * sync worker uses that same name to derive the stored extension from the downloaded media.
     * Resolve the URL hash independently of the requested display name so those callers still find
     * `hash.png`/`hash.avif` in the offline cache.
     */
    fun persistentFile(url: String, filename: String): File? =
        persistentFileIn(persistentDirectory(), url, filename)

    /** Like [persistentFile], in the namespace directory [server] was captured for (NBC-500). */
    fun persistentFile(url: String, filename: String, server: ActiveServerToken): File? =
        persistentFileIn(persistentDirectoryFor(server), url, filename)

    private fun persistentFileIn(directory: File, url: String, filename: String): File? {
        // NBC-480: answered from an in-memory index of the persistent directory (built by one
        // listing per directory per process, then maintained by every write below) plus a memoized
        // URL hash - no SHA-256, no directory listing and no `isFile` probe per call, which used to
        // happen once per document on every composition of a detail screen.
        val candidates = indexFor(directory).byHash[persistentHash(url)] ?: return null
        val exactName = persistentPath(url, filename).name
        val hit = candidates.firstOrNull { it.name == exactName } ?: candidates.firstOrNull()
        // One cheap stat on the hit guards against a file removed behind our back.
        return hit?.takeIf { it.exists() }
    }

    /** Looks up a durable copy by URL alone, for callers with no meaningful display filename. */
    fun persistentFile(url: String): File? = persistentFile(url, "")

    /**
     * Downloads an attachment into filesDir so Android's cache eviction cannot remove it.
     *
     * @param revalidate NBC-434: when `false` (the default, used by incremental sync passes and
     *   every on-demand caller), an existing persisted file is trusted as-is with zero network
     *   cost - this is deliberately how the app has always behaved for a normal sync. When `true`
     *   (only the 24h/forced full sync pass sets this), an existing file is instead revalidated
     *   with a conditional `If-Modified-Since` request: a 304 keeps the file untouched (just bumps
     *   its local mtime so the next check window moves forward), while a 200 means the server has
     *   new content and replaces it - the only way a NetBox-side replacement of the same URL's
     *   media (e.g. a re-uploaded rack photo) is ever picked up, since the file would otherwise be
     *   trusted forever once downloaded once.
     */
    suspend fun downloadToPersistent(
        url: String,
        filename: String,
        revalidate: Boolean = false,
        onBytesDownloaded: (Long) -> Unit = {},
        server: ActiveServerToken = serverGuard.capture(),
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                // NBC-497: the request carries the captured server's token and the file lands in
                // that server's namespace directory, whichever server is active by the time the
                // download finishes. A sync pass passes its own token so every file of the pass
                // belongs to the one server the pass started for.
                downloadOrRevalidate(
                        okHttpClient,
                        url,
                        persistentPath(url, filename, persistentDirectoryFor(server)),
                        revalidate,
                        onBytesDownloaded,
                        server.server,
                    )
                    .also(::registerPersistent)
            }
        }

    /** Stores a generated or API-exported artifact alongside durable attachments. */
    suspend fun writeToPersistent(
        url: String,
        filename: String,
        content: String,
        directory: File = persistentDirectory(),
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = persistentPath(url, filename, directory)
                target.parentFile?.mkdirs()
                val temp = File(target.parentFile, "${target.name}.part")
                temp.writeText(content)
                if (target.exists() && !target.delete()) {
                    error(text.string(R.string.file_download_could_not_replace_cache_file))
                }
                check(temp.renameTo(target)) {
                    text.string(R.string.file_download_could_not_finalize_cache_file)
                }
                registerPersistent(target)
                target
            }
        }

    suspend fun downloadToCache(
        url: String,
        filename: String,
        server: ActiveServerToken = serverGuard.capture(),
    ): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val downloadsDir = transientDirectoryFor(server)
                okHttpClient.newCall(pinnedRequest(url, server.server).build()).execute().use {
                    response ->
                    if (!response.isSuccessful) {
                        error(text.string(R.string.file_download_failed_http, response.code))
                    }
                    downloadsDir.mkdirs()
                    val safeFilename = filename.substringAfterLast('/').substringAfterLast('\\')
                    val outFile = File(downloadsDir, safeFilename.ifBlank { "attachment" })
                    response.body.byteStream().use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    outFile
                }
            }
        }

    /**
     * The persistent directory of the server that is active right now. A caller that writes after a
     * network request captures it before the request and passes it to [writeToPersistent], so the
     * file lands in that server's namespace even if the user switched servers meanwhile (NBC-493).
     */
    fun activePersistentDirectory(): File = persistentDirectory()

    /**
     * The persistent directory of the server [server] was captured for (NBC-497). Resolved by the
     * pinned profile's namespace, so it is the same directory however long ago the capture was; a
     * server removed meanwhile fails with [ServerChangedIOException] instead of falling back to the
     * active one.
     */
    fun persistentDirectoryFor(server: ActiveServerToken): File =
        namespaceFor(server.server)?.let { directoryForNamespace(it) } ?: persistentDirectory()

    private fun transientDirectoryFor(server: ActiveServerToken): File =
        namespaceFor(server.server)?.let { File(cacheDir(), "downloads/$it") }
            ?: transientDirectory()

    private fun namespaceFor(pin: ServerPin?): String? = pin?.let {
        serverProfiles().firstOrNull { profile -> profile.id == it.serverId }?.cacheNamespace
            ?: throw ServerChangedIOException("The server this download was issued for was removed")
    }

    private fun directoryForNamespace(namespace: String): File {
        val root = File(filesDir(), "offline-attachments")
        return if (namespace == LEGACY_CACHE_NAMESPACE) root else File(root, namespace)
    }

    private fun persistentPath(
        url: String,
        filename: String,
        directory: File = persistentDirectory(),
    ): File {
        val hash = persistentHash(url)
        val extension =
            filename
                .substringAfterLast('.', "")
                .takeIf { it.length in 1..10 && it.all(Char::isLetterOrDigit) }
                ?.let { ".${it.lowercase()}" } ?: ""
        return File(directory, "$hash$extension")
    }

    /**
     * Deletes durable media for one profile, called only after the user confirms profile removal.
     */
    suspend fun deletePersistentCache(profile: ServerProfile) =
        withContext(Dispatchers.IO) {
            val root = File(filesDir(), "offline-attachments")
            val directory =
                if (profile.cacheNamespace == LEGACY_CACHE_NAMESPACE) root
                else File(root, profile.cacheNamespace)
            directory.deleteRecursively()
            persistentIndexes.remove(directory.absolutePath)
            if (profile.cacheNamespace == LEGACY_CACHE_NAMESPACE) persistentIndexes.clear()
        }

    private fun persistentDirectory(): File {
        val namespace = activeServer()?.cacheNamespace
        return if (namespace == null) File(filesDir(), "offline-attachments")
        else directoryForNamespace(namespace)
    }

    private fun transientDirectory(): File {
        val namespace = activeServer()?.cacheNamespace ?: LEGACY_CACHE_NAMESPACE
        return File(cacheDir(), "downloads/$namespace")
    }

    private companion object {
        const val LEGACY_CACHE_NAMESPACE = "legacy"
        const val MAX_MEMOIZED_HASHES = 20_000
    }

    /** `hash -> files` of one persistent directory; see [persistentFile]. */
    private class PersistentIndex(val byHash: ConcurrentHashMap<String, List<File>>)

    private val persistentIndexes = ConcurrentHashMap<String, PersistentIndex>()
    private val hashMemo = ConcurrentHashMap<String, String>()

    private fun indexFor(directory: File): PersistentIndex =
        persistentIndexes.computeIfAbsent(directory.absolutePath) {
            val byHash = ConcurrentHashMap<String, List<File>>()
            directory
                .listFiles()
                .orEmpty()
                .filter { it.isFile && !it.name.endsWith(".part") }
                .forEach { file ->
                    val hash = file.name.substringBeforeLast('.', file.name)
                    byHash.merge(hash, listOf(file)) { old, added -> old + added }
                }
            PersistentIndex(byHash)
        }

    /** Records a file this repository just wrote, so [persistentFile] finds it immediately. */
    private fun registerPersistent(file: File) {
        val directory = file.parentFile ?: return
        val hash = file.name.substringBeforeLast('.', file.name)
        indexFor(directory).byHash.merge(hash, listOf(file)) { old, added ->
            if (old.any { it.name == added.first().name }) old else old + added
        }
    }

    private fun persistentHash(url: String): String {
        hashMemo[url]?.let {
            return it
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val hash = digest.joinToString("") { "%02x".format(it) }
        if (hashMemo.size >= MAX_MEMOIZED_HASHES) hashMemo.clear()
        hashMemo[url] = hash
        return hash
    }
}
