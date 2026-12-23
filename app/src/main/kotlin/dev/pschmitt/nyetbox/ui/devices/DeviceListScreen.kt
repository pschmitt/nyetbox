package dev.pschmitt.nyetbox.ui.devices

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.DeviceEntity
import dev.pschmitt.nyetbox.data.repository.parseGlobalSearchQuery
import dev.pschmitt.nyetbox.ui.common.AssetTagBadge
import dev.pschmitt.nyetbox.ui.common.MissingAssetTagBadge
import dev.pschmitt.nyetbox.ui.common.NetBoxBottomBar
import dev.pschmitt.nyetbox.ui.common.NetBoxResponsiveScaffold
import dev.pschmitt.nyetbox.ui.common.RemoteThumbnail
import dev.pschmitt.nyetbox.ui.common.SearchHighlightedText
import dev.pschmitt.nyetbox.ui.common.SearchableRefreshableList
import dev.pschmitt.nyetbox.ui.common.StatusChip
import dev.pschmitt.nyetbox.ui.common.detailAccentFor
import dev.pschmitt.nyetbox.ui.directory.AppIcons
import dev.pschmitt.nyetbox.ui.navigation.Route

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListScreen(
    onDeviceClick: (Int) -> Unit,
    onCreateClick: () -> Unit,
    onOpenDrawer: () -> Unit,
    onNavigate: (Route) -> Unit,
    viewModel: DeviceListViewModel = hiltViewModel(),
) {
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val deviceTypeImages by viewModel.deviceTypeImages.collectAsStateWithLifecycle()
    val objectTypeAccent by viewModel.objectTypeAccent.collectAsStateWithLifecycle()
    val rowColor = MaterialTheme.colorScheme.detailAccentFor("api/dcim/devices/", objectTypeAccent)
    val query by viewModel.query.collectAsStateWithLifecycle()
    // Free text + filter *values* only, keys stripped - so typing `status:active` highlights
    // "active" in the row instead of the literal "status:active" (mirrors GlobalSearchScreen).
    val highlightQuery = remember(query) { parseGlobalSearchQuery(query).networkQuery }
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isRefreshingList by viewModel.isRefreshingList.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    LaunchedEffect(errorMessage) {
        errorMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.errorShown()
        }
    }

    NetBoxResponsiveScaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            AppIcons.forEndpointPath("api/dcim/devices/"),
                            contentDescription = null,
                            tint = rowColor,
                        )
                        Text(
                            stringResource(R.string.device_list_devices),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(
                            Icons.Default.Menu,
                            contentDescription = stringResource(R.string.dashboard_open_navigation),
                        )
                    }
                },
            )
        },
        bottomBar = { NetBoxBottomBar(onNavigate = onNavigate) },
    ) { padding ->
        SearchableRefreshableList(
            items = devices,
            itemKey = { it.id },
            query = query,
            onQueryChange = viewModel::onQueryChange,
            searchPlaceholder = stringResource(R.string.device_list_search_devices),
            onRefresh = viewModel::refresh,
            isRefreshing = isRefreshing,
            isRefreshingList = isRefreshingList,
            loadingText = stringResource(R.string.device_list_loading_devices),
            emptyText = stringResource(R.string.device_list_no_devices_cached_yet_pull),
            createContentDescription = stringResource(R.string.device_list_create_device),
            onCreateClick = onCreateClick,
            modifier = Modifier.padding(padding),
            listModifier = Modifier.testTag("e2e-device-list"),
            listState = listState,
            itemContentType = { "device-row" },
        ) { device ->
            DeviceRow(
                device = device,
                frontImageUrl = deviceTypeImages[device.deviceTypeId],
                fallbackTint = rowColor,
                highlightQuery = highlightQuery,
                onClick = { onDeviceClick(device.id) },
            )
        }
    }
}

@Composable
private fun DeviceRow(
    device: DeviceEntity,
    frontImageUrl: String?,
    fallbackTint: androidx.compose.ui.graphics.Color,
    highlightQuery: String,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("e2e-device-list-row"),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteThumbnail(
                imageUrl = frontImageUrl,
                contentDescription = device.deviceTypeModel,
                modifier = Modifier.size(64.dp),
                fallbackTint = fallbackTint,
                contentScale = ContentScale.Fit,
            )
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchHighlightedText(
                        value = device.name,
                        query = highlightQuery,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp).size(20.dp),
                    )
                }
                val subtitle =
                    listOfNotNull(device.siteName, device.deviceTypeModel).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    SearchHighlightedText(
                        value = subtitle,
                        query = highlightQuery,
                        style =
                            MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    device.assetTag?.takeIf(String::isNotBlank)?.let {
                        AssetTagBadge(it, highlightQuery = highlightQuery)
                    } ?: MissingAssetTagBadge()
                    StatusChip(
                        label = device.statusLabel,
                        value = device.statusValue,
                        highlightQuery = highlightQuery,
                    )
                }
            }
        }
    }
}
