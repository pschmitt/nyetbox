package dev.pschmitt.nyetbox.ui.dashboard

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The scrolling part of the home page: [notices] (sync problems, offline, conflicts) above
 * [sections].
 *
 * All notices share one list item that is always there. A lazy list keeps the item at its top in
 * place, so a notice inserted as an item of its own above the first section ends up scrolled out of
 * sight, and stays there when the page is opened again. The minimum height keeps the item the first
 * visible one while there is nothing to say.
 */
@Composable
internal fun HomeList(
    state: LazyListState,
    modifier: Modifier = Modifier,
    notices: @Composable ColumnScope.() -> Unit,
    sections: LazyListScope.() -> Unit,
) {
    LazyColumn(
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        item(key = "home-notices") {
            Column(Modifier.fillMaxWidth().heightIn(min = 1.dp), content = notices)
        }
        sections()
    }
}
