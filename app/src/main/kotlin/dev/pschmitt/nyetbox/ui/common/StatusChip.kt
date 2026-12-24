package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.ui.theme.OfflineOrange
import dev.pschmitt.nyetbox.ui.theme.OnOfflineOrange

@Composable
fun StatusChip(label: String?, value: String?, highlightQuery: String = "") {
    if (label == null) return
    val scheme = MaterialTheme.colorScheme
    // Container + matching on-container colors straight from the theme, so both light and dark
    // (and dynamic color) stay legible.
    val (color, contentColor) =
        when (value?.lowercase()) {
            "active" -> scheme.primaryContainer to scheme.onPrimaryContainer
            "inventory" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
            "offline" -> OfflineOrange to OnOfflineOrange
            "decommissioning",
            "failed" -> scheme.errorContainer to scheme.onErrorContainer
            else -> scheme.secondaryContainer to scheme.onSecondaryContainer
        }
    Box(
        modifier =
            Modifier.height(32.dp)
                .background(color, RoundedCornerShape(50))
                .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    statusIcon(value),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(5.dp))
                SearchHighlightedText(
                    value = label,
                    query = highlightQuery,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private fun statusIcon(value: String?) =
    when (value?.lowercase()) {
        "active" -> Icons.Default.CheckCircle
        "inventory" -> Icons.Default.Inventory2
        "offline" -> Icons.Default.CloudOff
        "decommissioning" -> Icons.Default.Archive
        "failed" -> Icons.Default.Error
        "planned" -> Icons.Default.Schedule
        "staged",
        "maintenance" -> Icons.Default.Build
        else -> Icons.Default.Info
    }
