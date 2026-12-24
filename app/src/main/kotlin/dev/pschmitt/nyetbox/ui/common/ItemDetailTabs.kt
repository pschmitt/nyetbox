package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R

/** A tab in an item detail page. */
data class ItemDetailTab(
    val label: String,
    val icon: ImageVector,
    val count: Int? = null,
)

/**
 * Shared detail-page tab control.
 *
 * All tabs, including Overview, use the regular Material 3 scrollable tab treatment. This keeps the
 * interaction and visual treatment identical on device and generic item pages while still making
 * long tab lists usable on narrow screens.
 */
@Composable
fun ItemDetailTabs(
    tabs: List<ItemDetailTab>,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    PrimaryScrollableTabRow(
        selectedTabIndex = selectedTab.coerceIn(0, tabs.lastIndex),
        modifier = modifier.fillMaxWidth(),
        edgePadding = 8.dp,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        tabs.forEachIndexed { index, tab ->
            Tab(
                selected = selectedTab == index,
                onClick = { onTabSelected(index) },
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(tab.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tab.label, maxLines = 1)
                        if (tab.count != null && tab.count > 0) {
                            Spacer(Modifier.width(6.dp))
                            Badge(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ) {
                                Text(tab.count.toString())
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun overviewDetailTab() =
    ItemDetailTab(stringResource(R.string.common_overview), Icons.Default.Info)
