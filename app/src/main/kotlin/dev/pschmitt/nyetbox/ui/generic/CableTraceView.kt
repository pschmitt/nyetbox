package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.ui.theme.OfflineOrange

/** Where a device on the way is, from the cached device list. */
data class TraceDevicePlace(
    val rackId: Int?,
    val rackName: String?,
    val position: String?,
    val siteName: String?,
    val isOffline: Boolean,
)

private val DotSize = 18.dp

/** The way of a cable from one end to the other, device by device. */
@Composable
internal fun CableTraceView(
    segments: List<CableTraceSegment>,
    places: Map<Int, TraceDevicePlace>,
    facts: Map<Int, CableFacts>,
    onNavigate: (endpointPath: String, id: Int) -> Unit,
    onOpenRack: (rackId: Int, deviceId: Int) -> Unit,
) {
    val steps = remember(segments) { cableTraceSteps(segments) }
    Column(Modifier.fillMaxWidth().testTag("e2e-cable-trace")) {
        steps.forEachIndexed { index, step ->
            TraceRow(
                isStop = step !is CableTraceStep.Link,
                isFirst = index == 0,
                isLast = index == steps.lastIndex,
            ) {
                when (step) {
                    is CableTraceStep.Hop -> TraceHop(step, places, onNavigate, onOpenRack)
                    is CableTraceStep.Link -> TraceLink(step.cable, facts, onNavigate)
                    CableTraceStep.OpenEnd ->
                        Text(
                            stringResource(R.string.generic_not_connected_further),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                }
            }
        }
    }
}

/** With more stops than this the far end may be below the visible part. */
private const val STOPS_ON_ONE_SCREEN = 3

/** The two ends of a long way; a short one shows them anyway. */
internal fun traceTitle(steps: List<CableTraceStep>): Pair<String, String>? {
    val hops = steps.filterIsInstance<CableTraceStep.Hop>()
    if (hops.size <= STOPS_ON_ONE_SCREEN) return null
    fun name(hop: CableTraceStep.Hop) =
        hop.nodes.first().let { it.deviceTarget?.display ?: it.portLabel }
    return name(hops.first()) to name(hops.last())
}

@Composable
internal fun CableTraceHeader(
    segments: List<CableTraceSegment>,
    showDiagram: Boolean,
    onShowDiagram: (Boolean) -> Unit,
) {
    val ends = remember(segments) { traceTitle(cableTraceSteps(segments)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            ends?.let { (from, to) -> stringResource(R.string.trace_from_to, from, to) }.orEmpty(),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        DiagramChip(showDiagram, onShowDiagram)
    }
}

/** Draws the line on the left, with a ring where the way stops. */
@Composable
private fun TraceRow(
    isStop: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    content: @Composable () -> Unit,
) {
    val line = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = DotSize.toPx() / 2
            val dot = 16.dp.toPx()
            drawLine(
                line,
                Offset(x, if (isFirst) dot else 0f),
                Offset(x, if (isLast) dot else size.height),
                strokeWidth = 4.dp.toPx(),
            )
        }
    ) {
        Box(Modifier.padding(top = 7.dp).size(DotSize)) {
            if (isStop) {
                Box(
                    Modifier.size(DotSize)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .border(4.dp, line, CircleShape)
                )
            }
        }
        Spacer(Modifier.width(18.dp))
        Box(Modifier.weight(1f).padding(bottom = 4.dp, top = 2.dp)) { content() }
    }
}

@Composable
private fun TraceHop(
    hop: CableTraceStep.Hop,
    places: Map<Int, TraceDevicePlace>,
    onNavigate: (String, Int) -> Unit,
    onOpenRack: (rackId: Int, deviceId: Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        hop.nodes
            .groupBy { it.deviceTarget }
            .forEach { (device, nodes) ->
                Column {
                    if (device != null) {
                        Text(
                            device.display,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            modifier =
                                // The rounded touch area is larger than the text, or it would cut
                                // off the corners of its first and last letter.
                                Modifier.offset(x = (-8).dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { onNavigate(device.endpointPath, device.id) }
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                        places[device.id]?.let { place ->
                            TracePlace(
                                place,
                                onOpenRack = place.rackId?.let { { onOpenRack(it, device.id) } },
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        nodes.forEach { node ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier =
                                    Modifier.heightIn(min = 40.dp).clip(CircleShape).clickable {
                                        onNavigate(node.target.endpointPath, node.target.id)
                                    },
                            ) {
                                Text(
                                    node.portLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier =
                                        Modifier.background(
                                                MaterialTheme.colorScheme.secondaryContainer,
                                                CircleShape,
                                            )
                                            .padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun TracePlace(place: TraceDevicePlace, onOpenRack: (() -> Unit)?) {
    val where =
        when {
            place.rackName == null -> place.siteName
            place.position == null -> place.rackName
            else -> stringResource(R.string.device_place_in_rack, place.rackName, place.position)
        }
    val color =
        if (onOpenRack == null) MaterialTheme.colorScheme.onSurfaceVariant
        else MaterialTheme.colorScheme.primary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.offset(x = (-8).dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    enabled = onOpenRack != null,
                    onClickLabel = stringResource(R.string.trace_show_in_rack),
                ) {
                    onOpenRack?.invoke()
                }
                .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (onOpenRack != null) {
            Icon(
                Icons.Default.Storage,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        if (place.isOffline) {
            Box(Modifier.size(10.dp).background(OfflineOrange, CircleShape))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            listOfNotNull(
                    where,
                    stringResource(R.string.rack_marked_offline).takeIf { place.isOffline },
                )
                .joinToString(", "),
            style = MaterialTheme.typography.bodyMedium,
            color = color,
        )
    }
}

@Composable
private fun TraceLink(
    cable: CableTraceCableInfo?,
    facts: Map<Int, CableFacts>,
    onNavigate: (String, Int) -> Unit,
) {
    if (cable == null) {
        Text(
            stringResource(R.string.generic_no_cable),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val target = cable.target
    val known = target?.let { facts[it.id] }
    val text =
        listOfNotNull(
                known?.type,
                known?.length,
                known?.label?.let { stringResource(R.string.trace_cable_label, it) },
            )
            .ifEmpty { listOf(cable.label) }
            .joinToString(", ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.heightIn(min = 40.dp).clip(MaterialTheme.shapes.small).clickable(
                enabled = target != null
            ) {
                target?.let { onNavigate(it.endpointPath, it.id) }
            },
    ) {
        (known?.color ?: cable.color)
            ?.let { hex -> runCatching { Color("#$hex".toColorInt()) }.getOrNull() }
            ?.let { swatch ->
                Box(
                    Modifier.size(14.dp)
                        .background(swatch, CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
            }
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun CableTraceActions(onPrintLabels: (() -> Unit)?, onReportFault: () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        if (onPrintLabels != null) {
            Button(onClick = onPrintLabels) {
                Icon(Icons.Default.Print, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.trace_print_two_labels))
            }
        }
        OutlinedButton(onClick = onReportFault) {
            Icon(Icons.Default.ReportProblem, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.trace_report_fault))
        }
    }
}
