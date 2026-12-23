package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.repository.parseGlobalSearchQuery
import dev.pschmitt.nyetbox.ui.common.AssetTagBadge
import dev.pschmitt.nyetbox.ui.common.MissingAssetTagBadge
import dev.pschmitt.nyetbox.ui.common.NetBoxBottomBar
import dev.pschmitt.nyetbox.ui.common.NetBoxResponsiveScaffold
import dev.pschmitt.nyetbox.ui.common.RemoteThumbnail
import dev.pschmitt.nyetbox.ui.common.SearchHighlightedText
import dev.pschmitt.nyetbox.ui.common.SearchableRefreshableList
import dev.pschmitt.nyetbox.ui.common.detailAccentFor
import dev.pschmitt.nyetbox.ui.directory.AppIcons
import dev.pschmitt.nyetbox.ui.navigation.Route

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenericListScreen(
    onObjectClick: (Int) -> Unit,
    onCreateClick: () -> Unit,
    onOpenDrawer: () -> Unit,
    onNavigate: (Route) -> Unit,
    viewModel: GenericListViewModel = hiltViewModel(),
) {
    val objects by viewModel.objects.collectAsStateWithLifecycle()
    val objectTypeAccent by viewModel.objectTypeAccent.collectAsStateWithLifecycle()
    val rowIcon = AppIcons.forEndpointPath(viewModel.route.endpointPath)
    val rowColor =
        MaterialTheme.colorScheme.detailAccentFor(viewModel.route.endpointPath, objectTypeAccent)
    val query by viewModel.query.collectAsStateWithLifecycle()
    // Free text + filter *values* only, keys stripped - so typing `status:active` highlights
    // "active" in the row instead of the literal "status:active" (mirrors GlobalSearchScreen).
    val highlightQuery = remember(query) { parseGlobalSearchQuery(query).networkQuery }
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isRefreshingList by viewModel.isRefreshingList.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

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
                        Icon(rowIcon, contentDescription = null, tint = rowColor)
                        Text(viewModel.route.label, modifier = Modifier.padding(start = 8.dp))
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
            items = objects,
            itemKey = { it.id },
            query = query,
            onQueryChange = viewModel::onQueryChange,
            searchPlaceholder =
                stringResource(R.string.generic_search, viewModel.route.label.lowercase()),
            onRefresh = viewModel::refresh,
            isRefreshing = isRefreshing,
            isRefreshingList = isRefreshingList,
            loadingText = stringResource(R.string.dashboard_loading),
            emptyText = stringResource(R.string.generic_nothing_cached_yet_pull_to),
            createContentDescription =
                stringResource(R.string.generic_create, viewModel.route.label),
            onCreateClick = onCreateClick,
            modifier = Modifier.padding(padding),
        ) { obj ->
            ObjectRow(
                row = obj,
                icon = rowIcon,
                iconTint = rowColor,
                highlightQuery = highlightQuery,
                onClick = { onObjectClick(obj.id) },
            )
        }
    }
}

@Composable
private fun ObjectRow(
    row: GenericListRow,
    icon: ImageVector,
    iconTint: androidx.compose.ui.graphics.Color,
    highlightQuery: String,
    onClick: () -> Unit,
) {
    val obj = row.entity
    val assetTag = row.assetTag
    val frontImageUrl = obj.frontImageUrl

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (frontImageUrl.isNullOrBlank()) {
                androidx.compose.material3.Surface(
                    color = iconTint.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
            } else {
                RemoteThumbnail(
                    imageUrl = frontImageUrl,
                    contentDescription = obj.display,
                    modifier = Modifier.size(64.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchHighlightedText(
                        value = obj.display,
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
                obj.secondaryLine?.takeIf(String::isNotBlank)?.let {
                    SearchHighlightedText(
                        value = it,
                        query = highlightQuery,
                        style =
                            MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                        maxLines = 1,
                    )
                }
                if (assetTag.value != null || assetTag.hasField) {
                    Row(Modifier.padding(top = 8.dp)) {
                        if (assetTag.value != null) {
                            AssetTagBadge(assetTag.value, highlightQuery = highlightQuery)
                        } else {
                            MissingAssetTagBadge()
                        }
                    }
                }
            }
        }
    }
}
