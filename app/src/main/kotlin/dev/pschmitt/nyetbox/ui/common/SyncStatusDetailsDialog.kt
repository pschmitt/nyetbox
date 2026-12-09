package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Troubleshoot
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.LastSyncSummary
import dev.pschmitt.nyetbox.sync.SyncProgress
import dev.pschmitt.nyetbox.ui.settings.formatBytes
import java.util.concurrent.TimeUnit

/**
 * Read-only snapshot of local cache size, computed on demand (see
 * `DashboardViewModel.loadCacheSummary`) rather than kept continuously up to date, since it's only
 * ever shown after an explicit tap on [SyncStatusCard] - the same figures Settings' "Cached data"
 * card computes.
 */
data class CacheSummary(
    val deviceCount: Int,
    val objectCount: Int,
    val imageCount: Int,
    val fileCount: Int,
    val bytes: Long,
)

/**
 * The positive counterpart to [SyncIssueDetailsDialog] - shown from [SyncStatusCard] instead of a
 * bare "Synced"/"Syncing…" line, with the same cache figures Settings' "Cached data" card shows
 * (device/object/image counts, downloaded-file count and size) so a tap on the dashboard's status
 * card is useful even when nothing is actually wrong.
 */
@Composable
fun SyncStatusDetailsDialog(
    isSyncing: Boolean,
    syncProgress: SyncProgress?,
    lastSuccessfulSyncAt: Long?,
    lastSyncSummary: LastSyncSummary?,
    cacheSummary: CacheSummary?,
    onSyncNow: () -> Unit,
    onDismiss: () -> Unit,
    onShowDiagnostics: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            if (isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    Icons.Default.CloudDone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        title = { Text(syncStatusHeadline(isSyncing, syncProgress).asString()) },
        text = {
            Column {
                Text(
                    syncStatusSubText(
                            isSyncing,
                            syncProgress,
                            lastSuccessfulSyncAt,
                            System.currentTimeMillis(),
                        )
                        .asString(),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!isSyncing && lastSyncSummary != null) {
                    Text(
                        formatLastSyncSummary(lastSyncSummary).asString(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.common_cached_data),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(8.dp))
                if (cacheSummary == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.common_calculating),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    CacheSummaryRow(
                        stringResource(R.string.device_list_devices),
                        cacheSummary.deviceCount.toString(),
                    )
                    CacheSummaryRow(
                        stringResource(R.string.common_other_objects),
                        cacheSummary.objectCount.toString(),
                    )
                    CacheSummaryRow(
                        stringResource(R.string.common_image_records),
                        cacheSummary.imageCount.toString(),
                    )
                    CacheSummaryRow(
                        stringResource(R.string.common_downloaded_files),
                        "${cacheSummary.fileCount} (${formatBytes(cacheSummary.bytes)})",
                    )
                }
                if (onShowDiagnostics != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onShowDiagnostics) {
                        Icon(Icons.Default.Troubleshoot, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.common_sync_history_diagnostics))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
        dismissButton = {
            TextButton(onClick = onSyncNow, enabled = !isSyncing) {
                Icon(Icons.Default.Sync, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isSyncing) stringResource(R.string.common_syncing)
                    else stringResource(R.string.settings_sync_now)
                )
            }
        },
    )
}

/**
 * "Last sync: quick check · 58s · 3 items refreshed" / "Last sync: full sync · 4m · 512 items
 * refreshed" (NBC-435) - the after-the-fact answer to whether a sync was actually as cheap as it
 * should have been, since the live progress text alone can't distinguish the two pass types.
 */
internal fun formatLastSyncSummary(summary: LastSyncSummary): UiText {
    val seconds = TimeUnit.MILLISECONDS.toSeconds(summary.durationMillis).coerceAtLeast(0)
    val durationText =
        if (seconds < 60) UiText.Resource(R.string.sync_duration_seconds, listOf(seconds))
        else
            UiText.Resource(
                R.string.sync_duration_minutes,
                listOf(TimeUnit.SECONDS.toMinutes(seconds)),
            )
    val passLabel =
        UiText.Resource(
            if (summary.isFullSync) R.string.sync_last_sync_pass_full
            else R.string.sync_last_sync_pass_quick
        )
    val itemsLabel =
        UiText.Plural(
            R.plurals.sync_summary_items_refreshed,
            summary.itemsRefreshed,
            listOf(summary.itemsRefreshed.toString()),
        )
    return UiText.Resource(
        R.string.sync_last_sync_summary,
        listOf(passLabel, durationText, itemsLabel),
    )
}

@Composable
private fun CacheSummaryRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
