package dev.pschmitt.nyetbox.ui.pending

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.PendingEditEntity
import dev.pschmitt.nyetbox.ui.common.NyetboxCard
import dev.pschmitt.nyetbox.ui.common.NyetboxListItem
import dev.pschmitt.nyetbox.ui.common.objectType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PendingChangesScreen(
    onBack: () -> Unit,
    viewModel: PendingChangesViewModel = hiltViewModel(),
) {
    val changes by viewModel.changes.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selected by remember { mutableStateOf<PendingEditEntity?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pending_pending_changes)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                actions = {
                    if (changes.isNotEmpty()) {
                        IconButton(onClick = { confirmAll = true }) {
                            Icon(
                                Icons.Default.DeleteSweep,
                                contentDescription =
                                    stringResource(R.string.pending_revert_all_changes),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (changes.isEmpty()) {
            Box(
                Modifier.padding(padding).fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.pending_no_pending_offline_changes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        stringResource(R.string.pending_these_changes_are_stored_only),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                item {
                    Button(onClick = { confirmAll = true }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null)
                        Text(
                            stringResource(R.string.pending_revert_all),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                items(changes, key = { "${it.endpointPath}:${it.id}" }) { change ->
                    NyetboxCard(modifier = Modifier.padding(vertical = 4.dp)) {
                        NyetboxListItem(
                            leadingContent = {
                                Icon(
                                    if (change.state == PendingEditEntity.REJECTED) {
                                        Icons.Default.ErrorOutline
                                    } else if (change.state == PendingEditEntity.CREATE_QUEUED) {
                                        Icons.Default.AddCircle
                                    } else if (change.state == PendingEditEntity.DELETE_QUEUED) {
                                        Icons.Default.Delete
                                    } else Icons.Default.Edit,
                                    contentDescription = null,
                                )
                            },
                            headlineContent = { Text(viewModel.display(change)) },
                            supportingContent = {
                                Text(
                                    buildString {
                                        append("${viewModel.kind(change)} · ${change.objectType()}")
                                        change.errorMessage?.let { append("\n$it") }
                                    },
                                    color =
                                        if (change.state == PendingEditEntity.REJECTED) {
                                            MaterialTheme.colorScheme.error
                                        } else Color.Unspecified,
                                )
                            },
                            trailingContent = {
                                val rejected = change.state == PendingEditEntity.REJECTED
                                Row {
                                    if (rejected) {
                                        IconButton(onClick = { viewModel.retry(change) }) {
                                            Icon(
                                                Icons.Default.Refresh,
                                                contentDescription =
                                                    stringResource(
                                                        R.string.pending_retry_this_change
                                                    ),
                                            )
                                        }
                                    }
                                    IconButton(onClick = { selected = change }) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Undo,
                                            contentDescription =
                                                stringResource(
                                                    if (rejected)
                                                        R.string
                                                            .pending_discard_this_rejected_change
                                                    else R.string.pending_revert_this_change_2
                                                ),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    selected?.let { change ->
        AlertDialog(
            onDismissRequest = { selected = null },
            icon = { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null) },
            title = { Text(stringResource(R.string.pending_revert_this_change)) },
            text = { Text("${viewModel.kind(change)}: ${viewModel.display(change)}") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.revert(change)
                        selected = null
                    }
                ) {
                    Text(stringResource(R.string.common_revert))
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            title = { Text(stringResource(R.string.pending_revert_all_changes_2)) },
            text = {
                Text(stringResource(R.string.pending_this_removes_all_pending_offline))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.revertAll()
                        confirmAll = false
                    }
                ) {
                    Text(stringResource(R.string.pending_revert_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAll = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}
