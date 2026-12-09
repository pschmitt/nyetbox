package dev.pschmitt.nyetbox.ui.settings

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Troubleshoot
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import dev.pschmitt.nyetbox.BuildConfig
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.NetBoxModelEntity
import dev.pschmitt.nyetbox.data.db.NetBoxObjectEntity
import dev.pschmitt.nyetbox.data.repository.*
import dev.pschmitt.nyetbox.sync.SyncItemKind
import dev.pschmitt.nyetbox.sync.SyncOverview
import dev.pschmitt.nyetbox.sync.SyncProgress
import dev.pschmitt.nyetbox.ui.common.RotatingSyncIcon
import dev.pschmitt.nyetbox.ui.common.SyncIssueCard
import dev.pschmitt.nyetbox.ui.common.SyncStatusCard
import dev.pschmitt.nyetbox.ui.common.UiText
import dev.pschmitt.nyetbox.ui.common.asString
import dev.pschmitt.nyetbox.ui.common.iconForGestureAction
import kotlinx.coroutines.flow.Flow

internal fun formatBytes(bytes: Long): String =
    when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KiB".format(bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> "%.1f MiB".format(bytes / (1024.0 * 1024.0))
        else -> "%.2f GiB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }

/**
 * The "Cached data" row's supporting text: live attachment-download progress (NBC-331) while the
 * sync's attachment phase (see `OfflineSyncRepository.syncAttachments`'s
 * [SyncItemKind.ImagesDocuments]) is running, prepended to the usual cache totals - falling back to
 * just the cache totals once that phase finishes (or the sync fails), since `SettingsViewModel`
 * refreshes those totals as soon as `isSyncing` goes false. Takes plain values rather than the
 * whole [SettingsCategoryState] so it stays trivially unit-testable.
 */
internal fun cachedDataSupportingText(
    isSyncing: Boolean,
    syncProgress: SyncProgress?,
    cachedDeviceCount: Int,
    cachedObjectCount: Int,
    cachedImageCount: Int,
    persistentCacheFiles: Int,
    persistentCacheBytes: Long,
): UiText {
    val liveAttachmentProgress =
        if (isSyncing && syncProgress?.itemKind == SyncItemKind.ImagesDocuments) {
            val completed = syncProgress.itemCompleted ?: 0
            val total = syncProgress.itemTotal ?: 0
            val bytes = formatBytes(syncProgress.bytesDownloaded ?: 0L)
            UiText.Resource(
                R.string.settings_cached_downloading_progress,
                listOf(completed, total, bytes),
            )
        } else {
            null
        }
    return UiText.Joined(
        listOfNotNull(
            liveAttachmentProgress,
            UiText.Resource(
                R.string.settings_cached_totals,
                listOf(cachedDeviceCount, cachedObjectCount, cachedImageCount),
            ),
            UiText.Resource(
                R.string.settings_cached_files,
                listOf(persistentCacheFiles, formatBytes(persistentCacheBytes)),
            ),
            UiText.Resource(R.string.settings_cached_storage_note),
        ),
        "\n",
    )
}

private const val MAX_NAV_BAR_ITEMS = 5
private const val MAX_SHORTCUT_ITEMS = 4

private val TWO_FINGER_SHORTCUTS =
    setOf(
        GestureShortcut.TwoFingerDown,
        GestureShortcut.TwoFingerLeft,
        GestureShortcut.TwoFingerRight,
    )

private val THREE_FINGER_SHORTCUTS =
    setOf(
        GestureShortcut.ThreeFingerUp,
        GestureShortcut.ThreeFingerDown,
        GestureShortcut.ThreeFingerLeft,
        GestureShortcut.ThreeFingerRight,
    )

internal data class SettingsCategoryState(
    val credentials: NetBoxCredentials,
    /** False while the API token is still being decrypted (shown as a loading state). */
    val tokensReady: Boolean = true,
    val serverProfiles: List<ServerProfile> = emptyList(),
    val activeServerId: String? = null,
    val currentUser: NetBoxUserIdentity?,
    val serverVersion: String?,
    val isLoadingCurrentUser: Boolean,
    val connectionTest: ConnectionTestState,
    val tokenVisible: Boolean,
    val isSyncing: Boolean,
    val syncIssue: SyncIssue?,
    val lastSuccessfulSyncAt: Long? = null,
    val syncProgress: SyncProgress? = null,
    val syncOverview: SyncOverview = SyncOverview(),
    val offlineMode: Boolean = false,
    val cachedDeviceCount: Int,
    val cachedObjectCount: Int,
    val cachedImageCount: Int,
    val persistentCacheBytes: Long,
    val persistentCacheFiles: Int,
    val syncAttachmentsToDisk: Boolean,
    val syncOnlyOnWifi: Boolean,
    val syncWhileRoaming: Boolean,
    val syncOnAppLaunch: Boolean,
    val syncConcurrency: Int = 3,
    val syncOnlyWhenCharging: Boolean = false,
    val syncIntervalHours: Int = 6,
    val changeNotificationsEnabled: Boolean,
    val changeNotificationFilters: Set<String>,
    val gestureActions: Map<GestureShortcut, GestureAction>,
    val gestureTargets: Map<GestureShortcut, GestureTarget>,
    val gestureModels: List<NetBoxModelEntity>,
    val objectChoices: (endpointPath: String, query: String) -> Flow<List<NetBoxObjectEntity>>,
    val navBarItems: List<NavBarItem>,
    val shortcutItems: List<NavBarItem>,
    val scannerLens: ScannerLens,
    val scannerRearLens: ScannerRearLens,
    val scannerResolution: ScannerResolution,
    val printSettings: PrintSettings,
    val hiddenFieldKeys: Set<String>,
    val pinnedModelPaths: Set<String>,
    val themeMode: ThemeMode,
    val themeAccent: ThemeAccent,
    val objectTypeAccents: Map<String, ThemeAccent>,
    val showTopologyDeviceTypeImages: Boolean,
    val scheduledBackupEnabled: Boolean = false,
    val scheduledBackupFrequency: BackupFrequency = BackupFrequency.Weekly,
    val scheduledBackupFolderUri: String? = null,
    val scheduledBackupPasswordSet: Boolean = false,
    val lastBackupAt: Long? = null,
    val backupError: String? = null,
    val backupOperation: BackupOperationState = BackupOperationState.Idle,
)

internal data class SettingsCategoryActions(
    val onEditServer: () -> Unit,
    val onSwitchServer: (String) -> Unit = {},
    val onAddServer: (String, String, String?) -> Unit = { _, _, _ -> },
    val onUpdateServer: (String, String, String, String?) -> Unit = { _, _, _, _ -> },
    val onRemoveServer: (String) -> Unit = {},
    val onTestConnection: () -> Unit,
    val onShowToken: () -> Unit,
    val onHideToken: () -> Unit,
    val onCopyToken: () -> Unit,
    val onShareSetup: () -> Unit,
    val onSync: () -> Unit,
    val onSetSyncAttachmentsToDisk: (Boolean) -> Unit,
    val onSetSyncOnlyOnWifi: (Boolean) -> Unit,
    val onSetSyncWhileRoaming: (Boolean) -> Unit,
    val onSetSyncOnAppLaunch: (Boolean) -> Unit,
    val onSetSyncConcurrency: (Int) -> Unit = {},
    val onSetSyncOnlyWhenCharging: (Boolean) -> Unit = {},
    val onSetSyncIntervalHours: (Int) -> Unit = {},
    val onSetThemeMode: (ThemeMode) -> Unit,
    val onSetThemeAccent: (ThemeAccent) -> Unit,
    val onShowObjectTypeColors: () -> Unit,
    val onShowHiddenFields: () -> Unit,
    val onShowLibraries: () -> Unit = {},
    val onShowSyncDiagnostics: () -> Unit = {},
    val onSetScannerLens: (ScannerLens) -> Unit,
    val onSetScannerRearLens: (ScannerRearLens) -> Unit,
    val onSetScannerResolution: (ScannerResolution) -> Unit,
    val onUpdatePrintSettings: ((PrintSettings) -> PrintSettings) -> Unit,
    val onSetDefaultPrinter: (String, String) -> Unit,
    val onClearDefaultPrinter: () -> Unit,
    val onSetShowTopologyDeviceTypeImages: (Boolean) -> Unit,
    val onExportBackup: () -> Unit = {},
    val onImportBackup: () -> Unit = {},
    val onChooseBackupFolder: () -> Unit = {},
    val onEditScheduledBackupPassword: () -> Unit = {},
    val onSetScheduledBackupEnabled: (Boolean) -> Unit = {},
    val onSetScheduledBackupFrequency: (BackupFrequency) -> Unit = {},
    val onSetChangeNotificationsEnabled: (Boolean) -> Unit,
    val onShowChangeNotifications: () -> Unit,
    val onSetGestureAction: (GestureShortcut, GestureAction) -> Unit,
    val onSetGestureTarget: (GestureShortcut, NetBoxModelEntity) -> Unit,
    val onSetGestureDetailTarget: (GestureShortcut, NetBoxObjectEntity) -> Unit,
    val onAddNavBarItem: (GestureAction) -> Unit,
    val onAddNavBarModelItem: (GestureAction, NetBoxModelEntity) -> Unit,
    val onAddNavBarObjectItem: (GestureAction, NetBoxObjectEntity) -> Unit,
    val onRemoveNavBarItem: (Int) -> Unit,
    val onMoveNavBarItem: (Int, Int) -> Unit,
    val onResetNavBarItems: () -> Unit,
    val onAddShortcutItem: (GestureAction) -> Unit,
    val onAddShortcutModelItem: (GestureAction, NetBoxModelEntity) -> Unit,
    val onAddShortcutObjectItem: (GestureAction, NetBoxObjectEntity) -> Unit,
    val onRemoveShortcutItem: (Int) -> Unit,
    val onMoveShortcutItem: (Int, Int) -> Unit,
    val onResetShortcutItems: () -> Unit,
)

@Composable
internal fun SettingsCategoryContent(
    category: SettingsCategory,
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    when (category) {
        SettingsCategory.Connection -> ConnectionSettingsContent(state, actions)
        SettingsCategory.Backup -> BackupSettingsContent(state, actions)
        SettingsCategory.Sync -> SyncSettingsContent(state, actions)
        SettingsCategory.Display -> DisplaySettingsContent(state, actions)
        SettingsCategory.Camera -> CameraSettingsContent(state, actions)
        SettingsCategory.Printing ->
            PrintingSettingsSection(
                settings = state.printSettings,
                onUpdate = actions.onUpdatePrintSettings,
                onSetDefaultPrinter = actions.onSetDefaultPrinter,
                onClearDefaultPrinter = actions.onClearDefaultPrinter,
            )
        SettingsCategory.Gestures -> GestureSettingsContent(state, actions)
        SettingsCategory.NavigationBar -> NavBarSettingsContent(state, actions)
        SettingsCategory.Shortcuts -> ShortcutSettingsContent(state, actions)
        SettingsCategory.Notifications -> NotificationSettingsContent(state, actions)
        SettingsCategory.About ->
            AboutSettingsContent(
                serverVersion = state.serverVersion,
                onShowLibraries = actions.onShowLibraries,
            )
    }
}

@Composable
private fun BackupSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    var frequencyMenuExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_settings_backup),
            icon = Icons.Default.FolderSpecial,
        ) {
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onExportBackup),
                leadingContent = { Icon(Icons.Default.Upload, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_export_settings)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_create_a_portable_backup_without))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onImportBackup),
                leadingContent = { Icon(Icons.Default.Download, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_restore_settings)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_import_a_backup_created_by))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
        }
        SettingsGroupCard(
            title = stringResource(R.string.settings_scheduled_backups),
            icon = Icons.Default.Schedule,
        ) {
            SettingsToggleItem(
                checked = state.scheduledBackupEnabled,
                onCheckedChange = actions.onSetScheduledBackupEnabled,
                leadingContent = { Icon(Icons.Default.Autorenew, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_create_backups_automatically))
                },
                supportingContent = {
                    Text(
                        if (state.scheduledBackupFolderUri.isNullOrBlank()) {
                            stringResource(R.string.settings_choose_a_directory_below_before)
                        } else {
                            stringResource(
                                R.string.settings_runs,
                                stringResource(state.scheduledBackupFrequency.labelRes).lowercase(),
                            )
                        }
                    )
                },
            )
            SettingsListItem(
                modifier =
                    Modifier.clickable(
                        enabled = state.scheduledBackupEnabled,
                        onClick = { frequencyMenuExpanded = true },
                    ),
                leadingContent = { Icon(Icons.Default.Repeat, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_frequency)) },
                supportingContent = {
                    Text(stringResource(state.scheduledBackupFrequency.labelRes))
                },
                trailingContent = {
                    Box {
                        Icon(
                            Icons.Default.ExpandMore,
                            contentDescription = stringResource(R.string.settings_choose_frequency),
                        )
                        DropdownMenu(
                            expanded = frequencyMenuExpanded,
                            onDismissRequest = { frequencyMenuExpanded = false },
                        ) {
                            BackupFrequency.entries.forEach { frequency ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(frequency.labelRes)) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Schedule, contentDescription = null)
                                    },
                                    onClick = {
                                        actions.onSetScheduledBackupFrequency(frequency)
                                        frequencyMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onChooseBackupFolder),
                leadingContent = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_backup_directory)) },
                supportingContent = {
                    Text(
                        state.scheduledBackupFolderUri?.let {
                            stringResource(R.string.settings_directory_selected)
                        } ?: stringResource(R.string.settings_not_configured)
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            SettingsListItem(
                modifier =
                    Modifier.clickable(
                        enabled = state.scheduledBackupEnabled,
                        onClick = actions.onEditScheduledBackupPassword,
                    ),
                leadingContent = { Icon(Icons.Default.Password, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.onboarding_backup_password)) },
                supportingContent = {
                    Text(
                        if (state.scheduledBackupPasswordSet) {
                            stringResource(R.string.settings_automatic_backups_are_encrypted)
                        } else {
                            stringResource(R.string.settings_optional_leave_empty_for_an)
                        }
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            state.lastBackupAt?.let { timestamp ->
                SettingsListItem(
                    leadingContent = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    headlineContent = { Text(stringResource(R.string.settings_last_backup)) },
                    supportingContent = { Text(formatBackupTimestamp(timestamp)) },
                )
            }
            state.backupError?.let { error ->
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private fun formatBackupTimestamp(timestamp: Long): String =
    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(timestamp))

@Composable
private fun ConnectionSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_connection),
            icon = Icons.Default.Dns,
        ) {
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onEditServer),
                leadingContent = { Icon(Icons.Default.Cloud, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_active_netbox_instance))
                },
                supportingContent = {
                    Text(
                        state.serverProfiles
                            .firstOrNull { it.id == state.activeServerId }
                            ?.displayName
                            ?.takeIf { it.isNotBlank() } ?: state.credentials.baseUrl
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onEditServer),
                leadingContent = { Icon(Icons.Default.Dns, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_manage_server_connections))
                },
                supportingContent = {
                    Text(
                        if (state.serverProfiles.size == 1) "1 saved instance"
                        else "${state.serverProfiles.size} saved instances"
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Person, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_signed_in_as)) },
                supportingContent = {
                    Text(
                        when {
                            state.currentUser != null ->
                                buildString {
                                    append(state.currentUser.summary)
                                    state.currentUser.email?.let { append(" · ").append(it) }
                                }
                            state.isLoadingCurrentUser ->
                                stringResource(R.string.settings_checking_netbox_credentials)
                            else -> stringResource(R.string.settings_not_available_from_this_api)
                        }
                    )
                },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_netbox_version)) },
                supportingContent = {
                    Text(state.serverVersion ?: stringResource(R.string.settings_not_available_yet))
                },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Key, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_api_token)) },
                supportingContent = {
                    Text(
                        when {
                            !state.tokensReady ->
                                stringResource(R.string.settings_api_token_loading)
                            state.credentials.token.isBlank() ->
                                stringResource(R.string.settings_not_configured)
                            state.tokenVisible -> state.credentials.token
                            else -> "••••••••••••"
                        }
                    )
                },
                trailingContent = {
                    Row {
                        IconButton(
                            onClick =
                                if (state.credentials.token.isBlank()) actions.onShowToken
                                else if (state.tokenVisible) actions.onHideToken
                                else actions.onShowToken
                        ) {
                            Icon(
                                if (state.tokenVisible) Icons.Default.VisibilityOff
                                else Icons.Default.Visibility,
                                contentDescription =
                                    if (state.tokenVisible)
                                        stringResource(R.string.settings_hide_api_token)
                                    else stringResource(R.string.settings_show_api_token),
                            )
                        }
                        IconButton(
                            onClick = actions.onCopyToken,
                            enabled = state.tokensReady && state.credentials.token.isNotBlank(),
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription =
                                    stringResource(R.string.settings_copy_api_token),
                            )
                        }
                    }
                },
            )
            SettingsListItem(
                modifier =
                    Modifier.clickable(
                        enabled = state.tokensReady && state.credentials.isValid,
                        onClick = actions.onShareSetup,
                    ),
                leadingContent = { Icon(Icons.Default.QrCodeScanner, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_share_connection_setup))
                },
                supportingContent = { Text(stringResource(R.string.settings_show_a_qr_code_with)) },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                OutlinedButton(
                    onClick = actions.onTestConnection,
                    enabled =
                        state.credentials.isValid &&
                            state.connectionTest !is ConnectionTestState.Testing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        if (state.connectionTest is ConnectionTestState.Testing) Icons.Default.Sync
                        else Icons.Default.NetworkCheck,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (state.connectionTest is ConnectionTestState.Testing) {
                            stringResource(R.string.settings_testing_connection)
                        } else {
                            stringResource(R.string.settings_test_connection)
                        }
                    )
                }
                when (val result = state.connectionTest) {
                    is ConnectionTestState.Success ->
                        Text(
                            result.message,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    is ConnectionTestState.Failure ->
                        Text(
                            result.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    ConnectionTestState.Idle,
                    ConnectionTestState.Testing -> Unit
                }
            }
        }
    }
}

private val SYNC_CONCURRENCY_PRESETS = listOf(1, 2, 3, 4, 6, 8)
private val SYNC_INTERVAL_HOUR_PRESETS = listOf(1, 3, 6, 12, 24)

@Composable
private fun SyncSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    var concurrencyMenuExpanded by remember { mutableStateOf(false) }
    var intervalMenuExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // A single consolidated sync-status indicator (NBC-334) - SyncIssueCard and SyncStatusCard
        // are mutually exclusive, mirroring DashboardScreen's shouldShowSyncIssue/
        // shouldShowSyncStatus idiom, instead of this screen's former separate top card (shown
        // only on error) plus a second bare "Syncing…" label on the "Cached data" button below.
        state.syncIssue?.let { issue ->
            SyncIssueCard(issue, onRetry = actions.onSync, isSyncing = state.isSyncing)
        }
            ?: SyncStatusCard(
                overview = state.syncOverview,
                lastSuccessfulSyncAt = state.lastSuccessfulSyncAt,
                offlineMode = state.offlineMode,
                onShowDetails = actions.onShowSyncDiagnostics,
            )
        // Always reachable, including while the issue card takes the status card's place (NBC-455).
        SettingsSingleItemCard {
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onShowSyncDiagnostics),
                leadingContent = { Icon(Icons.Default.Troubleshoot, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_sync_diagnostics)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_sync_history_scheduled_syncs_and))
                },
            )
        }
        SettingsGroupCard(
            title = stringResource(R.string.settings_sync_policy),
            icon = Icons.Default.Sync,
        ) {
            SettingsToggleItem(
                checked = state.syncAttachmentsToDisk,
                onCheckedChange = actions.onSetSyncAttachmentsToDisk,
                leadingContent = { Icon(Icons.Default.Download, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_sync_attachments_to_disk))
                },
                supportingContent = {
                    Text(stringResource(R.string.settings_download_documents_and_images_on))
                },
            )
            SettingsToggleItem(
                checked = state.syncOnlyOnWifi,
                onCheckedChange = actions.onSetSyncOnlyOnWifi,
                leadingContent = { Icon(Icons.Default.Wifi, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_sync_only_on_wi_fi)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_use_an_unmetered_connection_for))
                },
            )
            SettingsToggleItem(
                checked = state.syncWhileRoaming,
                onCheckedChange = actions.onSetSyncWhileRoaming,
                enabled = !state.syncOnlyOnWifi,
                leadingContent = {
                    Icon(Icons.Default.SignalCellularAlt, contentDescription = null)
                },
                headlineContent = { Text(stringResource(R.string.settings_sync_while_roaming)) },
                supportingContent = {
                    Text(
                        if (state.syncOnlyOnWifi) {
                            stringResource(R.string.settings_no_effect_while_wi_fi)
                        } else {
                            stringResource(R.string.settings_allow_sync_over_a_roaming)
                        }
                    )
                },
            )
            SettingsToggleItem(
                checked = state.syncOnAppLaunch,
                onCheckedChange = actions.onSetSyncOnAppLaunch,
                leadingContent = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_sync_on_app_launch)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_refresh_netbox_in_the_background))
                },
            )
            SettingsToggleItem(
                checked = state.syncOnlyWhenCharging,
                onCheckedChange = actions.onSetSyncOnlyWhenCharging,
                leadingContent = {
                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null)
                },
                headlineContent = {
                    Text(stringResource(R.string.settings_sync_only_while_charging))
                },
                supportingContent = {
                    Text(stringResource(R.string.settings_restrict_background_and_manual_sync))
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable { intervalMenuExpanded = true },
                leadingContent = { Icon(Icons.Default.Schedule, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_background_sync_interval))
                },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.settings_check_for_changes_every_hour,
                            state.syncIntervalHours,
                        )
                    )
                },
                trailingContent = {
                    Box {
                        Icon(Icons.Default.ExpandMore, contentDescription = null)
                        DropdownMenu(
                            expanded = intervalMenuExpanded,
                            onDismissRequest = { intervalMenuExpanded = false },
                        ) {
                            SYNC_INTERVAL_HOUR_PRESETS.forEach { hours ->
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.settings_hour_s, hours))
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Schedule, contentDescription = null)
                                    },
                                    onClick = {
                                        actions.onSetSyncIntervalHours(hours)
                                        intervalMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable { concurrencyMenuExpanded = true },
                leadingContent = { Icon(Icons.Default.Speed, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_sync_concurrency)) },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.settings_endpoint_s_at_once_higher,
                            state.syncConcurrency,
                        )
                    )
                },
                trailingContent = {
                    Box {
                        Icon(Icons.Default.ExpandMore, contentDescription = null)
                        DropdownMenu(
                            expanded = concurrencyMenuExpanded,
                            onDismissRequest = { concurrencyMenuExpanded = false },
                        ) {
                            SYNC_CONCURRENCY_PRESETS.forEach { concurrency ->
                                DropdownMenuItem(
                                    text = { Text(concurrency.toString()) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Speed, contentDescription = null)
                                    },
                                    onClick = {
                                        actions.onSetSyncConcurrency(concurrency)
                                        concurrencyMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
        }
        SettingsSingleItemCard {
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Storage, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.common_cached_data)) },
                supportingContent = {
                    Text(
                        cachedDataSupportingText(
                                isSyncing = state.isSyncing,
                                syncProgress = state.syncProgress,
                                cachedDeviceCount = state.cachedDeviceCount,
                                cachedObjectCount = state.cachedObjectCount,
                                cachedImageCount = state.cachedImageCount,
                                persistentCacheFiles = state.persistentCacheFiles,
                                persistentCacheBytes = state.persistentCacheBytes,
                            )
                            .asString()
                    )
                },
            )
            // Status lives solely in the SyncStatusCard/SyncIssueCard above (NBC-334) - this button
            // is purely the manual-sync action/control, not a second status indicator, so its
            // label doesn't change while syncing (just disables like any other in-flight action).
            Button(
                onClick = actions.onSync,
                enabled = !state.isSyncing,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                RotatingSyncIcon(
                    Icons.Default.Sync,
                    contentDescription = null,
                    syncing = state.isSyncing,
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_sync_now))
            }
        }
    }
}

@Composable
private fun DisplaySettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    var themeModeMenuExpanded by remember { mutableStateOf(false) }
    var themeAccentMenuExpanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_appearance),
            icon = Icons.Default.Palette,
        ) {
            SettingsListItem(
                modifier = Modifier.clickable { themeModeMenuExpanded = true },
                leadingContent = {
                    Icon(
                        when (state.themeMode) {
                            ThemeMode.FollowSystem -> Icons.Default.BrightnessAuto
                            ThemeMode.Light -> Icons.Default.LightMode
                            ThemeMode.Dark -> Icons.Default.DarkMode
                        },
                        contentDescription = null,
                    )
                },
                headlineContent = { Text(stringResource(R.string.settings_color_scheme)) },
                supportingContent = { Text(stringResource(state.themeMode.labelRes)) },
                trailingContent = {
                    Box {
                        Icon(Icons.Default.ExpandMore, contentDescription = null)
                        DropdownMenu(
                            expanded = themeModeMenuExpanded,
                            onDismissRequest = { themeModeMenuExpanded = false },
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(mode.labelRes)) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Palette, contentDescription = null)
                                    },
                                    onClick = {
                                        actions.onSetThemeMode(mode)
                                        themeModeMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable { themeAccentMenuExpanded = true },
                leadingContent = { Icon(Icons.Default.Colorize, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_accent_color)) },
                supportingContent = { Text(stringResource(state.themeAccent.labelRes)) },
                trailingContent = {
                    Box {
                        Icon(Icons.Default.ExpandMore, contentDescription = null)
                        DropdownMenu(
                            expanded = themeAccentMenuExpanded,
                            onDismissRequest = { themeAccentMenuExpanded = false },
                        ) {
                            ThemeAccent.entries.forEach { accent ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(accent.labelRes)) },
                                    leadingIcon = {
                                        Icon(Icons.Default.Palette, contentDescription = null)
                                    },
                                    onClick = {
                                        actions.onSetThemeAccent(accent)
                                        themeAccentMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onShowObjectTypeColors),
                leadingContent = { Icon(Icons.Default.Storage, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_object_type_colors)) },
                supportingContent = {
                    Text(
                        if (state.objectTypeAccents.isEmpty())
                            stringResource(R.string.settings_automatic_colors)
                        else "${state.objectTypeAccents.size} customized object types"
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
        }
        SettingsGroupCard(
            title = stringResource(R.string.settings_content),
            icon = Icons.Default.Visibility,
        ) {
            SettingsListItem(
                modifier = Modifier.clickable(onClick = actions.onShowHiddenFields),
                leadingContent = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_hidden_fields)) },
                supportingContent = {
                    Text(
                        if (state.hiddenFieldKeys.isEmpty()) {
                            stringResource(R.string.settings_no_fields_hidden_by_default)
                        } else {
                            val countLabel =
                                if (state.hiddenFieldKeys.size == 1) "field" else "fields"
                            "$countLabel hidden by default · ${state.hiddenFieldKeys.sorted().joinToString(", ")}"
                        }
                    )
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.hiddenFieldKeys.isNotEmpty()) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription =
                                    stringResource(R.string.settings_hidden_fields_configured),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.PushPin, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_pinned_item_types)) },
                supportingContent = {
                    Text(
                        if (state.pinnedModelPaths.isEmpty())
                            stringResource(R.string.settings_no_item_types_pinned)
                        else
                            "${state.pinnedModelPaths.size} pinned · Long-press an item type on Add to change this"
                    )
                },
            )
            SettingsToggleItem(
                checked = state.showTopologyDeviceTypeImages,
                onCheckedChange = actions.onSetShowTopologyDeviceTypeImages,
                leadingContent = { Icon(Icons.Default.Hub, contentDescription = null) },
                headlineContent = {
                    Text(stringResource(R.string.settings_topology_device_images))
                },
                supportingContent = {
                    Text(stringResource(R.string.settings_use_cached_device_type_front))
                },
            )
        }
    }
}

@Composable
private fun CameraSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    var scannerLensMenuExpanded by remember { mutableStateOf(false) }
    var scannerRearLensMenuExpanded by remember { mutableStateOf(false) }
    var scannerResolutionMenuExpanded by remember { mutableStateOf(false) }
    SettingsGroupCard(
        title = stringResource(R.string.settings_scanner),
        icon = Icons.Default.Cameraswitch,
    ) {
        SettingsListItem(
            modifier = Modifier.clickable { scannerLensMenuExpanded = true },
            leadingContent = { Icon(Icons.Default.PhotoCamera, contentDescription = null) },
            headlineContent = { Text(stringResource(R.string.settings_scanner_default_camera)) },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.settings_falls_back_when_unavailable,
                        stringResource(state.scannerLens.labelRes),
                    )
                )
            },
            trailingContent = {
                Box {
                    Icon(Icons.Default.ExpandMore, contentDescription = null)
                    DropdownMenu(
                        expanded = scannerLensMenuExpanded,
                        onDismissRequest = { scannerLensMenuExpanded = false },
                    ) {
                        ScannerLens.entries.forEach { lens ->
                            DropdownMenuItem(
                                text = { Text(stringResource(lens.labelRes)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Cameraswitch, contentDescription = null)
                                },
                                onClick = {
                                    actions.onSetScannerLens(lens)
                                    scannerLensMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            },
        )
        SettingsListItem(
            modifier = Modifier.clickable { scannerRearLensMenuExpanded = true },
            leadingContent = { Icon(Icons.Default.Cameraswitch, contentDescription = null) },
            headlineContent = { Text(stringResource(R.string.settings_default_rear_lens)) },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.settings_uses_the_closest_available_lens,
                        stringResource(state.scannerRearLens.labelRes),
                    )
                )
            },
            trailingContent = {
                Box {
                    Icon(Icons.Default.ExpandMore, contentDescription = null)
                    DropdownMenu(
                        expanded = scannerRearLensMenuExpanded,
                        onDismissRequest = { scannerRearLensMenuExpanded = false },
                    ) {
                        ScannerRearLens.entries.forEach { lens ->
                            DropdownMenuItem(
                                text = { Text(stringResource(lens.labelRes)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Cameraswitch, contentDescription = null)
                                },
                                onClick = {
                                    actions.onSetScannerRearLens(lens)
                                    scannerRearLensMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            },
        )
        SettingsListItem(
            modifier = Modifier.clickable { scannerResolutionMenuExpanded = true },
            leadingContent = { Icon(Icons.Default.HighQuality, contentDescription = null) },
            headlineContent = { Text(stringResource(R.string.settings_scan_resolution)) },
            supportingContent = {
                Text(
                    stringResource(
                        R.string.settings_higher_catches_smaller_or_farther,
                        stringResource(state.scannerResolution.labelRes),
                    )
                )
            },
            trailingContent = {
                Box {
                    Icon(Icons.Default.ExpandMore, contentDescription = null)
                    DropdownMenu(
                        expanded = scannerResolutionMenuExpanded,
                        onDismissRequest = { scannerResolutionMenuExpanded = false },
                    ) {
                        ScannerResolution.entries.forEach { resolution ->
                            DropdownMenuItem(
                                text = { Text(stringResource(resolution.labelRes)) },
                                leadingIcon = {
                                    Icon(Icons.Default.HighQuality, contentDescription = null)
                                },
                                onClick = {
                                    actions.onSetScannerResolution(resolution)
                                    scannerResolutionMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun GestureSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_two_finger_gestures),
            icon = Icons.Default.TouchApp,
        ) {
            GestureShortcut.entries
                .filter { it in TWO_FINGER_SHORTCUTS }
                .forEach { shortcut ->
                    GestureShortcutRow(
                        shortcut = shortcut,
                        action = state.gestureActions[shortcut] ?: GestureAction.Off,
                        target = state.gestureTargets[shortcut],
                        models = state.gestureModels,
                        objectChoices = state.objectChoices,
                        onActionSelected = { action ->
                            actions.onSetGestureAction(shortcut, action)
                        },
                        onTargetSelected = { model -> actions.onSetGestureTarget(shortcut, model) },
                        onDetailTargetSelected = { obj ->
                            actions.onSetGestureDetailTarget(shortcut, obj)
                        },
                    )
                }
        }
        SettingsGroupCard(
            title = stringResource(R.string.settings_three_finger_gestures),
            icon = Icons.Default.TouchApp,
        ) {
            GestureShortcut.entries
                .filter { it in THREE_FINGER_SHORTCUTS }
                .forEach { shortcut ->
                    GestureShortcutRow(
                        shortcut = shortcut,
                        action = state.gestureActions[shortcut] ?: GestureAction.Off,
                        target = state.gestureTargets[shortcut],
                        models = state.gestureModels,
                        objectChoices = state.objectChoices,
                        onActionSelected = { action ->
                            actions.onSetGestureAction(shortcut, action)
                        },
                        onTargetSelected = { model -> actions.onSetGestureTarget(shortcut, model) },
                        onDetailTargetSelected = { obj ->
                            actions.onSetGestureDetailTarget(shortcut, obj)
                        },
                    )
                }
        }
    }
}

@Composable
private fun NavBarSettingsContent(state: SettingsCategoryState, actions: SettingsCategoryActions) {
    var pickerAction by remember { mutableStateOf<GestureAction?>(null) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    val items = state.navBarItems

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_navigation_bar_buttons),
            icon = Icons.Default.ViewCarousel,
        ) {
            items.forEachIndexed { index, item ->
                SettingsListItem(
                    leadingContent = {
                        Icon(iconForGestureAction(item.action), contentDescription = null)
                    },
                    headlineContent = {
                        Text(item.target?.label ?: stringResource(item.action.labelRes))
                    },
                    trailingContent = {
                        Row {
                            IconButton(
                                onClick = { actions.onMoveNavBarItem(index, index - 1) },
                                enabled = index > 0,
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = stringResource(R.string.settings_move_up),
                                )
                            }
                            IconButton(
                                onClick = { actions.onMoveNavBarItem(index, index + 1) },
                                enabled = index < items.lastIndex,
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription =
                                        stringResource(R.string.settings_move_down),
                                )
                            }
                            IconButton(
                                onClick = { actions.onRemoveNavBarItem(index) },
                                enabled = items.size > 1,
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.settings_remove),
                                )
                            }
                        }
                    },
                )
            }
            if (items.size < MAX_NAV_BAR_ITEMS) {
                Box {
                    SettingsListItem(
                        modifier = Modifier.clickable { addMenuExpanded = true },
                        leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
                        headlineContent = { Text(stringResource(R.string.settings_add_button)) },
                    )
                    DropdownMenu(
                        expanded = addMenuExpanded,
                        onDismissRequest = { addMenuExpanded = false },
                    ) {
                        GestureAction.navigational.forEach { candidate ->
                            DropdownMenuItem(
                                text = { Text(stringResource(candidate.labelRes)) },
                                leadingIcon = {
                                    Icon(iconForGestureAction(candidate), contentDescription = null)
                                },
                                onClick = {
                                    addMenuExpanded = false
                                    when (candidate) {
                                        GestureAction.AddSpecific,
                                        GestureAction.ListSpecific,
                                        GestureAction.DetailSpecific -> pickerAction = candidate
                                        else -> actions.onAddNavBarItem(candidate)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        SettingsSingleItemCard {
            SettingsListItem(
                modifier = Modifier.clickable { actions.onResetNavBarItems() },
                leadingContent = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_reset_to_defaults)) },
            )
        }
    }
    pickerAction?.let { action ->
        ActionTargetPickerDialog(
            action = action,
            models = state.gestureModels,
            objectChoices = state.objectChoices,
            onDismiss = { pickerAction = null },
            onModelSelected = { model ->
                actions.onAddNavBarModelItem(action, model)
                pickerAction = null
            },
            onObjectSelected = { obj ->
                actions.onAddNavBarObjectItem(action, obj)
                pickerAction = null
            },
        )
    }
}

@Composable
private fun ShortcutSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    var pickerAction by remember { mutableStateOf<GestureAction?>(null) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    val items = state.shortcutItems

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.settings_launcher_shortcuts),
            icon = Icons.Default.AppShortcut,
        ) {
            items.forEachIndexed { index, item ->
                SettingsListItem(
                    leadingContent = {
                        Icon(iconForGestureAction(item.action), contentDescription = null)
                    },
                    headlineContent = {
                        Text(item.target?.label ?: stringResource(item.action.labelRes))
                    },
                    trailingContent = {
                        Row {
                            IconButton(
                                onClick = { actions.onMoveShortcutItem(index, index - 1) },
                                enabled = index > 0,
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = stringResource(R.string.settings_move_up),
                                )
                            }
                            IconButton(
                                onClick = { actions.onMoveShortcutItem(index, index + 1) },
                                enabled = index < items.lastIndex,
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription =
                                        stringResource(R.string.settings_move_down),
                                )
                            }
                            IconButton(
                                onClick = { actions.onRemoveShortcutItem(index) },
                                enabled = items.size > 1,
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.settings_remove),
                                )
                            }
                        }
                    },
                )
            }
            if (items.size < MAX_SHORTCUT_ITEMS) {
                Box {
                    SettingsListItem(
                        modifier = Modifier.clickable { addMenuExpanded = true },
                        leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
                        headlineContent = { Text(stringResource(R.string.settings_add_shortcut)) },
                    )
                    DropdownMenu(
                        expanded = addMenuExpanded,
                        onDismissRequest = { addMenuExpanded = false },
                    ) {
                        GestureAction.shortcutable.forEach { candidate ->
                            DropdownMenuItem(
                                text = { Text(stringResource(candidate.labelRes)) },
                                leadingIcon = {
                                    Icon(iconForGestureAction(candidate), contentDescription = null)
                                },
                                onClick = {
                                    addMenuExpanded = false
                                    when (candidate) {
                                        GestureAction.AddSpecific,
                                        GestureAction.ListSpecific,
                                        GestureAction.DetailSpecific -> pickerAction = candidate
                                        else -> actions.onAddShortcutItem(candidate)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        SettingsSingleItemCard {
            SettingsListItem(
                modifier = Modifier.clickable { actions.onResetShortcutItems() },
                leadingContent = { Icon(Icons.Default.RestartAlt, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_reset_to_defaults)) },
            )
        }
    }
    pickerAction?.let { action ->
        ActionTargetPickerDialog(
            action = action,
            models = state.gestureModels,
            objectChoices = state.objectChoices,
            onDismiss = { pickerAction = null },
            onModelSelected = { model ->
                actions.onAddShortcutModelItem(action, model)
                pickerAction = null
            },
            onObjectSelected = { obj ->
                actions.onAddShortcutObjectItem(action, obj)
                pickerAction = null
            },
        )
    }
}

@Composable
private fun NotificationSettingsContent(
    state: SettingsCategoryState,
    actions: SettingsCategoryActions,
) {
    SettingsSingleItemCard {
        SettingsToggleItem(
            checked = state.changeNotificationsEnabled,
            onCheckedChange = actions.onSetChangeNotificationsEnabled,
            leadingContent = { Icon(Icons.Default.Notifications, contentDescription = null) },
            headlineContent = {
                Text(stringResource(R.string.settings_netbox_change_notifications))
            },
            supportingContent = {
                Text(
                    if (state.changeNotificationsEnabled) {
                        selectedChangeNotificationSummary(state.changeNotificationFilters)
                    } else {
                        stringResource(R.string.settings_disabled_by_default_notify_only)
                    }
                )
            },
        )
        if (state.changeNotificationsEnabled) {
            OutlinedButton(
                onClick = actions.onShowChangeNotifications,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Icon(Icons.Default.FilterList, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_choose_change_types))
            }
        }
    }
}

@Composable
private fun AboutSettingsContent(serverVersion: String?, onShowLibraries: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val appIconBitmap = remember {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap()?.asImageBitmap()
    }
    var buildTapCount by remember { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupCard(
            title = stringResource(R.string.app_name),
            icon = Icons.Default.Info,
            headerContent = {
                if (appIconBitmap != null) {
                    Image(
                        bitmap = appIconBitmap,
                        contentDescription = stringResource(R.string.settings_nyetbox_app_icon),
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
                    )
                } else {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = stringResource(R.string.settings_nyetbox_app_icon),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            },
        ) {
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Apps, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_version)) },
                supportingContent = { Text(BuildConfig.VERSION_NAME) },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Dns, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_netbox_version)) },
                supportingContent = {
                    Text(serverVersion ?: stringResource(R.string.settings_not_available_yet))
                },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_license)) },
                supportingContent = { Text(stringResource(R.string.settings_gplv3)) },
            )
            SettingsListItem(
                modifier =
                    Modifier.clickable {
                        val tapCount = buildTapCount + 1
                        buildTapCount = if (tapCount >= 7) 0 else tapCount
                        Toast.makeText(
                                context,
                                if (tapCount >= 7)
                                    resources.getString(R.string.settings_developer_mode_enabled)
                                else
                                    resources.getString(
                                        R.string.settings_more_taps_to_enable_developer_mode,
                                        7 - tapCount,
                                    ),
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                    },
                leadingContent = { Icon(Icons.Default.Tag, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_build)) },
                supportingContent = { Text(BuildConfig.GIT_REVISION) },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.DateRange, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_build_date)) },
                supportingContent = { Text(BuildConfig.BUILD_DATE) },
            )
            SettingsListItem(
                leadingContent = { Icon(Icons.Default.Apps, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_build_type)) },
                supportingContent = { Text(aboutBuildTypeLabel(BuildConfig.DEBUG).asString()) },
            )
        }
        SettingsGroupCard(
            title = stringResource(R.string.settings_project),
            icon = Icons.Default.Code,
        ) {
            ExternalLinkRow(
                context = context,
                url = "https://github.com/pschmitt/nyetbox",
                icon = Icons.Default.Public,
                title = stringResource(R.string.settings_github_repository),
                subtitle = stringResource(R.string.settings_view_the_source_code_and),
            )
            ExternalLinkRow(
                context = context,
                url = "https://github.com/sponsors/pschmitt",
                icon = Icons.Default.Favorite,
                title = stringResource(R.string.settings_sponsor_the_project),
                subtitle = stringResource(R.string.settings_support_development_on_github_sponsors),
            )
            ExternalLinkRow(
                context = context,
                url = "https://github.com/pschmitt/nyetbox/blob/main/PRIVACY.md",
                icon = Icons.Default.PrivacyTip,
                title = stringResource(R.string.settings_privacy_policy),
                subtitle = stringResource(R.string.settings_how_nyetbox_handles_data_and),
            )
            SettingsListItem(
                modifier = Modifier.clickable(onClick = onShowLibraries),
                leadingContent = { Icon(Icons.Default.Inventory2, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.settings_libraries)) },
                supportingContent = {
                    Text(stringResource(R.string.settings_open_source_dependencies_and_their))
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                },
            )
        }
    }
}

internal fun aboutBuildTypeLabel(isDebug: Boolean): UiText =
    UiText.Resource(if (isDebug) R.string.settings_debug_build else R.string.settings_release_build)

@Composable
private fun ExternalLinkRow(
    context: Context,
    url: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
) {
    SettingsListItem(
        modifier =
            Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) },
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Icon(
                Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = stringResource(R.string.common_open, title),
            )
        },
    )
}
