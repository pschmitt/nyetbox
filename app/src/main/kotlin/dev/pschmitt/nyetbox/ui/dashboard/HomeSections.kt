package dev.pschmitt.nyetbox.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.BookmarkEntity
import dev.pschmitt.nyetbox.data.db.DashboardStatEntity
import dev.pschmitt.nyetbox.data.db.NewsItemEntity
import dev.pschmitt.nyetbox.data.db.ObjectChangeEntity
import dev.pschmitt.nyetbox.data.db.RecentVisitEntity
import dev.pschmitt.nyetbox.data.schema.NetBoxEndpointCatalog
import dev.pschmitt.nyetbox.ui.common.formatNetBoxDateTime
import dev.pschmitt.nyetbox.ui.common.objectTypeLabel
import dev.pschmitt.nyetbox.ui.common.rememberReorderWiggle
import dev.pschmitt.nyetbox.ui.directory.AppIcons
import dev.pschmitt.nyetbox.ui.rack.RackBlockState
import dev.pschmitt.nyetbox.ui.rack.RackMiniature
import dev.pschmitt.nyetbox.ui.rack.freeUnits
import dev.pschmitt.nyetbox.ui.theme.OfflineOrange
import dev.pschmitt.nyetbox.ui.theme.OnOfflineOrange

/** A section's title row. While organizing, it also holds the section's hide/customize buttons. */
@Composable
internal fun HomeSectionHeading(
    title: String,
    reorderMode: Boolean,
    onLongPress: () -> Unit,
    onHide: () -> Unit,
    onCustomize: (() -> Unit)?,
    modifier: Modifier = Modifier,
    action: (@Composable RowScope.() -> Unit)? = null,
) {
    val wiggle = rememberReorderWiggle(reorderMode)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .graphicsLayer { rotationZ = wiggle }
                .combinedClickable(
                    onClick = {},
                    onLongClickLabel = stringResource(R.string.home_organize),
                    onLongClick = onLongPress,
                ),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (reorderMode) {
            if (onCustomize != null) {
                IconButton(onClick = onCustomize) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = stringResource(R.string.dashboard_customize, title),
                    )
                }
            }
            IconButton(onClick = onHide) {
                Icon(
                    Icons.Default.VisibilityOff,
                    contentDescription = stringResource(R.string.dashboard_hide, title),
                )
            }
        } else {
            action?.invoke(this)
        }
    }
}

/** "All >" next to a section title, or "Show less" once everything is shown in place. */
@Composable
internal fun ShowAllButton(onClick: () -> Unit, expanded: Boolean = false) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(start = 12.dp, end = 4.dp)) {
        Text(stringResource(if (expanded) R.string.dashboard_show_less else R.string.home_show_all))
        Icon(
            if (expanded) Icons.Default.ExpandLess
            else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
        )
    }
}

/** Edits made here that NetBox does not have yet. */
@Composable
internal fun WaitingChangesButton(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.home_waiting_description, count, count)
    Button(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = Modifier.heightIn(min = 44.dp).semantics { contentDescription = description },
    ) {
        Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(pluralStringResource(R.plurals.home_waiting, count, count), maxLines = 1)
    }
}

@Composable
internal fun ChangeRow(
    change: ObjectChangeEntity,
    summary: ChangeLine?,
    count: Int,
    onClick: () -> Unit,
    onDiffClick: () -> Unit,
) {
    HomeListRow(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            Text(
                if (summary is JournalNote)
                    summary.target?.display ?: stringResource(R.string.home_journal_entry)
                else change.objectRepr,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ChangeSentence(change, summary)
            if (count > 1) {
                Text(
                    pluralStringResource(R.plurals.home_change_count, count, count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val fullTime = formatNetBoxDateTime(change.time)
        Text(
            changeTimeLabel(change.time),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(start = 12.dp).semantics { contentDescription = fullTime },
        )
        IconButton(onClick = onDiffClick) {
            Icon(
                Icons.Default.Difference,
                contentDescription = stringResource(R.string.dashboard_view_change_diff),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** "mara changed status ~~Active~~ Offline"; plain words when the change has no summary. */
@Composable
private fun ChangeSentence(change: ObjectChangeEntity, summary: ChangeLine?) {
    val user = change.userDisplay
    val spoken = spokenChange(change, summary)
    val style = MaterialTheme.typography.bodyMedium
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    if (summary !is ChangeSummary) {
        Text(
            spoken,
            style = style,
            color = soft,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
    ) {
        Text(
            stringResource(R.string.home_change_field, user, summary.field),
            style = style,
            color = soft,
        )
        summary.before?.let {
            Text(
                it,
                style = style,
                color = soft,
                textDecoration = TextDecoration.LineThrough,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            summary.after == null -> Unit
            summary.toOffline ->
                Surface(
                    color = OfflineOrange,
                    contentColor = OnOfflineOrange,
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        summary.after,
                        style = style,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            else ->
                Text(
                    summary.after,
                    style = style,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        if (summary.otherFields > 0) {
            Text(
                pluralStringResource(
                    R.plurals.home_change_more,
                    summary.otherFields,
                    summary.otherFields,
                ),
                style = style,
                color = soft,
            )
        }
    }
}

@Composable
private fun spokenChange(change: ObjectChangeEntity, summary: ChangeLine?): String {
    val user = change.userDisplay
    if (summary is JournalNote)
        return stringResource(R.string.home_change_noted, user, summary.text)
    if (summary !is ChangeSummary) {
        return when (change.actionValue) {
            "create" -> stringResource(R.string.home_change_created, user)
            "delete" -> stringResource(R.string.home_change_deleted, user)
            else -> stringResource(R.string.home_change_updated, user)
        }
    }
    val main =
        when {
            summary.after == null ->
                stringResource(R.string.home_change_spoken_cleared, user, summary.field)
            summary.before == null ->
                stringResource(
                    R.string.home_change_spoken_set,
                    user,
                    summary.field,
                    summary.after,
                )
            else ->
                stringResource(
                    R.string.home_change_spoken,
                    user,
                    summary.field,
                    summary.before,
                    summary.after,
                )
        }
    if (summary.otherFields == 0) return main
    return main +
        " " +
        pluralStringResource(R.plurals.home_change_more, summary.otherFields, summary.otherFields)
}

/** The objects opened last, newest first, as one scrolling line. */
@Composable
internal fun RecentVisitChips(
    visits: List<RecentVisitEntity>,
    onClick: (RecentVisitEntity) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        items(visits, key = { "${it.endpointPath}#${it.id}" }) { visit ->
            val type = objectTypeLabel(null, visit.endpointPath, "")
            Surface(
                onClick = { onClick(visit) },
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                ) {
                    Icon(
                        AppIcons.forEndpointPath(visit.endpointPath),
                        contentDescription = type,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        visit.display,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp),
                    )
                }
            }
        }
    }
}

/** Rack cards side by side, as many per row as fit the window at the current font size. */
@Composable
internal fun RackCards(racks: List<HomeRack>, onClick: (HomeRack) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardWidth = 160.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val perRow = (maxWidth / cardWidth).toInt().coerceIn(1, MAX_RACKS_PER_ROW)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            racks.chunked(perRow).forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(IntrinsicSize.Min),
                ) {
                    row.forEach { rack ->
                        RackCard(rack, Modifier.weight(1f).fillMaxHeight()) { onClick(rack) }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val MAX_RACKS_PER_ROW = 4

@Composable
private fun RackCard(rack: HomeRack, modifier: Modifier, onClick: () -> Unit) {
    val content = MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = content,
        modifier = modifier.testTag("e2e-rack-card"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(12.dp).heightIn(min = 76.dp),
        ) {
            if (rack.blocks.isNotEmpty()) {
                RackMiniature(
                    rack.blocks,
                    usedColor = content,
                    freeColor = content.copy(alpha = 0.28f),
                    modifier = Modifier.size(24.dp, 76.dp),
                )
            }
            Column {
                Text(
                    rack.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val free = rack.blocks.freeUnits()
                Text(
                    if (rack.blocks.isEmpty()) stringResource(R.string.home_rack_not_loaded)
                    else pluralStringResource(R.plurals.home_rack_units_free, free, free),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val offline = rack.blocks.count { it.state == RackBlockState.Offline }
                if (offline > 0) {
                    Text(
                        pluralStringResource(R.plurals.home_rack_offline, offline, offline),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

/** The totals, each one a way into its list. */
@Composable
internal fun StatLinks(
    stats: List<DashboardStatEntity>,
    onStatClick: (endpointPath: String, label: String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        stats.forEach { stat ->
            val label = statLabel(stat)
            TextButton(
                onClick = { onStatClick(stat.endpointPath, label) },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(
                    AppIcons.forEndpointPath(stat.endpointPath),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.home_stat, stat.count, label))
            }
        }
    }
}

@Composable
internal fun BookmarkRow(bookmark: BookmarkEntity, modelLabel: String?, onClick: () -> Unit) {
    val path = bookmark.targetEndpointPath
    HomeListRow(onClick = onClick, enabled = path != null && bookmark.targetId != null) {
        RowIcon(path?.let(AppIcons::forEndpointPath) ?: Icons.Default.Bookmark)
        Column(Modifier.weight(1f)) {
            Text(
                bookmark.display,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            path?.let {
                Text(
                    objectTypeLabel(modelLabel, it, stringResource(R.string.common_object)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun NewsRow(item: NewsItemEntity, onClick: () -> Unit) {
    HomeListRow(onClick = onClick) {
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.summary?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.publishedAt > 0) {
                Text(
                    formatNetBoxDateTime(
                        java.time.Instant.ofEpochMilli(item.publishedAt).toString()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = stringResource(R.string.dashboard_open_news_article),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp).size(20.dp),
        )
    }
}

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(end = 14.dp).size(22.dp),
    )
}

/** One row of a home card, separated from the row above it by a hairline. */
@Composable
private fun HomeListRow(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.fillMaxWidth()
                    .clickable(enabled = enabled, onClick = onClick)
                    .heightIn(min = 60.dp)
                    .padding(vertical = 8.dp),
            content = content,
        )
    }
}

/** The surface behind the sections that are lists. */
@Composable
internal fun HomeCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 8.dp),
            content = content,
        )
    }
}

/** The tile label: the catalog's resource for the endpoint, else the legacy cached text. */
@Composable
internal fun statLabel(stat: DashboardStatEntity): String =
    NetBoxEndpointCatalog.forPath(stat.endpointPath)?.let { stringResource(it.labelRes) }
        ?: stat.label
