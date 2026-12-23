package dev.pschmitt.nyetbox.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R

/** Bottom list padding so the last row can scroll clear of the floating action button. */
private val FabClearance = 88.dp

/**
 * The body shared by the device and generic object lists: search field, pull-to-refresh, a pullable
 * empty state and a create FAB.
 *
 * The empty state lives inside the [LazyColumn] (as a single item filling the viewport) rather than
 * in a plain `Box`, because pull-to-refresh only reacts to a scrollable child - otherwise the "pull
 * to sync" hint it shows could not actually be pulled.
 */
@Composable
fun <T> SearchableRefreshableList(
    items: List<T>,
    itemKey: (T) -> Any,
    query: String,
    onQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    onRefresh: () -> Unit,
    isRefreshing: Boolean,
    isRefreshingList: Boolean,
    loadingText: String,
    emptyText: String,
    createContentDescription: String,
    onCreateClick: () -> Unit,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    itemContentType: ((T) -> Any?)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    Box(modifier.fillMaxSize()) {
        SuppressiblePullToRefreshBox(
            // Only this list's own refresh: a sync pass already has a global progress indicator.
            isRefreshing = isRefreshingList,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                ModernSearchField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = searchPlaceholder,
                    modifier =
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).then(listModifier),
                    contentPadding =
                        PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = FabClearance,
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (items.isEmpty()) {
                        item(key = "empty-state") {
                            Box(
                                Modifier.fillParentMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    when {
                                        isRefreshing -> loadingText
                                        query.isNotBlank() ->
                                            stringResource(
                                                R.string.common_no_matches_for,
                                                query.trim(),
                                            )
                                        else -> emptyText
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else {
                        items(
                            items = items,
                            key = itemKey,
                            contentType = { item -> itemContentType?.invoke(item) },
                        ) { item ->
                            itemContent(item)
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = onCreateClick,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) {
            Icon(Icons.Default.Add, contentDescription = createContentDescription)
        }
    }
}
