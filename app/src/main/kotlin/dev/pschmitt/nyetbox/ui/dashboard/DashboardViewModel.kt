package dev.pschmitt.nyetbox.ui.dashboard

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.BookmarkEntity
import dev.pschmitt.nyetbox.data.db.CacheDatabaseManager
import dev.pschmitt.nyetbox.data.db.DashboardStatEntity
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.data.db.NewsItemEntity
import dev.pschmitt.nyetbox.data.db.ObjectChangeEntity
import dev.pschmitt.nyetbox.data.db.RecentVisitEntity
import dev.pschmitt.nyetbox.data.repository.CustomFieldRepository
import dev.pschmitt.nyetbox.data.repository.DashboardRepository
import dev.pschmitt.nyetbox.data.repository.DeviceRepository
import dev.pschmitt.nyetbox.data.repository.DirectoryRepository
import dev.pschmitt.nyetbox.data.repository.FileDownloadRepository
import dev.pschmitt.nyetbox.data.repository.GenericObjectRepository
import dev.pschmitt.nyetbox.data.repository.PendingEditRepository
import dev.pschmitt.nyetbox.data.repository.RackElevationRepository
import dev.pschmitt.nyetbox.data.repository.RackFace
import dev.pschmitt.nyetbox.data.repository.RecentVisitRepository
import dev.pschmitt.nyetbox.data.repository.SettingsRepository
import dev.pschmitt.nyetbox.data.repository.naturalCompare
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.sync.SyncHistoryRepository
import dev.pschmitt.nyetbox.sync.SyncOverview
import dev.pschmitt.nyetbox.sync.SyncProgress
import dev.pschmitt.nyetbox.sync.SyncRunOutcome
import dev.pschmitt.nyetbox.sync.SyncScheduler
import dev.pschmitt.nyetbox.sync.SyncStatusRepository
import dev.pschmitt.nyetbox.sync.SyncTrigger
import dev.pschmitt.nyetbox.sync.reportManualSync
import dev.pschmitt.nyetbox.ui.common.CacheSummary
import dev.pschmitt.nyetbox.ui.common.OFFLINE_REFRESH_MESSAGE
import dev.pschmitt.nyetbox.ui.rack.RackBlock
import dev.pschmitt.nyetbox.ui.rack.rackBlocks
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A rack on the home screen; [blocks] is empty until its elevation is cached. */
data class HomeRack(val id: Int, val name: String, val blocks: List<RackBlock>)

private const val HOME_RACK_LIMIT = 4

/** The racks people looked at last, then the first ones by name. */
internal fun pickHomeRacks(
    racks: List<Pair<Int, String>>,
    recentlyViewedRackIds: List<Int>,
    limit: Int = HOME_RACK_LIMIT,
): List<Pair<Int, String>> {
    val recentRank = recentlyViewedRackIds.withIndex().associate { it.value to it.index }
    return racks
        .sortedWith(
            compareBy<Pair<Int, String>> { recentRank[it.first] ?: Int.MAX_VALUE }
                .then { a, b -> naturalCompare(a.second, b.second) }
        )
        .take(limit)
}

/** Whether a profile's first sync has nothing to show yet and is still expected to deliver. */
internal fun shouldShowInitialSyncOverlay(
    hasSynced: Boolean,
    hasSyncIssue: Boolean,
    syncExpected: Boolean,
    hasCachedData: Boolean,
): Boolean = !hasSynced && !hasSyncIssue && syncExpected && !hasCachedData

@HiltViewModel
class DashboardViewModel
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val repository: DashboardRepository,
    private val deviceRepository: DeviceRepository,
    private val genericObjectRepository: GenericObjectRepository,
    directoryRepository: DirectoryRepository,
    pendingEditRepository: PendingEditRepository,
    recentVisitRepository: RecentVisitRepository,
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
    syncStatusRepository: SyncStatusRepository,
    private val syncHistoryRepository: SyncHistoryRepository,
    private val cacheDatabaseManager: CacheDatabaseManager,
    private val fileDownloadRepository: FileDownloadRepository,
    rackElevationRepository: RackElevationRepository,
    customFieldRepository: CustomFieldRepository,
) : ViewModel() {

    private val _cacheSummary = MutableStateFlow<CacheSummary?>(null)
    val cacheSummary: StateFlow<CacheSummary?> = _cacheSummary.asStateFlow()

    fun loadCacheSummary() {
        viewModelScope.launch {
            val database = cacheDatabaseManager.activeDatabase.value
            val stats = fileDownloadRepository.persistentStats()
            _cacheSummary.value =
                CacheSummary(
                    deviceCount = deviceRepository.cachedDeviceCount(),
                    objectCount = database.netBoxObjectDao().countAll(),
                    imageCount =
                        database.deviceTypeDao().countWithImages() +
                            database.imageAttachmentDao().count(),
                    fileCount = stats.fileCount,
                    bytes = stats.bytes,
                )
        }
    }

    val offlineMode: StateFlow<Boolean> = settingsRepository.offlineMode
    val syncIssue = settingsRepository.syncIssue
    val activeServer = settingsRepository.activeServer
    val lastSuccessfulSyncAt = settingsRepository.lastSuccessfulSyncAt
    val lastSyncSummary = settingsRepository.lastSyncSummary
    val dashboardSectionOrder = settingsRepository.dashboardSectionOrder
    val hiddenDashboardSections = settingsRepository.hiddenDashboardSections
    val statsOrder = settingsRepository.statsOrder
    val hiddenStats = settingsRepository.hiddenStats

    val modelsByEndpointPath: StateFlow<Map<String, NetBoxModelEntity>> =
        directoryRepository
            .observeAll()
            .map { models -> models.associateBy { it.endpointPath } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val isRefreshing: StateFlow<Boolean> =
        syncStatusRepository.isSyncing.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            false,
        )

    // Richer step/message/item-count detail for the currently running sync (NBC-370), rendered by
    // SyncStatusCard instead of a generic spinner. SyncStatusRepository already holds this as its
    // own StateFlow, so re-exposing it here just gives DashboardScreen the same collection shape
    // as every other piece of dashboard state.
    val syncProgress: StateFlow<SyncProgress?> = syncStatusRepository.syncProgress

    // Full sync picture for SyncStatusCard (NBC-455): last run outcome, waiting reason, next run.
    val syncOverview: StateFlow<SyncOverview> =
        syncStatusRepository.overview.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            SyncOverview(),
        )

    // Blocks the dashboard behind a full-screen "setting up" overlay for a profile that has never
    // completed a sync, instead of letting every section flash its "nothing cached yet" empty
    // state during the gap between onboarding finishing and the startup sync worker actually
    // reaching WorkManager's RUNNING state (which isRefreshing alone can't cover, since it's only
    // true once the worker has already started). The startup sync always runs
    // (NBC-508), except while the network is paused - then nothing should ever block people.
    // `syncIssue != null` releases the overlay the moment a sync attempt fails,
    // so a broken first connection surfaces the normal SyncIssueCard/retry flow instead of hanging
    // forever; DashboardScreen adds its own short hard timeout as a last-resort safety net on top.
    // It also ends as soon as the first dashboard data is cached, a few requests into the first
    // sync (NBC-506): from then on people can browse while the rest arrives, and SyncStatusCard
    // shows the progress.
    val showInitialSyncOverlay: StateFlow<Boolean> =
        combine(
                combine(lastSuccessfulSyncAt, syncIssue, ::Pair),
                isRefreshing,
                settingsRepository.offlineMode,
                combine(repository.observeStats(), repository.observeChangelog()) { stats, changes
                    ->
                    stats.isNotEmpty() || changes.isNotEmpty()
                },
            ) { (lastSync, issue), refreshing, offline, hasCachedData ->
                shouldShowInitialSyncOverlay(
                    hasSynced = lastSync != null,
                    hasSyncIssue = issue != null,
                    syncExpected = refreshing || !offline,
                    hasCachedData = hasCachedData,
                )
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                // Computed synchronously from each upstream StateFlow's current .value, not a
                // hardcoded false - Dashboard's very first composition reads this initial value
                // (combine's own first emission is async, one dispatcher hop later), so a
                // hardcoded false here would flash the overlay-less dashboard for a frame or two
                // on every fresh connect, reopening the exact race this whole thing exists to
                // close.
                initialValue =
                    lastSuccessfulSyncAt.value == null &&
                        syncIssue.value == null &&
                        (isRefreshing.value || !settingsRepository.offlineMode.value),
            )

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val stats: StateFlow<List<DashboardStatEntity>> =
        repository
            .observeStats()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarks: StateFlow<List<BookmarkEntity>> =
        repository
            .observeBookmarks()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val changelog: StateFlow<List<ObjectChangeEntity>> =
        repository
            .observeChangelog()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val news: StateFlow<List<NewsItemEntity>> =
        repository
            .observeNews()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentVisits: StateFlow<List<RecentVisitEntity>> =
        recentVisitRepository
            .observeRecent(limit = 50)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val racks: StateFlow<List<HomeRack>> =
        combine(
                genericObjectRepository
                    .observeObjects(NetBoxRef.RACKS_ENDPOINT_PATH, query = "")
                    .map { rows ->
                        rows.map { it.id to it.display }
                    },
                recentVisits.map { visits ->
                    visits.filter { it.endpointPath == NetBoxRef.RACKS_ENDPOINT_PATH }.map { it.id }
                },
                ::pickHomeRacks,
            )
            .distinctUntilChanged()
            .flatMapLatest { picked ->
                if (picked.isEmpty()) return@flatMapLatest flowOf(emptyList())
                combine(
                    combine(
                        picked.map { (id, _) ->
                            rackElevationRepository.observe(id, RackFace.FRONT)
                        }
                    ) {
                        it.toList()
                    },
                    deviceRepository.observeOfflineDeviceIds(),
                ) { elevations, offlineIds ->
                    picked.zip(elevations) { (id, name), slots ->
                        HomeRack(id, name, rackBlocks(slots, offlineIds))
                    }
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** What each recent change did, by change id. Read from the cache only. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val changeSummaries: StateFlow<Map<Int, ChangeLine>> =
        combine(
                changelog
                    .map { changes -> changes.map { it.id } }
                    .distinctUntilChanged()
                    .flatMapLatest(repository::observeCachedChanges)
                    .distinctUntilChanged(),
                customFieldRepository.observeDefinitions(),
            ) { changes, definitions ->
                val labels =
                    DiffLabels(
                        enabled = context.getString(R.string.field_row_enabled),
                        disabled = context.getString(R.string.field_row_disabled),
                        customFields = context.getString(R.string.generic_custom_fields),
                    )
                buildMap {
                    changes.forEach { (id, change) ->
                        summarizeChange(
                                change,
                                labels,
                                definitions,
                                genericObjectRepository::cachedJournalObjectName,
                                genericObjectRepository::cachedDisplay,
                            )
                            ?.let { put(id, it) }
                    }
                }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val conflictCount: StateFlow<Int> =
        pendingEditRepository
            .observeConflictCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val pendingChangeCount: StateFlow<Int> =
        pendingEditRepository
            .observeQueuedMutationCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private var refreshFeedback: Job? = null

    /**
     * A quick check the user asked for (NBC-502): never skipped as fresh, and it still notices
     * objects deleted on the server (the purpose of NBC-451) by comparing object counts. Its result
     * is always shown. The full pass stays available as "Sync now" in the sync settings and
     * diagnostics.
     */
    fun refresh() {
        if (offlineMode.value) {
            _errorMessage.value = OFFLINE_REFRESH_MESSAGE.resolve(context)
            return
        }
        val requestedAt = System.currentTimeMillis()
        val runningAtRequest =
            syncHistoryRepository.runs.value
                .firstOrNull {
                    it.trigger == SyncTrigger.Manual && it.outcome == SyncRunOutcome.Running
                }
                ?.id
        syncScheduler.syncNow(force = true)
        refreshFeedback?.cancel()
        refreshFeedback = viewModelScope.launch {
            reportManualSync(syncHistoryRepository.runs, requestedAt, runningAtRequest) {
                _errorMessage.value = it.resolve(context)
            }
        }
    }

    fun errorShown() {
        _errorMessage.value = null
    }

    fun retrySync() = refresh()

    fun setDashboardSectionOrder(order: List<String>) {
        settingsRepository.setDashboardSectionOrder(order)
    }

    fun setDashboardSectionHidden(sectionKey: String, hidden: Boolean) {
        settingsRepository.setDashboardSectionHidden(sectionKey, hidden)
    }

    fun setStatsOrder(order: List<String>) {
        settingsRepository.setStatsOrder(order)
    }

    fun setStatHidden(endpointPath: String, hidden: Boolean) {
        settingsRepository.setStatHidden(endpointPath, hidden)
    }
}
