package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.SyncIssue

@Composable
fun SyncIssueCard(
    issue: SyncIssue,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    isSyncing: Boolean = false,
    onShowDetails: (() -> Unit)? = null,
) {
    var retryRequested by remember(issue.occurredAt) { mutableStateOf(false) }
    val retryActive = retryRequested || isSyncing
    NyetboxCard(
        modifier =
            modifier.fillMaxWidth().let {
                if (onShowDetails != null) it.clickable(onClick = onShowDetails) else it
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Default.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.common_sync_issue),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(issue.message, style = MaterialTheme.typography.bodyMedium)
                onRetry?.let { retry ->
                    Button(
                        onClick = {
                            retryRequested = true
                            retry()
                        },
                        enabled = !retryActive,
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        if (retryActive) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (retryActive) stringResource(R.string.common_retrying_sync)
                            else stringResource(R.string.common_retry_sync)
                        )
                    }
                    if (retryActive) {
                        Text(
                            if (isSyncing) stringResource(R.string.common_sync_is_running)
                            else stringResource(R.string.common_retry_queued),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
