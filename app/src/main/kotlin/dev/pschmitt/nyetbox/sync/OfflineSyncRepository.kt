package dev.pschmitt.nyetbox.sync

import android.content.Context
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.ActiveServerChangedException
import dev.pschmitt.nyetbox.data.db.ActiveServerGuard
import dev.pschmitt.nyetbox.data.db.ActiveServerLock
import dev.pschmitt.nyetbox.data.db.ActiveServerToken
import dev.pschmitt.nyetbox.data.db.CacheDaos
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.db.SyncStateDao
import dev.pschmitt.nyetbox.data.db.SyncStateEntity
import dev.pschmitt.nyetbox.data.db.requireStillActive
import dev.pschmitt.nyetbox.data.db.staleOrNull
import dev.pschmitt.nyetbox.data.repository.CustomFieldRepository
import dev.pschmitt.nyetbox.data.repository.DashboardRepository
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DeviceTypeRepository
import dev.pschmitt.nyetbox.data.repository.DirectoryRepository
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.ImageAttachmentRepository
import dev.pschmitt.nyetbox.data.repository.LastSyncSummary
import dev.pschmitt.nyetbox.data.repository.ListSyncStats
import dev.pschmitt.nyetbox.data.repository.OfflineAttachment
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.ProgressThrottle
import dev.pschmitt.nyetbox.data.repository.RackElevationRepository
import dev.pschmitt.nyetbox.data.repository.RackFace
import dev.pschmitt.nyetbox.data.repository.ReconciliationSummary
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.SvgDiagramRepository
import dev.pschmitt.nyetbox.data.repository.TopologyRepository
import dev.pschmitt.nyetbox.data.repository.cableTraceStartTarget
import dev.pschmitt.nyetbox.data.repository.cableTraceSvgCacheKey
import dev.pschmitt.nyetbox.data.repository.permanentHttpCode
import dev.pschmitt.nyetbox.data.repository.rackElevationSvgCacheKey
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.ui.common.TextResolver
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.displayMessage
import dev.pschmitt.nyetbox.ui.common.textResolver
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import retrofit2.HttpException
import timber.log.Timber

data class OfflineSyncSummary(
    val devices: Int,
    val genericObjects: Int,
    val durableAttachments: Int,
    val reconciliation: ReconciliationSummary = ReconciliationSummary(),
    /** True when the pass was skipped because the cache is fresh (NBC-427). */
    val skipped: Boolean = false,
    val isFullSync: Boolean = false,
    /** Non-fatal per-step problems of this pass (NBC-455 sync history). */
    val warnings: List<String> = emptyList(),
)

/**
 * A failed sync pass, carrying the per-step warnings collected before it failed (NBC-455), so the
 * sync history can show them next to the error. [cause] is the original error.
 */
class SyncPassException(
    message: String?,
    val warnings: List<String>,
    val isFullSync: Boolean,
    cause: Throwable,
) : Exception(message, cause)

/** What the item counter of a [SyncProgress] counts (identity for logic, label for display). */
enum class SyncItemKind(@StringRes val labelRes: Int) {
    Models(R.string.sync_item_kind_models),
    ImagesDocuments(R.string.sync_item_kind_images_documents),
}

data class SyncProgress(
    val message: String,
    val step: Int,
    val totalSteps: Int,
    val itemKind: SyncItemKind? = null,
    val itemCompleted: Int? = null,
    val itemTotal: Int? = null,
    /**
     * Running total of bytes downloaded so far during the current attachment-download step
     * (NBC-331). There's no cheap, honest "bytes total" to pair it with - discovering that upfront
     * would mean a HEAD request per attachment before starting, exactly the per-file network cost
     * [FileDownloadRepository]'s revalidate-avoidance design elsewhere in this sync exists to skip
     * - so this is presented as a live running count, not a fraction of a known target.
     */
    val bytesDownloaded: Long? = null,
    /**
     * Whether this step belongs to a full (24h-interval/forced) pass rather than a routine
     * incremental one (NBC-435) - surfaced so the UI/notification can tell the user "this is a
     * quick check" from "this is the full reconciliation pass" instead of showing identical text
     * either way.
     */
    val isFullSync: Boolean = false,
    /** How much of the pass is done (0..1), see [SyncProgressScale]; null when only steps count. */
    val fraction: Float? = null,
)

/** What a progress bar shows for this progress, 0..1. */
internal fun SyncProgress.barFraction(): Float =
    (fraction ?: (step.toFloat() / totalSteps.coerceAtLeast(1))).coerceIn(0f, 1f)

internal fun SyncProgress.itemProgressText(): UiText? =
    if (itemKind != null && itemCompleted != null && itemTotal != null && itemTotal >= 0) {
        UiText.Resource(
            R.string.sync_item_progress,
            listOf(itemCompleted, itemTotal, UiText.Resource(itemKind.labelRes)),
        )
    } else {
        null
    }

internal fun SyncProgress.notificationSubText(): UiText =
    UiText.Joined(
        buildList {
            add(
                UiText.Resource(
                    if (isFullSync) R.string.sync_progress_full_sync
                    else R.string.sync_progress_quick_sync
                )
            )
            add(
                UiText.Raw(
                    "${step.coerceIn(0, totalSteps.coerceAtLeast(1))}/${totalSteps.coerceAtLeast(1)}"
                )
            )
            itemProgressText()?.let(::add)
        },
        " · ",
    )

internal fun SyncProgress.notificationText(): UiText =
    UiText.Joined(listOfNotNull(UiText.Raw(message), itemProgressText()), "\n")

/**
 * How long a cache is allowed to rely on incremental (`last_updated`-filtered) syncs before the
 * next sync forces a full, unfiltered pass. Incremental syncs can't see objects deleted on the
 * server since they only ask for what changed - a periodic full pass is what actually reconciles
 * those deletions (see the pruning step in [OfflineSyncRepository.syncAllLocked]).
 */
private val FULL_SYNC_INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(24)

/**
 * How recently a sync pass must have completed successfully for a *new* pass to short-circuit as a
 * no-op (NBC-427) - guards against the missed-periodic-work-plus-startup-work race (WorkManager
 * starting an overdue `PeriodicWorkRequest` the moment the process comes up, then NBC-370's delayed
 * startup work firing 10s later) and against a plain rapid reopen, both of which otherwise run the
 * entire ~600-request pass again for data that cannot have changed in the interim.
 */
private val SYNC_FRESHNESS_WINDOW_MILLIS = TimeUnit.MINUTES.toMillis(5)

/**
 * Endpoints or files fetched at once. Low on purpose: a small NetBox may only run a handful of
 * workers, and saturating it doesn't finish sooner.
 */
internal const val SYNC_CONCURRENCY = 3

/**
 * Generic-model endpoints excluded from the per-model sync loop even though
 * [dev.pschmitt.nyetbox.data.repository.DirectoryRepository] discovers them as ordinary paginated
 * collections (NBC-429). `api/core/object-changes/` has no `last_updated` field (it has `time`), so
 * the per-endpoint watermark (NBC-462) is permanently null for it and every pass falls back to a
 * full, unfiltered refetch of the entire changelog - the fattest rows NetBox serves, and already
 * redundant with [DashboardRepository.refreshChangelog]'s own 25-most-recent fetch.
 * `api/extras/tagged-objects/` has the same no-`last_updated` shape and the same full-refetch cost,
 * but is deliberately left alone here: its rows back tag screens and were not confirmed safe to
 * drop from this sync pass.
 */
private val SYNC_EXCLUDED_ENDPOINTS = setOf("api/core/object-changes/")

/**
 * Safety margin subtracted from an endpoint pass's start time to form its incremental watermark
 * (NBC-462): covers clock skew between this device and the server, and rows committed server-side
 * while the pass was already walking.
 */
private val WATERMARK_SAFETY_MARGIN_MILLIS = TimeUnit.MINUTES.toMillis(2)

/**
 * The `last_updated__gte` value for the next incremental pass over an endpoint whose successful
 * pass started at [passStartedAtMillis] (NBC-462). Deliberately derived from this device's own
 * clock at pass start instead of from `MAX(last_updated)` over the cache, which local edits and
 * search results could push past rows the server had not yet shown.
 */
internal fun watermarkFor(passStartedAtMillis: Long): String =
    Instant.ofEpochMilli(passStartedAtMillis - WATERMARK_SAFETY_MARGIN_MILLIS)
        .truncatedTo(ChronoUnit.SECONDS)
        .toString()

/**
 * NBC-457: only a full, unfiltered walk that saw everything the server reported may prune - a short
 * or interrupted walk would otherwise delete rows that merely were not fetched.
 */
internal fun shouldPruneAfterFetch(wasFullFetch: Boolean, stats: ListSyncStats): Boolean =
    wasFullFetch && stats.isComplete

/**
 * NBC-463: an endpoint that answered 401/403/404 within the last full-sync interval is skipped
 * instead of being re-requested (and re-failing) on every pass. A manual forced sync retries it.
 */
internal fun shouldSkipPermanentlyFailedEndpoint(
    state: SyncStateEntity?,
    now: Long,
    forceFullSync: Boolean,
): Boolean {
    val failedAt = state?.failureAt ?: return false
    if (state.failureCode == null || forceFullSync) return false
    return now - failedAt < FULL_SYNC_INTERVAL_MILLIS
}

/** NBC-427: whether a new sync pass can be skipped entirely as a no-op. */
internal fun shouldSkipSyncPass(
    explicitlyRequested: Boolean,
    now: Long,
    lastSuccessfulSyncAt: Long?,
    hasQueuedMutations: Boolean,
    cacheIsEmpty: Boolean,
): Boolean =
    !explicitlyRequested &&
        lastSuccessfulSyncAt != null &&
        // A time in the future (the clock was set back) says nothing about freshness.
        now - lastSuccessfulSyncAt in 0 until SYNC_FRESHNESS_WINDOW_MILLIS &&
        !hasQueuedMutations &&
        !cacheIsEmpty

/**
 * NBC-429: whether [endpointPath] can never be synced incrementally, see [SYNC_EXCLUDED_ENDPOINTS].
 */
internal fun isSyncExcluded(endpointPath: String): Boolean = endpointPath in SYNC_EXCLUDED_ENDPOINTS

/** NBC-430: whether the model directory needs a real re-discovery this pass. */
internal fun shouldRediscoverDirectory(isFullSyncPass: Boolean, cachedModelCount: Int): Boolean =
    isFullSyncPass || cachedModelCount == 0

/** NBC-431: whether the topology export needs re-downloading this pass. */
internal fun shouldRefreshTopology(
    isFullSyncPass: Boolean,
    changedDeviceCount: Int,
    changedCableCount: Int,
): Boolean = isFullSyncPass || changedDeviceCount > 0 || changedCableCount > 0

/**
 * NBC-432/433: whether a rack's elevation and rack-face SVG diagrams need refreshing this pass -
 * shared by both, since an SVG rendering of the elevation can't change unless the elevation itself
 * could have.
 */
internal fun shouldRefreshRackData(
    isFullSyncPass: Boolean,
    rackSyncedAt: Long,
    passStartedAt: Long,
    changedDeviceCountInRack: Int,
): Boolean = isFullSyncPass || rackSyncedAt >= passStartedAt || changedDeviceCountInRack > 0

/** NBC-433: whether a cable's trace SVG needs refreshing this pass. */
internal fun shouldRefreshCableTraceSvg(
    isFullSyncPass: Boolean,
    cableSyncedAt: Long,
    passStartedAt: Long,
): Boolean = isFullSyncPass || cableSyncedAt >= passStartedAt

/** Coordinates the complete cache-first sync used by manual and background refreshes. */
@Singleton
class OfflineSyncRepository
internal constructor(
    private val deviceRepository: DeviceRepository,
    private val dashboardRepository: DashboardRepository,
    private val customFieldRepository: CustomFieldRepository,
    private val directoryRepository: DirectoryRepository,
    private val genericObjectRepository: GenericObjectRepository,
    private val deviceTypeRepository: DeviceTypeRepository,
    private val imageAttachmentRepository: ImageAttachmentRepository,
    private val rackElevationRepository: RackElevationRepository,
    private val svgDiagramRepository: SvgDiagramRepository,
    private val fileDownloadRepository: FileDownloadRepository,
    private val settingsRepository: SettingsRepository,
    private val pendingEditRepository: PendingEditRepository,
    private val topologyRepository: TopologyRepository,
    private val syncIssueReporter: SyncIssueReporter,
    private val serverGuard: ActiveServerGuard,
    private val serverLock: ActiveServerLock,
    private val syncStateDao: SyncStateDao,
    private val text: TextResolver,
    private val networkMeter: NetworkMeter,
) {
    // `serverGuard` / `serverLock` are the `CacheDatabaseManager` and `text` is the `Context` in
    // the app; the seams let unit tests drive a pass with fakes (NBC-499).
    @Inject
    constructor(
        deviceRepository: DeviceRepository,
        dashboardRepository: DashboardRepository,
        customFieldRepository: CustomFieldRepository,
        directoryRepository: DirectoryRepository,
        genericObjectRepository: GenericObjectRepository,
        deviceTypeRepository: DeviceTypeRepository,
        imageAttachmentRepository: ImageAttachmentRepository,
        rackElevationRepository: RackElevationRepository,
        svgDiagramRepository: SvgDiagramRepository,
        fileDownloadRepository: FileDownloadRepository,
        settingsRepository: SettingsRepository,
        pendingEditRepository: PendingEditRepository,
        topologyRepository: TopologyRepository,
        syncIssueReporter: SyncIssueReporter,
        cacheDatabaseManager: CacheDatabaseManager,
        syncStateDao: SyncStateDao,
        @ApplicationContext context: Context,
        networkMeter: NetworkMeter,
    ) : this(
        deviceRepository,
        dashboardRepository,
        customFieldRepository,
        directoryRepository,
        genericObjectRepository,
        deviceTypeRepository,
        imageAttachmentRepository,
        rackElevationRepository,
        svgDiagramRepository,
        fileDownloadRepository,
        settingsRepository,
        pendingEditRepository,
        topologyRepository,
        syncIssueReporter,
        cacheDatabaseManager,
        cacheDatabaseManager,
        syncStateDao,
        context.textResolver(),
        networkMeter,
    )

    private val json = Json { ignoreUnknownKeys = true }
    /** Endpoints or files fetched at once; tests lower it to get a fixed order. */
    @VisibleForTesting internal var concurrency = SYNC_CONCURRENCY

    private val endpointSyncer =
        EndpointSyncer(deviceRepository, genericObjectRepository, syncStateDao)

    /**
     * @param forceFullSync re-fetches every endpoint in full.
     * @param userRequested the user explicitly asked for this pass (NBC-502): it is never skipped
     *   as fresh, and a quick pass also looks for server-side deletions by comparing object counts.
     */
    suspend fun syncAll(
        forceFullSync: Boolean = false,
        userRequested: Boolean = false,
        onProgress: (SyncProgress) -> Unit = {},
    ): Result<OfflineSyncSummary> = serverLock.withActiveServer {
        syncAllLocked(forceFullSync, userRequested, onProgress)
    }

    private suspend fun syncAllLocked(
        forceFullSync: Boolean,
        userRequested: Boolean,
        onProgress: (SyncProgress) -> Unit,
    ): Result<OfflineSyncSummary> {
        // NBC-497: the pass is bound to the server that is active right now. Its outbox flush,
        // pruning, watermarks and attachment downloads use this one capture (pinned requests,
        // writes through its database), and the pass ends at the next step boundary (or the next
        // item of a concurrent step) if the active server changed. Nothing about an aborted pass is
        // recorded in the settings, which are stored per *active* server.
        val pass = serverGuard.capture()
        // Everything upserted from this point on is stamped with a syncedAt >= passStartedAt, so
        // any row still older than it once a full fetch of its endpoint succeeds is something the
        // server no longer has - see the pruning calls below.
        val passStartedAt = System.currentTimeMillis()
        // NBC-427: skip the entire pass when the last one succeeded recently enough that nothing
        // could plausibly have changed server-side, and there's no locally-queued edit that only a
        // real pass would upload. Returning here - before isFullSyncPass/runCatching/onProgress are
        // even touched - means a skipped pass emits no SyncProgress steps and, critically, does NOT
        // call recordSuccessfulSync(): only a pass that actually ran can move the freshness window
        // forward, so frequent reopens can't compound into "never syncs again." A pass that
        // could not refresh some inventory also leaves lastSuccessfulSyncAt unset (see the bottom
        // of
        // this function), so the next pass always still runs - the short-circuit is only ever safe
        // to take right after a pass that refreshed all inventory.
        // Photos and files wait for an unmetered network, whatever the rest may use (NBC-508).
        val wantsFiles = settingsRepository.syncAttachmentsToDisk.value
        val syncsFiles = wantsFiles && networkMeter.isUnmetered()
        val filesDeferredSince = settingsRepository.filesDeferredSince
        val filesDue = syncsFiles && filesDeferredSince > 0L
        if (
            shouldSkipSyncPass(
                explicitlyRequested = forceFullSync || userRequested || filesDue,
                now = passStartedAt,
                lastSuccessfulSyncAt = settingsRepository.lastSuccessfulSyncAt.value,
                hasQueuedMutations = pendingEditRepository.hasQueuedMutations(pass),
                cacheIsEmpty = directoryRepository.cachedModelCount(pass) == 0,
            )
        ) {
            return Result.success(
                OfflineSyncSummary(
                    devices = 0,
                    genericObjects = 0,
                    durableAttachments = 0,
                    skipped = true,
                )
            )
        }
        val isFullSyncPass =
            forceFullSync ||
                (passStartedAt - settingsRepository.lastFullSyncAt > FULL_SYNC_INTERVAL_MILLIS)
        // Diagrams of everything that changed while files were deferred are still to be fetched,
        // and
        // all of them if a full pass was among the deferring ones.
        val diagramsSince = if (filesDue) filesDeferredSince else passStartedAt
        val allFiles =
            isFullSyncPass || (filesDue && settingsRepository.lastFullSyncAt >= filesDeferredSince)
        if (wantsFiles && !syncsFiles && filesDeferredSince == 0L) {
            serverGuard.requireStillActive(pass.epoch, "sync pass")
            settingsRepository.filesDeferredSince = passStartedAt
        }

        // Inventory that could not be refreshed. File problems (see recordFileProblem) don't count:
        // one broken attachment must not make the whole cache look stale.
        val failureCount = AtomicInteger(0)
        // Endpoints that answer 401/403/404 for good (NBC-463): reported as warnings, never as a
        // failed pass.
        val permanentNotes = Collections.synchronizedList(mutableListOf<String>())
        val retryableFailure = AtomicReference<Throwable?>(null)
        var step = 0
        var totalSteps = 8 + if (syncsFiles) 2 else 0

        fun plan(topology: Boolean) =
            SyncStep.entries.toSet() -
                (if (syncsFiles) emptySet() else setOf(SyncStep.Diagrams, SyncStep.Attachments)) -
                (if (topology) emptySet() else setOf(SyncStep.Topology))
        val scale = SyncProgressScale(plan(topology = false))

        fun reportProgress(syncStep: SyncStep, message: String): SyncProgress {
            serverGuard.requireStillActive(pass.epoch, "sync pass")
            step++
            return SyncProgress(
                    message,
                    step,
                    totalSteps,
                    isFullSync = isFullSyncPass,
                    fraction = scale.fraction(syncStep),
                )
                .also(onProgress)
        }

        fun recordFailure(scope: String, error: Throwable) {
            // The repositories' runCatching wrappers also catch coroutine cancellation (the worker
            // being stopped). That is not a sync failure: propagate it so the pass stops right
            // here instead of logging "<scope>: Job was cancelled" for every remaining step.
            if (error is CancellationException) throw error
            failureCount.incrementAndGet()
            syncIssueReporter.report(
                "$scope: ${error.displayMessage(text) ?: error::class.simpleName ?: text.string(R.string.sync_failed_fallback)}"
            )
            if (error.isRetryableSyncFailure()) retryableFailure.compareAndSet(null, error)
        }

        // An optional file (diagram, image, document) that could not be stored: reported to the
        // user, but the pass still succeeds. The next pass retries whatever file is missing.
        fun recordFileProblem(scope: String, error: Throwable) {
            if (error is CancellationException || error is ActiveServerChangedException) throw error
            syncIssueReporter.report(
                "$scope: ${error.displayMessage(text) ?: error::class.simpleName ?: text.string(R.string.sync_failed_fallback)}"
            )
        }

        val result = runCatching {
            // Resolve queued edits before the normal cache refresh can replace their local view.
            reportProgress(
                SyncStep.UploadEdits,
                text.string(R.string.sync_step_uploading_queued_edits),
            )
            val pendingResult = pendingEditRepository.syncPending(pass)
            pendingResult.retryableFailure?.let {
                recordFailure(text.string(R.string.sync_scope_queued_mutation), it)
            }
            reportProgress(SyncStep.Dashboard, text.string(R.string.sync_step_dashboard))
            dashboardRepository.refresh(pass).onFailure {
                recordFailure(text.string(R.string.sync_scope_dashboard), it)
            }
            // An incremental fetch cannot see deletions. The dashboard step just asked the server
            // for the object count of every core model, so a pass the user asked for compares those
            // with the cache and walks only the endpoints that disagree (NBC-502).
            val serverCounts =
                if (userRequested && !isFullSyncPass) {
                    dashboardRepository.countsRefreshedSince(passStartedAt, pass)
                } else {
                    emptyMap()
                }
            reportProgress(SyncStep.CustomFields, text.string(R.string.sync_step_custom_fields))
            customFieldRepository.refresh(pass).onFailure {
                recordFailure(text.string(R.string.sync_scope_custom_field), it)
            }

            reportProgress(SyncStep.Devices, text.string(R.string.sync_step_devices))
            val deviceFetch =
                endpointSyncer.fetchDevices(
                    isFullSyncPass,
                    pass,
                    serverCounts[NetBoxRef.DEVICES_ENDPOINT_PATH],
                )
            val devices =
                deviceFetch.result.getOrNull()?.upserted
                    ?: run {
                        recordFailure(
                            text.string(R.string.sync_scope_device),
                            deviceFetch.result.exceptionOrNull()!!,
                        )
                        0
                    }
            if (deviceFetch.canPrune) {
                deviceRepository.pruneStale(passStartedAt, pass)
            }

            reportProgress(SyncStep.DeviceTypes, text.string(R.string.sync_step_device_types))
            deviceRepository
                .cachedDevices(pass)
                .asSequence()
                .mapNotNull { it.deviceTypeId }
                .distinct()
                .toList()
                .syncConcurrently(pass, concurrency) { deviceTypeId ->
                    // NBC-428: device-type photos rarely change, so an incremental pass only
                    // fetches ids not already cached (ensureCached); the 24h/forced full pass still
                    // re-fetches every one, catching a changed photo within a day like everything
                    // else in the incremental contract.
                    val result =
                        if (isFullSyncPass) deviceTypeRepository.refresh(deviceTypeId, pass).map {}
                        else deviceTypeRepository.ensureCached(deviceTypeId, pass)
                    result.onFailure { error ->
                        recordFailure(
                            text.string(R.string.sync_scope_device_type, deviceTypeId),
                            error,
                        )
                    }
                }

            // NBC-430: the installed-model directory changes only when a NetBox plugin is
            // installed/removed or NetBox itself is upgraded - re-discovering it every pass costs
            // ~100+ probe requests to re-learn something that almost never changes, so incremental
            // passes reuse the existing cache and only full passes (or an empty cache) re-discover.
            if (
                shouldRediscoverDirectory(
                    isFullSyncPass,
                    directoryRepository.cachedModelCount(pass),
                )
            ) {
                reportProgress(
                    SyncStep.Directory,
                    text.string(R.string.sync_step_discovering_models),
                )
                directoryRepository.refresh(pass).onFailure {
                    recordFailure(text.string(R.string.sync_scope_directory), it)
                }
            } else {
                reportProgress(SyncStep.Directory, text.string(R.string.sync_step_cached_directory))
            }

            val models = directoryRepository.cachedModels(pass)
            val topologyAvailable = models.any { it.appKey == TopologyRepository.PLUGIN_APP_KEY }
            totalSteps = 8 + (if (syncsFiles) 2 else 0) + (if (topologyAvailable) 1 else 0)
            scale.updatePlan(plan(topologyAvailable))

            // NBC-429: api/core/object-changes/ (and similarly-shaped endpoints) can never be
            // synced incrementally by this loop - see SYNC_EXCLUDED_ENDPOINTS - and the dashboard
            // already keeps its own small changelog cache. Prune whatever this endpoint left behind
            // from before the exclusion existed.
            val syncableModels = models.filterNot { isSyncExcluded(it.endpointPath) }
            SYNC_EXCLUDED_ENDPOINTS.forEach { excludedPath ->
                if (models.any { it.endpointPath == excludedPath }) {
                    genericObjectRepository.pruneStale(excludedPath, Long.MAX_VALUE, pass)
                }
            }

            val modelsProgress =
                reportProgress(
                    SyncStep.Models,
                    text.string(R.string.sync_step_models, syncableModels.size),
                )
            val modelsCompleted = AtomicInteger(0)
            val genericObjectsTotal = AtomicInteger(0)
            // Changed-this-pass count for cables specifically, so the topology step below
            // (NBC-431) can skip re-downloading the topology export when nothing that could affect
            // it changed.
            val cablesChangedCount = AtomicInteger(0)
            // Endpoints whose full, unfiltered fetch just succeeded this pass - the only ones
            // safe to prune (an endpoint that only got an incremental fetch, or whose fetch
            // failed partway through, must keep whatever it already had cached).
            val fullySyncedEndpoints = ConcurrentHashMap.newKeySet<String>()
            val attemptedModels = AtomicInteger(0)
            val permanentlyFailedModels = AtomicInteger(0)
            fun modelCompleted() {
                val completed = modelsCompleted.incrementAndGet()
                onProgress(
                    modelsProgress.copy(
                        itemKind = SyncItemKind.Models,
                        itemCompleted = completed,
                        itemTotal = syncableModels.size,
                        fraction = scale.fraction(SyncStep.Models, completed, syncableModels.size),
                    )
                )
            }
            syncableModels.syncConcurrently(pass, concurrency) { model ->
                val priorState = syncState(pass).get(model.endpointPath)
                if (shouldSkipPermanentlyFailedEndpoint(priorState, passStartedAt, forceFullSync)) {
                    permanentNotes +=
                        "${model.endpointPath} skipped: HTTP ${priorState?.failureCode} on its " +
                            "last attempt (retried after the next full-sync interval or a manual sync)"
                    modelCompleted()
                    return@syncConcurrently
                }
                attemptedModels.incrementAndGet()
                val fetch =
                    endpointSyncer.fetchObjects(
                        model.endpointPath,
                        isFullSyncPass,
                        pass,
                        serverCounts[model.endpointPath],
                    )
                fetch.result.fold(
                    onSuccess = { stats ->
                        genericObjectsTotal.addAndGet(stats.upserted)
                        if (model.endpointPath == NetBoxRef.CABLES_ENDPOINT_PATH) {
                            cablesChangedCount.addAndGet(stats.upserted)
                        }
                        if (fetch.canPrune) {
                            fullySyncedEndpoints += model.endpointPath
                        }
                    },
                    onFailure = { error ->
                        val code = error.permanentHttpCode()
                        if (code != null) {
                            permanentlyFailedModels.incrementAndGet()
                            syncState(pass)
                                .recordPermanentFailure(
                                    model.endpointPath,
                                    code,
                                    System.currentTimeMillis(),
                                )
                            permanentNotes +=
                                "${model.endpointPath} unavailable (HTTP $code), skipped until the " +
                                    "next full-sync interval"
                        } else {
                            recordFailure(
                                text.string(R.string.sync_scope_endpoint, model.endpointPath),
                                error,
                            )
                        }
                    },
                )
                modelCompleted()
            }
            fullySyncedEndpoints.forEach { endpointPath ->
                genericObjectRepository.pruneStale(endpointPath, passStartedAt, pass)
            }
            // A token/permission problem answers every endpoint the same way: that is a failed
            // pass, not a pile of individually "unavailable" models (NBC-463).
            if (
                attemptedModels.get() >= 3 && permanentlyFailedModels.get() == attemptedModels.get()
            ) {
                recordFailure(
                    text.string(R.string.sync_scope_model),
                    IllegalStateException(text.string(R.string.sync_every_model_endpoint_refused)),
                )
            }
            val genericObjects = genericObjectsTotal.get()

            reportProgress(SyncStep.RackElevations, text.string(R.string.sync_step_rack_elevations))
            val racks = genericObjectRepository.cachedObjects(NetBoxRef.RACKS_ENDPOINT_PATH, pass)
            // NBC-432: an elevation only changes when the rack itself changes or a device in it is
            // (re)placed/removed - both bump last_updated, which the incremental fetches above
            // already picked up (syncedAt >= passStartedAt). Computed once and shared with the
            // rack-face SVG loop below (NBC-433), which needs the exact same decision.
            val rackDataChanged = racks.associate { rack ->
                rack.id to
                    shouldRefreshRackData(
                        isFullSyncPass = isFullSyncPass,
                        rackSyncedAt = rack.syncedAt,
                        passStartedAt = passStartedAt,
                        changedDeviceCountInRack =
                            deviceRepository.countChangedInRack(rack.id, passStartedAt, pass),
                    )
            }
            racks.syncConcurrently(pass, concurrency) { rack ->
                val needsRefresh =
                    rackDataChanged.getValue(rack.id) ||
                        !rackElevationRepository.hasCached(rack.id, pass)
                if (!needsRefresh) return@syncConcurrently
                rackElevationRepository.refresh(rack.id, RackFace.FRONT, pass).onFailure {
                    recordFailure(
                        text.string(R.string.sync_scope_rack_front_elevation, rack.id),
                        it,
                    )
                }
                rackElevationRepository.refresh(rack.id, RackFace.REAR, pass).onFailure {
                    recordFailure(
                        text.string(R.string.sync_scope_rack_rear_elevation, rack.id),
                        it,
                    )
                }
            }

            // Same opt-in as the attachment download pass below - these SVG diagrams are the same
            // kind of "extra, non-essential bytes" the user is choosing to pre-download for offline
            // use, not core object data.
            if (syncsFiles) {
                reportProgress(SyncStep.Diagrams, text.string(R.string.sync_step_diagrams))
                racks.syncConcurrently(pass, concurrency) { rack ->
                    val changedWhileDeferred =
                        filesDue &&
                            shouldRefreshRackData(
                                isFullSyncPass = allFiles,
                                rackSyncedAt = rack.syncedAt,
                                passStartedAt = diagramsSince,
                                changedDeviceCountInRack =
                                    deviceRepository.countChangedInRack(
                                        rack.id,
                                        diagramsSince,
                                        pass,
                                    ),
                            )
                    for (face in listOf(RackFace.FRONT, RackFace.REAR)) {
                        val cacheKey = rackElevationSvgCacheKey(rack.id, face)
                        // NBC-433: reuses the exact rack-changed decision NBC-432 computed above,
                        // plus always fetching a diagram this rack has no persisted copy of yet
                        // (a freshly-enabled "sync attachments to disk", or a cleared cache).
                        val needsRefresh =
                            rackDataChanged.getValue(rack.id) ||
                                changedWhileDeferred ||
                                !svgDiagramRepository.isCached(cacheKey, pass)
                        if (!needsRefresh) continue
                        svgDiagramRepository
                            .refresh(
                                "api/dcim/racks/${rack.id}/elevation/?face=${face.apiValue}&render=svg",
                                cacheKey,
                                pass,
                            )
                            .onFailure {
                                recordFileProblem(
                                    text.string(
                                        R.string.sync_scope_rack_svg,
                                        rack.id,
                                        face.apiValue,
                                    ),
                                    it,
                                )
                            }
                    }
                }
                val cables =
                    genericObjectRepository.cachedObjects(NetBoxRef.CABLES_ENDPOINT_PATH, pass)
                cables.syncConcurrently(pass, concurrency) { cable ->
                    val cableJson =
                        runCatching {
                                json.decodeFromString(JsonObject.serializer(), cable.json)
                            }
                            .getOrNull()
                    val target = cableJson?.let(::cableTraceStartTarget)
                    if (target != null) {
                        val (endpointPath, id) = target
                        val cacheKey = cableTraceSvgCacheKey(endpointPath, id)
                        // NBC-433: an unchanged cable (and its terminations, which bump the
                        // cable's own row in NetBox) cannot have a changed trace.
                        val needsRefresh =
                            shouldRefreshCableTraceSvg(
                                allFiles,
                                cable.syncedAt,
                                diagramsSince,
                            ) || !svgDiagramRepository.isCached(cacheKey, pass)
                        if (!needsRefresh) return@syncConcurrently
                        svgDiagramRepository
                            .refresh("$endpointPath$id/trace/?render=svg", cacheKey, pass)
                            .onFailure {
                                recordFileProblem(
                                    text.string(
                                        R.string.sync_scope_cable_trace_svg,
                                        cable.id,
                                    ),
                                    it,
                                )
                            }
                    }
                }
            }

            if (topologyAvailable) {
                // NBC-431: the topology export only reflects device/cable data, so an incremental
                // pass that changed neither can safely skip re-downloading and re-rendering the
                // (multi-MB) export. A full pass always refreshes it regardless, to also catch
                // deletions the incremental device/cable fetches above can't see.
                val topologyInputsChanged =
                    shouldRefreshTopology(isFullSyncPass, devices, cablesChangedCount.get())
                if (topologyInputsChanged) {
                    reportProgress(SyncStep.Topology, text.string(R.string.sync_step_topology))
                    topologyRepository.refresh(pass).onFailure {
                        recordFailure(text.string(R.string.sync_scope_topology), it)
                    }
                } else {
                    reportProgress(
                        SyncStep.Topology,
                        text.string(R.string.sync_step_topology_unchanged),
                    )
                }
            }

            val durableAttachments =
                if (syncsFiles) {
                    val attachmentProgress =
                        reportProgress(
                            SyncStep.Attachments,
                            text.string(R.string.sync_step_downloading_attachments),
                        )
                    runCatching {
                            syncAttachments(pass, concurrency, allFiles) { completed, total, bytes
                                ->
                                onProgress(
                                    attachmentProgress.copy(
                                        itemKind = SyncItemKind.ImagesDocuments,
                                        itemCompleted = completed,
                                        itemTotal = total,
                                        bytesDownloaded = bytes,
                                        fraction =
                                            scale.fraction(SyncStep.Attachments, completed, total),
                                    )
                                )
                            }
                        }
                        .getOrElse {
                            recordFileProblem(text.string(R.string.sync_scope_attachment), it)
                            0
                        }
                } else 0
            if (filesDue) {
                serverGuard.requireStillActive(pass.epoch, "sync pass")
                settingsRepository.filesDeferredSince = 0L
            }
            retryableFailure.get()?.let { throw it }
            // Only a fully clean full-sync pass is trustworthy evidence that every endpoint's
            // cache now matches the server - a partial failure leaves some endpoints unreconciled,
            // so the next periodic run (a few hours away) should try a full pass again rather than
            // waiting out the entire interval.
            if (isFullSyncPass && failureCount.get() == 0) {
                serverGuard.requireStillActive(pass.epoch, "sync pass")
                settingsRepository.lastFullSyncAt = passStartedAt
            }
            OfflineSyncSummary(
                devices = devices,
                genericObjects = genericObjects,
                durableAttachments = durableAttachments,
                reconciliation = pendingResult.reconciliation,
                warnings = permanentNotes.toList(),
            )
        }
        val warnings = syncIssueReporter.drain(text)
        if (
            result.exceptionOrNull() is CancellationException || !currentCoroutineContext().isActive
        ) {
            // NBC-454: a stopped run (WorkManager constraint change, OS quota, a replacing
            // request) is rescheduled by WorkManager. Recording it as a sync issue would surface
            // "Job was cancelled" plus a cascade of per-step warnings for something that isn't
            // a failure. Drop the warnings collected by this aborted pass and keep the previous
            // sync status untouched.
            throw result.exceptionOrNull() as? CancellationException
                ?: CancellationException(text.string(R.string.sync_pass_cancelled))
        }
        // NBC-497: a pass whose server is no longer the active one records nothing - the settings
        // are keyed by the active server, so its outcome would be filed under the wrong one. The
        // next pass starts normally for whichever server is active then.
        (result.exceptionOrNull() as? ActiveServerChangedException
                ?: serverGuard.staleOrNull(pass.epoch, "sync pass"))
            ?.let {
                return Result.failure(it)
            }
        if (result.isFailure) {
            settingsRepository.recordSyncIssue(
                buildString {
                    append(
                        result.exceptionOrNull()?.displayMessage(text)
                            ?: text.string(R.string.sync_failed_message)
                    )
                    if (warnings.isNotEmpty()) {
                        append("\n")
                        append(warnings.joinToString("\n"))
                    }
                }
            )
        } else {
            if (warnings.isEmpty()) settingsRepository.clearSyncIssue()
            else settingsRepository.recordSyncIssue(warnings.joinToString("\n"))
            // Warnings stay visible, but only inventory that could not be refreshed keeps the
            // pass from counting as a successful sync (NBC-502).
            if (failureCount.get() == 0) {
                settingsRepository.recordSuccessfulSync()
                settingsRepository.recordSyncSummary(
                    LastSyncSummary(
                        isFullSync = isFullSyncPass,
                        durationMillis = System.currentTimeMillis() - passStartedAt,
                        itemsRefreshed =
                            result.getOrNull()?.let { it.devices + it.genericObjects } ?: 0,
                    )
                )
            }
        }
        return result.fold(
            onSuccess = {
                Result.success(
                    it.copy(isFullSync = isFullSyncPass, warnings = warnings + it.warnings)
                )
            },
            onFailure = { error ->
                Result.failure(
                    SyncPassException(
                        error.displayMessage(text),
                        warnings,
                        isFullSyncPass,
                        error,
                    )
                )
            },
        )
    }

    private fun Throwable.isRetryableSyncFailure(): Boolean =
        generateSequence(this) { it.cause }
            .any { cause -> cause is IOException || cause is HttpException && cause.code() >= 500 }

    /**
     * Runs [action] over every item with at most [concurrency] running at once. The endpoints this
     * is used for (NetBox models, device types, rack elevations, attachment downloads) are
     * otherwise unrelated to each other, so overlapping their network round-trips is a meaningful
     * speedup - bounded so a small self-hosted NetBox instance isn't hit with more concurrent
     * requests than it can handle. Concurrent Room writes from within [action] are safe (Room's
     * WAL-backed connection serializes them), so no extra locking is needed there.
     */
    private suspend fun <T> Iterable<T>.syncConcurrently(
        pass: ActiveServerToken,
        concurrency: Int,
        action: suspend (T) -> Unit,
    ) = coroutineScope {
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        map { item ->
                async {
                    semaphore.withPermit {
                        // NBC-497: an item that has not started yet never starts for a server that
                        // is no longer active (it throws, which fails the pass as a whole).
                        serverGuard.requireStillActive(pass.epoch, "sync pass")
                        action(item)
                    }
                }
            }
            .awaitAll()
    }

    /** The sync-state DAO of the database [pass] was captured for. */
    private fun syncState(pass: ActiveServerToken): SyncStateDao =
        pass.dao(CacheDaos::syncStateDao, syncStateDao)

    private suspend fun syncAttachments(
        pass: ActiveServerToken,
        concurrency: Int,
        isFullSyncPass: Boolean,
        onProgress: (completed: Int, total: Int, bytesDownloaded: Long) -> Unit,
    ): Int {
        imageAttachmentRepository.refreshAll("dcim.device", pass).onFailure { error ->
            syncIssueReporter.report(
                text.string(
                    R.string.sync_image_attachments_failed,
                    error.displayMessage(text) ?: text.string(R.string.sync_failed_fallback),
                )
            )
        }

        val attachments =
            buildList {
                    addAll(genericObjectRepository.cachedMediaAttachments(pass))
                    deviceTypeRepository.cachedAll(pass).forEach { deviceType ->
                        deviceType.frontImageUrl?.let {
                            add(OfflineAttachment(it, "device-type-${deviceType.id}-front"))
                        }
                        deviceType.rearImageUrl?.let {
                            add(OfflineAttachment(it, "device-type-${deviceType.id}-rear"))
                        }
                    }
                    imageAttachmentRepository.cachedAll(pass).forEach { attachment ->
                        attachment.imageUrl?.let {
                            add(
                                OfflineAttachment(
                                    it,
                                    attachment.name?.takeIf(String::isNotBlank)
                                        ?: attachment.display?.takeIf(String::isNotBlank)
                                        ?: "image-attachment-${attachment.id}",
                                )
                            )
                        }
                    }
                }
                .distinctBy(OfflineAttachment::url)

        val downloaded = AtomicInteger(0)
        val totalBytesDownloaded = AtomicLong(0)
        // NBC-484: per-chunk byte updates from all concurrent downloads share one ~4 Hz throttle
        // (each file's own copy loop is already throttled); completions and the final total are
        // always reported.
        val byteProgressThrottle = ProgressThrottle()
        onProgress(0, attachments.size, 0)
        attachments.syncConcurrently(pass, concurrency) { attachment ->
            // NBC-434: incremental passes stay as cheap as before (an existing file is trusted,
            // zero requests); only the 24h/forced full pass pays one conditional request per
            // attachment to catch NetBox-side replacements under the same URL, most of which come
            // back a near-zero-byte 304.
            var lastReportedBytes = 0L
            fileDownloadRepository
                .downloadToPersistent(
                    attachment.url,
                    attachment.filename,
                    revalidate = isFullSyncPass,
                    server = pass,
                    onBytesDownloaded = { bytes ->
                        // downloadToPersistent reports a running total per file, not a delta -
                        // convert to a delta before folding it into the cross-attachment counter.
                        val delta = bytes - lastReportedBytes
                        lastReportedBytes = bytes
                        val total = totalBytesDownloaded.addAndGet(delta)
                        val emit =
                            synchronized(byteProgressThrottle) { byteProgressThrottle.shouldEmit() }
                        if (emit) onProgress(downloaded.get(), attachments.size, total)
                    },
                )
                .onSuccess {
                    onProgress(
                        downloaded.incrementAndGet(),
                        attachments.size,
                        totalBytesDownloaded.get(),
                    )
                }
                .onFailure { error ->
                    Timber.w(error, "Couldn't persist offline attachment %s", attachment.url)
                    syncIssueReporter.report(
                        text.string(
                            R.string.sync_attachment_failed,
                            attachment.filename,
                            error.displayMessage(text)
                                ?: text.string(R.string.sync_download_failed_fallback),
                        )
                    )
                }
        }
        onProgress(downloaded.get(), attachments.size, totalBytesDownloaded.get())
        Timber.i("Synced %d durable attachments", downloaded.get())
        return downloaded.get()
    }
}
