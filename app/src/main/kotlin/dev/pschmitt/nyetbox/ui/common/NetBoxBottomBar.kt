package dev.pschmitt.nyetbox.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.GestureAction
import dev.pschmitt.nyetbox.data.repository.NavBarItem
import dev.pschmitt.nyetbox.matchesCurrentRoute
import dev.pschmitt.nyetbox.routeForGesture
import dev.pschmitt.nyetbox.ui.navigation.Route

/** The icon for a [GestureAction] - shared with the gesture-shortcut picker in Settings. */
internal fun iconForGestureAction(action: GestureAction): ImageVector =
    when (action) {
        GestureAction.Off -> Icons.Default.Block
        GestureAction.Dashboard -> Icons.Default.Home
        GestureAction.GlobalSearch -> Icons.Default.Search
        GestureAction.Scanner -> Icons.Default.QrCodeScanner
        GestureAction.Settings -> Icons.Default.Settings
        GestureAction.Add -> Icons.Default.AddCircle
        GestureAction.AddSpecific -> Icons.Default.Add
        GestureAction.Sync -> Icons.Default.Sync
        GestureAction.SwitchServer -> Icons.Default.SwapHoriz
        GestureAction.DeviceList,
        GestureAction.ListSpecific,
        GestureAction.DetailSpecific -> Icons.Default.Storage
    }

/** The bottom bar's short on-screen label for a slot - falls back to the target's own label. */
@Composable
private fun shortLabelFor(item: NavBarItem): String =
    when (item.action) {
        GestureAction.Dashboard -> stringResource(R.string.common_home)
        GestureAction.GlobalSearch -> stringResource(R.string.common_search)
        GestureAction.Scanner -> stringResource(R.string.common_scan)
        GestureAction.Add -> stringResource(R.string.settings_add)
        GestureAction.Settings -> stringResource(R.string.sidebar_settings)
        else -> item.target?.label ?: stringResource(item.action.labelRes)
    }

private fun tabTestTag(item: NavBarItem): String = "e2e-tab-${item.action.storageKey}"

@Composable
fun NetBoxBottomBar(onNavigate: (Route) -> Unit) {
    val viewModel: NavBarViewModel = hiltViewModel()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val currentRoute = LocalCurrentRoute.current
    val slots = items.mapNotNull { item ->
        routeForGesture(item.action, item.target)?.let { route -> item to route }
    }
    if (LocalUseNavigationRail.current) {
        NavigationRail {
            slots.forEach { (item, route) ->
                NavigationRailItem(
                    selected = matchesCurrentRoute(currentRoute, route),
                    onClick = { onNavigate(route) },
                    icon = { Icon(iconForGestureAction(item.action), contentDescription = null) },
                    label = { Text(shortLabelFor(item)) },
                    modifier = Modifier.testTag(tabTestTag(item)),
                )
            }
        }
    } else {
        RoundedNavigationBar {
            slots.forEach { (item, route) ->
                RoundedNavigationBarItem(
                    selected = matchesCurrentRoute(currentRoute, route),
                    onClick = { onNavigate(route) },
                    icon = iconForGestureAction(item.action),
                    label = shortLabelFor(item),
                    modifier = Modifier.testTag(tabTestTag(item)),
                )
            }
        }
    }
}

@Composable
private fun RoundedNavigationBar(content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(NavigationBarDefaults.windowInsets)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
private fun RowScope.RoundedNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val background by
        animateColorAsState(
            if (selected) colors.primary else colors.surfaceContainer,
            label = "navItem",
        )
    val foreground = if (selected) colors.onPrimary else colors.onSurfaceVariant
    Column(
        modifier =
            modifier
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(background)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = foreground)
        Text(
            label,
            color = foreground,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
