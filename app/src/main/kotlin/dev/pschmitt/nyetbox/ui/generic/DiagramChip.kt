package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R

/** Switches a rack or a cable trace to NetBox's own drawing and back. */
@Composable
internal fun DiagramChip(
    showDiagram: Boolean,
    onShowDiagram: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = showDiagram,
        onClick = { onShowDiagram(!showDiagram) },
        label = { Text(stringResource(R.string.generic_diagram)) },
        leadingIcon = {
            Icon(
                if (showDiagram) Icons.Default.Check else Icons.Default.Image,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        modifier = modifier,
    )
}
