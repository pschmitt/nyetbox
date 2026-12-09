package dev.pschmitt.nyetbox.ui.generic

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.common.CommentCard

/** A small Markdown editor with formatting shortcuts and a live rendered preview. */
@Composable
fun MarkdownEditor(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            label = { Text(label) },
            minLines = 4,
            maxLines = 12,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MarkdownShortcut(
                R.string.markdown_bold,
                Icons.Default.FormatBold,
                "**bold**",
                value,
                onValueChange,
                enabled,
            )
            MarkdownShortcut(
                R.string.markdown_italic,
                Icons.Default.FormatItalic,
                "*italic*",
                value,
                onValueChange,
                enabled,
            )
            MarkdownShortcut(
                R.string.markdown_list,
                Icons.AutoMirrored.Filled.FormatListBulleted,
                "\n- item",
                value,
                onValueChange,
                enabled,
            )
            MarkdownShortcut(
                R.string.markdown_link,
                Icons.Default.Link,
                "[label](https://example.com)",
                value,
                onValueChange,
                enabled,
            )
            MarkdownShortcut(
                R.string.markdown_code,
                Icons.Default.Code,
                "`code`",
                value,
                onValueChange,
                enabled,
            )
        }
        if (value.isNotBlank()) {
            HorizontalDivider()
            Text(
                stringResource(R.string.common_preview),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            CommentCard(content = value)
        }
    }
}

@Composable
private fun MarkdownShortcut(
    @StringRes description: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    insertion: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
) {
    IconButton(
        enabled = enabled,
        onClick = { onValueChange(value + if (value.isBlank()) insertion else "\n$insertion") },
    ) {
        Icon(
            icon,
            contentDescription =
                stringResource(R.string.generic_insert, stringResource(description)),
        )
    }
}
