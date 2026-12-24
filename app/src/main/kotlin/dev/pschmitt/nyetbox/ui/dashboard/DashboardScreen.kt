package dev.pschmitt.nyetbox.ui.dashboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.SyncIssue
import dev.pschmitt.nyetbox.data.schema.NetBoxRef
import dev.pschmitt.nyetbox.sync.SyncOverview
import dev.pschmitt.nyetbox.sync.SyncProgress
import dev.pschmitt.nyetbox.sync.notificationSubText
import dev.pschmitt.nyetbox.ui.common.NetBoxBottomBar
import dev.pschmitt.nyetbox.ui.common.NetBoxResponsiveScaffold
import dev.pschmitt.nyetbox.ui.common.NyetboxActionCard
import dev.pschmitt.nyetbox.ui.common.SectionReorderState
import dev.pschmitt.nyetbox.ui.common.SuppressiblePullToRefreshBox
import dev.pschmitt.nyetbox.ui.common.SyncIssueCard
import dev.pschmitt.nyetbox.ui.common.SyncIssueDetailsDialog
import dev.pschmitt.nyetbox.ui.common.SyncStatusCard
import dev.pschmitt.nyetbox.ui.common.SyncStatusDetailsDialog
import dev.pschmitt.nyetbox.ui.common.asString
import dev.pschmitt.nyetbox.ui.common.buildSyncIssueReport
import dev.pschmitt.nyetbox.ui.common.formatNetBoxDateTime
import dev.pschmitt.nyetbox.ui.common.formatRelativeSyncTime
import dev.pschmitt.nyetbox.ui.common.rememberReorderWiggle
import dev.pschmitt.nyetbox.ui.common.rememberSectionReorderState
import dev.pschmitt.nyetbox.ui.common.rememberSyncClock
import dev.pschmitt.nyetbox.ui.common.sectionDragOffset
import dev.pschmitt.nyetbox.ui.common.sectionReorderGesture
import dev.pschmitt.nyetbox.ui.common.textResolver
import dev.pschmitt.nyetbox.ui.navigation.Route
import dev.pschmitt.nyetbox.ui.sync.headline
import dev.pschmitt.nyetbox.ui.sync.headlineIcon
import dev.pschmitt.nyetbox.ui.sync.isProblem
import kotlinx.coroutines.delay

internal fun shouldShowSyncIssue(offlineMode: Boolean): Boolean = !offlineMode

/**
 * The status card and the issue card share one slot - never show a bland "Synced" line right above
 * (or below) the error explaining why it actually isn't.
 */
internal fun shouldShowSyncStatus(offlineMode: Boolean, hasSyncIssue: Boolean): Boolean =
    !offlineMode && !hasSyncIssue

private const val RECENT_CHANGES_PREVIEW_LIMIT = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onOpenDrawer: () -> Unit,
    onNavigate: (Route) -> Unit,
    onNavigateToReference: (endpointPath: String, id: Int) -> Unit,
    onStatClick: (endpointPath: String, label: String) -> Unit,
    onChangeDiffClick: (changeId: Int) -> Unit,
    onConflictsClick: () -> Unit,
    onPendingChangesClick: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel(),
) {
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val changelog by viewModel.changelog.collectAsStateWithLifecycle()
    val recentVisits by viewModel.recentVisits.collectAsStateWithLifecycle()
    val news by viewModel.news.collectAsStateWithLifecycle()
    val changeSummaries by viewModel.changeSummaries.collectAsStateWithLifecycle()
    val changeGroups =
        remember(changelog, changeSummaries) { groupChanges(changelog, changeSummaries) }
    val racks by viewModel.racks.collectAsStateWithLifecycle()
    val modelsByEndpointPath by viewModel.modelsByEndpointPath.collectAsStateWithLifecycle()
    val conflictCount by viewModel.conflictCount.collectAsStateWithLifecycle()
    val pendingChangeCount by viewModel.pendingChangeCount.collectAsStateWithLifecycle()
    val offlineMode by viewModel.offlineMode.collectAsStateWithLifecycle()
    val lastSuccessfulSyncAt by viewModel.lastSuccessfulSyncAt.collectAsStateWithLifecycle()
    val lastSyncSummary by viewModel.lastSyncSummary.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val syncProgress by viewModel.syncProgress.collectAsStateWithLifecycle()
    val syncOverview by viewModel.syncOverview.collectAsStateWithLifecycle()
    val showInitialSyncOverlay by viewModel.showInitialSyncOverlay.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val syncIssue by viewModel.syncIssue.collectAsStateWithLifecycle()
    val activeServer by viewModel.activeServer.collectAsStateWithLifecycle()
    val dashboardSavedOrder by viewModel.dashboardSectionOrder.collectAsStateWithLifecycle()
    val hiddenDashboardSections by viewModel.hiddenDashboardSections.collectAsStateWithLifecycle()
    val statsSavedOrder by viewModel.statsOrder.collectAsStateWithLifecycle()
    val hiddenStats by viewModel.hiddenStats.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val dashboardSections =
        orderedDashboardSections(
            savedOrder = dashboardSavedOrder,
            hidden = hiddenDashboardSections,
        )
    val dashboardOrder = dashboardSections.map { it.key }
    val orderedStatsList = orderedStats(stats, statsSavedOrder, hiddenStats)
    val dashboardListState = rememberLazyListState()
    val dashboardReorderState = rememberSectionReorderState()
    var dashboardReorderMode by remember { mutableStateOf(false) }
    // Racks and bookmarks are not for everyone: without any, their section only shows up while
    // organizing the page.
    val shownSections = dashboardSections.filter {
        dashboardReorderMode ||
            when (it) {
                DashboardSection.Racks -> racks.isNotEmpty()
                DashboardSection.Bookmarks -> bookmarks.isNotEmpty()
                else -> true
            }
    }
    var showDashboardVisibilityDialog by remember { mutableStateOf(false) }
    var showStatsCustomizeDialog by remember { mutableStateOf(false) }
    var recentChangesExpanded by remember { mutableStateOf(false) }
    var syncIssueDetails by remember { mutableStateOf<SyncIssue?>(null) }
    var showSyncStatusDetails by remember { mutableStateOf(false) }
    val cacheSummary by viewModel.cacheSummary.collectAsStateWithLifecycle()
    var copiedMessage by remember { mutableStateOf<String?>(null) }
    val showSyncDetails = {
        showSyncStatusDetails = true
        viewModel.loadCacheSummary()
    }

    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.errorShown()
        }
    }

    LaunchedEffect(copiedMessage) {
        copiedMessage?.let {
            snackbarHostState.showSnackbar(it)
            copiedMessage = null
        }
    }

    // Last-resort escape hatch: if the overlay's own conditions (see
    // DashboardViewModel.showInitialSyncOverlay) somehow never resolve - e.g. a sync stays
    // RUNNING without ever reaching a terminal state - don't trap the user behind it forever.
    // 20s was too eager for a real first sync (richer NetBox instances, slower connections): the
    // Play Store screenshot captures were catching this firing before the sync actually finished,
    // revealing a still-loading dashboard - a real user would hit the same thing. This is a safety
    // net for the genuinely-stuck case, not the expected happy path, so it can afford to be
    // patient.
    var initialSyncTimedOut by remember { mutableStateOf(false) }
    LaunchedEffect(showInitialSyncOverlay) {
        if (showInitialSyncOverlay) {
            initialSyncTimedOut = false
            delay(45_000)
            initialSyncTimedOut = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        NetBoxResponsiveScaffold(
            // Blur the real dashboard behind the initial-sync overlay instead of leaving it
            // sharp underneath a dark scrim - each section's own "nothing cached yet" empty
            // state was clearly visible through the scrim, mid-load, reading as broken rather
            // than loading. A blurred backdrop reads as "this is loading" regardless of what
            // state any individual section happens to be in at that moment.
            modifier =
                if (showInitialSyncOverlay && !initialSyncTimedOut) Modifier.blur(16.dp)
                else Modifier,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.common_home),
                            style = MaterialTheme.typography.headlineLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("e2e-home-title").semantics { heading() },
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(
                                Icons.Default.Menu,
                                contentDescription =
                                    stringResource(R.string.dashboard_open_navigation),
                            )
                        }
                    },
                    actions = {
                        if (dashboardReorderMode) {
                            IconButton(onClick = { showDashboardVisibilityDialog = true }) {
                                Icon(
                                    Icons.Default.Visibility,
                                    contentDescription =
                                        stringResource(
                                            R.string.dashboard_show_or_hide_dashboard_sections
                                        ),
                                )
                            }
                            IconButton(onClick = { dashboardReorderMode = false }) {
                                Icon(
                                    Icons.Default.Done,
                                    contentDescription =
                                        stringResource(
                                            R.string.dashboard_finish_organizing_dashboard
                                        ),
                                )
                            }
                        } else {
                            if (pendingChangeCount > 0) {
                                WaitingChangesButton(pendingChangeCount, onPendingChangesClick)
                            }
                            HomeMenu(
                                onRefresh = viewModel::refresh,
                                onShowSyncStatus = showSyncDetails,
                                onOrganize = { dashboardReorderMode = true },
                                onOpenSettings = { onNavigate(Route.Settings) },
                            )
                        }
                    },
                )
            },
            bottomBar = { NetBoxBottomBar(onNavigate = onNavigate) },
        ) { padding ->
            SuppressiblePullToRefreshBox(
                // Sync has a global progress bar and Android notification; avoid the large circular
                // indicator moving over the dashboard while that background work is running.
                isRefreshing = false,
                onRefresh = viewModel::refresh,
                modifier = Modifier.padding(padding).fillMaxSize(),
            ) {
                LazyColumn(
                    state = dashboardListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    if (shouldShowSyncIssue(offlineMode)) {
                        syncIssue?.let { issue ->
                            item {
                                SyncIssueCard(
                                    issue,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    onRetry = viewModel::retrySync,
                                    isSyncing = isRefreshing,
                                    onShowDetails = { syncIssueDetails = issue },
                                )
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                    // Routine syncs only show in the status line at the end of the page, so that
                    // the
                    // content does not jump every time one starts.
                    if (
                        shouldShowSyncStatus(offlineMode, hasSyncIssue = syncIssue != null) &&
                            syncNeedsAttention(syncOverview, lastSuccessfulSyncAt)
                    ) {
                        item {
                            SyncStatusCard(
                                overview = syncOverview,
                                lastSuccessfulSyncAt = lastSuccessfulSyncAt,
                                offlineMode = offlineMode,
                                onShowDetails = showSyncDetails,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    if (offlineMode) {
                        item {
                            NyetboxActionCard(
                                onClick = onPendingChangesClick,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.CloudOff, contentDescription = null)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            stringResource(R.string.dashboard_offline_mode),
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            stringResource(
                                                R.string.dashboard_showing_cached_data_network_sync
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            lastSuccessfulSyncAt?.let { timestamp ->
                                                stringResource(
                                                    R.string.dashboard_last_sync,
                                                    formatNetBoxDateTime(
                                                        java.time.Instant.ofEpochMilli(timestamp)
                                                            .toString()
                                                    ),
                                                )
                                            }
                                                ?: stringResource(
                                                    R.string.dashboard_last_sync_not_completed_yet
                                                ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            if (pendingChangeCount == 0) {
                                                stringResource(
                                                    R.string.dashboard_no_pending_local_changes
                                                )
                                            } else {
                                                "$pendingChangeCount pending change${if (pendingChangeCount == 1) "" else "s"} · Tap to review"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    if (conflictCount > 0) {
                        item {
                            NyetboxActionCard(
                                onClick = onConflictsClick,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            stringResource(
                                                R.string.dashboard_edit_conflict,
                                                conflictCount,
                                                if (conflictCount == 1) "" else "s",
                                            ),
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            stringResource(
                                                R.string.dashboard_review_local_and_server_values
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    items(shownSections, key = { "dashboard-section-${it.key}" }) { section ->
                        DashboardSectionContainer(
                            section = section,
                            reorderMode = dashboardReorderMode,
                            order = dashboardOrder,
                            listState = dashboardListState,
                            reorderState = dashboardReorderState,
                            onEnterReorder = { dashboardReorderMode = true },
                            onHide = {
                                viewModel.setDashboardSectionHidden(section.key, true)
                                dashboardReorderMode = true
                            },
                            onOrderChanged = viewModel::setDashboardSectionOrder,
                            onCustomize =
                                if (section == DashboardSection.Stats) {
                                    { showStatsCustomizeDialog = true }
                                } else null,
                            action =
                                when {
                                    section == DashboardSection.RecentChanges &&
                                        (changelog.size > RECENT_CHANGES_PREVIEW_LIMIT ||
                                            changeGroups.size < changelog.size) -> {
                                        {
                                            ShowAllButton(
                                                onClick = {
                                                    recentChangesExpanded = !recentChangesExpanded
                                                },
                                                expanded = recentChangesExpanded,
                                            )
                                        }
                                    }
                                    section == DashboardSection.Racks && racks.isNotEmpty() -> {
                                        {
                                            val label = stringResource(R.string.home_section_racks)
                                            ShowAllButton(
                                                onClick = {
                                                    onStatClick(
                                                        NetBoxRef.RACKS_ENDPOINT_PATH,
                                                        label,
                                                    )
                                                }
                                            )
                                        }
                                    }
                                    else -> null
                                },
                        ) {
                            when (section) {
                                DashboardSection.RecentChanges ->
                                    if (changelog.isEmpty()) {
                                        EmptyHint(
                                            isRefreshing,
                                            stringResource(R.string.dashboard_no_changes_cached),
                                        )
                                    } else {
                                        val shownChanges =
                                            if (recentChangesExpanded)
                                                changelog.map { ChangeGroup(it, 1) }
                                            else changeGroups.take(RECENT_CHANGES_PREVIEW_LIMIT)
                                        shownChanges.forEach { (change, count) ->
                                            val noted =
                                                (changeSummaries[change.id] as? JournalNote)?.target
                                            val path =
                                                noted?.endpointPath ?: change.targetEndpointPath
                                            val id = noted?.id ?: change.targetId
                                            ChangeRow(
                                                change = change,
                                                summary = changeSummaries[change.id],
                                                count = count,
                                                onClick = {
                                                    // A deleted object has no page left.
                                                    if (
                                                        path == null ||
                                                            id == null ||
                                                            change.actionValue == "delete"
                                                    ) {
                                                        onChangeDiffClick(change.id)
                                                    } else {
                                                        onNavigateToReference(path, id)
                                                    }
                                                },
                                                onDiffClick = { onChangeDiffClick(change.id) },
                                            )
                                        }
                                    }
                                DashboardSection.RecentlyViewed ->
                                    if (recentVisits.isEmpty()) {
                                        // Recent visits are local history, not sync data. A running
                                        // sync must not turn this honest empty state into a
                                        // permanent "Loading…" message on a fresh install.
                                        EmptyHint(
                                            false,
                                            stringResource(
                                                R.string.dashboard_no_recently_viewed_items_yet
                                            ),
                                            Modifier.padding(horizontal = 24.dp),
                                        )
                                    } else {
                                        RecentVisitChips(recentVisits) {
                                            onNavigateToReference(it.endpointPath, it.id)
                                        }
                                    }
                                DashboardSection.Racks ->
                                    if (racks.isEmpty()) {
                                        EmptyHint(
                                            isRefreshing,
                                            stringResource(R.string.home_no_racks),
                                            Modifier.padding(horizontal = 12.dp),
                                        )
                                    } else {
                                        RackCards(racks) {
                                            onNavigateToReference(
                                                NetBoxRef.RACKS_ENDPOINT_PATH,
                                                it.id,
                                            )
                                        }
                                    }
                                DashboardSection.Stats ->
                                    if (orderedStatsList.isEmpty()) {
                                        EmptyHint(
                                            isRefreshing,
                                            stringResource(R.string.dashboard_no_stats_cached),
                                            Modifier.padding(horizontal = 8.dp),
                                        )
                                    } else {
                                        StatLinks(orderedStatsList, onStatClick)
                                    }
                                DashboardSection.Search ->
                                    GlobalSearchCard(
                                        onClick = { onNavigate(Route.GlobalSearch) },
                                        reorderMode = dashboardReorderMode,
                                        onLongPress = { dashboardReorderMode = true },
                                        onHide = {
                                            viewModel.setDashboardSectionHidden(section.key, true)
                                            dashboardReorderMode = true
                                        },
                                    )
                                DashboardSection.Bookmarks -> {
                                    if (bookmarks.isEmpty()) {
                                        EmptyHint(
                                            isRefreshing,
                                            stringResource(R.string.widget_no_bookmarks_yet),
                                        )
                                    }
                                    bookmarks.forEach { bookmark ->
                                        BookmarkRow(
                                            bookmark,
                                            bookmark.targetEndpointPath?.let {
                                                modelsByEndpointPath[it]?.modelLabel
                                            },
                                        ) {
                                            val path = bookmark.targetEndpointPath
                                            val id = bookmark.targetId
                                            if (path != null && id != null) {
                                                onNavigateToReference(path, id)
                                            }
                                        }
                                    }
                                }
                                DashboardSection.News -> {
                                    if (news.isEmpty()) {
                                        EmptyHint(
                                            isRefreshing,
                                            stringResource(
                                                R.string.dashboard_no_news_cached_yet_pull
                                            ),
                                        )
                                    }
                                    news.forEach { newsItem ->
                                        NewsRow(newsItem) {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(
                                                        Intent.ACTION_VIEW,
                                                        newsItem.link.toUri(),
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (shouldShowSyncStatus(offlineMode, hasSyncIssue = syncIssue != null)) {
                        item(key = "sync-line") {
                            SyncStatusLine(
                                overview = syncOverview,
                                lastSuccessfulSyncAt = lastSuccessfulSyncAt,
                                onClick = showSyncDetails,
                            )
                        }
                    }
                }
            }
        }

        if (showInitialSyncOverlay && !initialSyncTimedOut) {
            InitialSyncOverlay(syncProgress)
        }
    }

    if (showDashboardVisibilityDialog) {
        DashboardVisibilityDialog(
            hidden = hiddenDashboardSections,
            onToggle = { key, hidden -> viewModel.setDashboardSectionHidden(key, hidden) },
            onDismiss = { showDashboardVisibilityDialog = false },
        )
    }

    if (showStatsCustomizeDialog) {
        StatsCustomizeDialog(
            order = statsSavedOrder,
            hidden = hiddenStats,
            onOrderChanged = viewModel::setStatsOrder,
            onToggleHidden = { key, hidden -> viewModel.setStatHidden(key, hidden) },
            onDismiss = { showStatsCustomizeDialog = false },
        )
    }

    syncIssueDetails?.let { issue ->
        SyncIssueDetailsDialog(
            issue = issue,
            onDismiss = { syncIssueDetails = null },
            onCopyLogs = {
                val report =
                    buildSyncIssueReport(context.textResolver(), issue, activeServer, offlineMode)
                context
                    .getSystemService<ClipboardManager>()
                    ?.setPrimaryClip(
                        ClipData.newPlainText(
                            resources.getString(R.string.dashboard_sync_issue_clip_label),
                            report,
                        )
                    )
                syncIssueDetails = null
                copiedMessage = resources.getString(R.string.dashboard_sync_issue_details_copied)
            },
        )
    }

    if (showSyncStatusDetails) {
        SyncStatusDetailsDialog(
            isSyncing = isRefreshing,
            syncProgress = syncProgress,
            lastSuccessfulSyncAt = lastSuccessfulSyncAt,
            lastSyncSummary = lastSyncSummary,
            cacheSummary = cacheSummary,
            onSyncNow = viewModel::refresh,
            onShowDiagnostics = {
                showSyncStatusDetails = false
                onNavigate(Route.SyncDiagnostics)
            },
            onDismiss = { showSyncStatusDetails = false },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DashboardSectionContainer(
    section: DashboardSection,
    reorderMode: Boolean,
    order: List<String>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    reorderState: SectionReorderState,
    onEnterReorder: () -> Unit,
    onHide: () -> Unit,
    onOrderChanged: (List<String>) -> Unit,
    onCustomize: (() -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .sectionDragOffset("dashboard-section-${section.key}", reorderState)
                .sectionReorderGesture(
                    key = "dashboard-section-${section.key}",
                    order = order.map { "dashboard-section-$it" },
                    listState = listState,
                    state = reorderState,
                    onDragStart = onEnterReorder,
                    onOrderChanged = { changed ->
                        onOrderChanged(changed.map { it.removePrefix("dashboard-section-") })
                    },
                )
    ) {
        val title = stringResource(section.titleRes)
        val heading: @Composable (Modifier) -> Unit = { modifier ->
            HomeSectionHeading(
                title = title,
                reorderMode = reorderMode,
                onLongPress = onEnterReorder,
                onHide = onHide,
                onCustomize = onCustomize,
                modifier = modifier,
                action = action,
            )
        }
        when (section) {
            DashboardSection.Search -> content()
            DashboardSection.RecentlyViewed -> {
                heading(Modifier.padding(horizontal = 24.dp))
                // Scrolls edge to edge, unlike everything else on the page.
                content()
            }
            DashboardSection.Racks -> {
                heading(Modifier.padding(start = 24.dp, end = 16.dp))
                Column(Modifier.padding(horizontal = 12.dp)) { content() }
            }
            DashboardSection.Stats -> {
                // The totals explain themselves; the title is only a handle for organizing.
                if (reorderMode) heading(Modifier.padding(horizontal = 24.dp))
                Column(Modifier.padding(horizontal = 16.dp)) { content() }
            }
            else ->
                Column(Modifier.padding(horizontal = 12.dp)) {
                    HomeCard {
                        heading(Modifier)
                        content()
                    }
                }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun InitialSyncOverlay(syncProgress: SyncProgress?) {
    // Deliberately a same-window Compose overlay, not a Dialog: a Dialog owns a separate Android
    // Window, which does not play well with activityRule.scenario.recreate() in NetBoxE2eTest -
    // confirmed via CI, where that combination left the activity stuck "PAUSED" instead of
    // reaching DESTROYED and cascaded into unrelated test failures later in the same run.
    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                // A Box with only a background modifier is invisible to hit-testing - this no-op
                // click is what actually absorbs touches so nothing behind is reachable.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {},
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.testTag("e2e-initial-sync-overlay"),
        ) {
            Column(
                modifier = Modifier.padding(32.dp).width(240.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(20.dp))
                Text(
                    stringResource(R.string.dashboard_setting_up_your_netbox_instance),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    syncProgress?.message
                        ?: stringResource(R.string.dashboard_fetching_your_inventory_for_the),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (syncProgress != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        syncProgress.notificationSubText().asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * NBC-437: which stat tiles show on the dashboard, and in what order. A vertical checklist (drag
 * handle to reorder, checkbox to show/hide) reusing [SectionReorderState] as-is - it already
 * operates on a plain scroll-axis offset/size, so the same helper built for the dashboard's
 * vertical section list works unchanged here, no horizontal-drag variant needed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StatsCustomizeDialog(
    order: List<String>,
    hidden: Set<String>,
    onOrderChanged: (List<String>) -> Unit,
    onToggleHidden: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val candidates = orderedStatCandidates(order)
    val keys = candidates.map { it.endpointPath }
    val listState = rememberLazyListState()
    val reorderState = rememberSectionReorderState()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Tune, contentDescription = null) },
        title = { Text(stringResource(R.string.dashboard_customize_stats)) },
        text = {
            LazyColumn(state = listState, modifier = Modifier.heightIn(max = 400.dp)) {
                items(candidates, key = { it.endpointPath }) { candidate ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth()
                                .sectionDragOffset(candidate.endpointPath, reorderState),
                    ) {
                        Icon(
                            Icons.Default.DragHandle,
                            contentDescription =
                                stringResource(
                                    R.string.dashboard_drag_to_reorder,
                                    stringResource(candidate.labelRes),
                                ),
                            modifier =
                                Modifier.padding(end = 12.dp)
                                    .sectionReorderGesture(
                                        key = candidate.endpointPath,
                                        order = keys,
                                        listState = listState,
                                        state = reorderState,
                                        onOrderChanged = onOrderChanged,
                                    ),
                        )
                        Checkbox(
                            checked = candidate.endpointPath !in hidden,
                            onCheckedChange = { visible ->
                                onToggleHidden(candidate.endpointPath, !visible)
                            },
                        )
                        Text(stringResource(candidate.labelRes))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
        },
    )
}

@Composable
private fun DashboardVisibilityDialog(
    hidden: Set<String>,
    onToggle: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Visibility, contentDescription = null) },
        title = { Text(stringResource(R.string.dashboard_dashboard_sections)) },
        text = {
            Column {
                DashboardSection.entries.forEach { section ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Checkbox(
                            checked = section.key !in hidden,
                            onCheckedChange = { visible -> onToggle(section.key, !visible) },
                        )
                        Text(stringResource(section.titleRes))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dashboard_done)) }
        },
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun GlobalSearchCard(
    onClick: () -> Unit,
    reorderMode: Boolean,
    onLongPress: () -> Unit,
    onHide: () -> Unit,
) {
    val wiggle = rememberReorderWiggle(reorderMode)
    // Same pill shape + tonal-surface treatment as ModernSearchField
    // (ui/common/ModernSearchField.kt), so this navigation affordance reads as the same "modern
    // search" visual language as every actual search field in the app.
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 12.dp)
                .testTag("e2e-search-card")
                .graphicsLayer { rotationZ = wiggle }
                .combinedClickable(onClick = onClick, onLongClick = onLongPress),
    ) {
        ListItem(
            colors =
                ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    headlineColor = MaterialTheme.colorScheme.onSurface,
                    supportingColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            leadingContent = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = {
                Text(
                    stringResource(R.string.dashboard_search_netbox),
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            supportingContent = {
                Text(stringResource(R.string.dashboard_find_devices_ips_sites_racks))
            },
            trailingContent = {
                if (reorderMode) {
                    IconButton(onClick = onHide) {
                        Icon(
                            Icons.Default.VisibilityOff,
                            contentDescription =
                                stringResource(R.string.dashboard_hide_search_netbox),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun EmptyHint(
    isRefreshing: Boolean,
    idleText: String,
    modifier: Modifier = Modifier,
) {
    Text(
        if (isRefreshing) stringResource(R.string.dashboard_loading) else idleText,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(vertical = 8.dp),
    )
}

/** A failed or never finished sync is worth a card at the top; a routine one is not. */
internal fun syncNeedsAttention(overview: SyncOverview, lastSuccessfulSyncAt: Long?): Boolean =
    lastSuccessfulSyncAt == null ||
        (!overview.isSyncing && overview.lastRun?.outcome?.isProblem() == true)

/** How fresh the data is, or what the running sync is doing. Opens the sync details. */
@Composable
private fun SyncStatusLine(
    overview: SyncOverview,
    lastSuccessfulSyncAt: Long?,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        colors =
            ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        if (overview.isSyncing) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                overview.headlineIcon(lastSuccessfulSyncAt),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (overview.isSyncing) overview.headline(lastSuccessfulSyncAt).asString()
            else formatRelativeSyncTime(lastSuccessfulSyncAt, rememberSyncClock()).asString(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeMenu(
    onRefresh: () -> Unit,
    onShowSyncStatus: () -> Unit,
    onOrganize: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.home_more_options),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(
                    Triple(R.string.home_check_for_changes, Icons.Default.Refresh, onRefresh),
                    Triple(R.string.home_sync_status, Icons.Default.Sync, onShowSyncStatus),
                    Triple(R.string.home_organize, Icons.Default.Tune, onOrganize),
                    Triple(R.string.sidebar_settings, Icons.Default.Settings, onOpenSettings),
                )
                .forEach { (label, icon, action) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(icon, contentDescription = null) },
                        onClick = {
                            expanded = false
                            action()
                        },
                    )
                }
        }
    }
}
