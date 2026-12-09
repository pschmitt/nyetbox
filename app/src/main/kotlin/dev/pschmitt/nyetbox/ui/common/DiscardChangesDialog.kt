package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R

/** "Discard changes?" confirmation shown when leaving a form with unsaved input. */
@Composable
fun DiscardChangesDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        icon = { Icon(Icons.Default.Warning, contentDescription = null) },
        title = { Text(stringResource(R.string.common_discard_changes)) },
        text = { Text(stringResource(R.string.common_you_have_unsaved_input_if)) },
        confirmButton = {
            TextButton(
                onClick = onDiscard,
                colors =
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.Default.Delete, contentDescription = null)
                Text(
                    stringResource(R.string.common_discard),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing) {
                Icon(Icons.Default.Edit, contentDescription = null)
                Text(
                    stringResource(R.string.common_keep_editing),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        },
    )
}
