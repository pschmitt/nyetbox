package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R

@Composable
fun FieldActionDialog(
    fieldLabel: String,
    fieldValue: String? = null,
    canEdit: Boolean,
    onEdit: () -> Unit,
    onHide: () -> Unit,
    onCopy: (() -> Unit)? = null,
    onChangelog: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    editLabel: String = stringResource(R.string.field_action_edit_field),
    showHide: Boolean = true,
) {
    val actions =
        listOfNotNull(
            if (fieldValue != null && onCopy != null) {
                ActionSheetAction(
                    label = stringResource(R.string.common_copy_value),
                    icon = Icons.Default.ContentCopy,
                    onClick = onCopy,
                )
            } else null,
            onChangelog?.let {
                ActionSheetAction(
                    label = stringResource(R.string.common_view_changelog),
                    icon = Icons.Default.History,
                    onClick = it,
                )
            },
            ActionSheetAction(
                label = editLabel,
                icon = Icons.Default.Edit,
                enabled = canEdit,
                onClick = onEdit,
            ),
            if (showHide) {
                ActionSheetAction(
                    label = stringResource(R.string.common_hide_by_default),
                    icon = Icons.Default.VisibilityOff,
                    onClick = onHide,
                )
            } else null,
        )
    ActionSheetDialog(
        title = fieldLabel,
        actions = actions,
        onDismiss = onDismiss,
    ) {
        Text(
            stringResource(R.string.common_choose_what_to_do_with),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        fieldValue?.let { value ->
            Text(
                stringResource(R.string.common_value),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(value, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
        }
    }
}
