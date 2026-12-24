package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlipToBack
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import dev.pschmitt.nyetbox.data.repository.RackFace
import dev.pschmitt.nyetbox.ui.common.RemoteThumbnail
import dev.pschmitt.nyetbox.ui.rack.RackBlock
import dev.pschmitt.nyetbox.ui.rack.RackBlockState
import dev.pschmitt.nyetbox.ui.rack.RackMiniature
import dev.pschmitt.nyetbox.ui.rack.drawnUnits
import dev.pschmitt.nyetbox.ui.rack.freeUnits
import dev.pschmitt.nyetbox.ui.rack.miniatureFraction
import dev.pschmitt.nyetbox.ui.rack.rackBlocks
import dev.pschmitt.nyetbox.ui.rack.unitLabels
import dev.pschmitt.nyetbox.ui.rack.unitName
import dev.pschmitt.nyetbox.ui.theme.OfflineOrange
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val UnitHeight = 48.dp
private val MapWidth = 34.dp
private val MapMaxHeight = 320.dp
private val BlockShape = RoundedCornerShape(14.dp)

/**
 * One face of a rack, drawn to scale with its units. A small map of the whole rack stays in view
 * beside it. [otherRacks] are the racks of the same site to switch to.
 */
@Composable
internal fun RackElevationView(
    front: List<RackElevationEntity>,
    rear: List<RackElevationEntity>,
    devices: Map<Int, RackDevicePreview>,
    offlineDeviceIds: Set<Int>,
    siteName: String?,
    otherRacks: List<RefTarget>,
    isLoading: Boolean,
    highlightDeviceId: Int?,
    onDeviceClick: (Int) -> Unit,
    onRackClick: (Int) -> Unit,
    onAddDevice: (position: Int, face: RackFace) -> Unit,
    showDiagram: Boolean,
    onShowDiagram: (Boolean) -> Unit,
    diagram: @Composable () -> Unit,
) {
    var face by rememberSaveable { mutableStateOf(RackFace.FRONT) }
    LaunchedEffect(highlightDeviceId, front, rear) {
        if (
            highlightDeviceId != null &&
                front.none { it.deviceId == highlightDeviceId } &&
                rear.any { it.deviceId == highlightDeviceId }
        ) {
            face = RackFace.REAR
        }
    }
    val slots = if (face == RackFace.FRONT) front else rear
    val blocks = remember(slots, offlineDeviceIds) { rackBlocks(slots, offlineDeviceIds) }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().testTag("e2e-rack-elevation"),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            // NetBox's drawing shows both sides at once.
            if (!showDiagram) FaceSwitch(face, onFace = { face = it })
            DiagramChip(showDiagram, onShowDiagram)
            if (otherRacks.isNotEmpty()) OtherRacksButton(otherRacks, onRackClick)
        }
        if (blocks.isNotEmpty()) {
            val total = blocks.sumOf { it.units }.toInt()
            val free =
                pluralStringResource(R.plurals.rack_units_free, total, blocks.freeUnits(), total)
            Text(
                if (siteName == null) free
                else stringResource(R.string.rack_site_and_free_units, siteName, free),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showDiagram) {
            diagram()
        } else if (blocks.isEmpty()) {
            Text(
                stringResource(
                    if (isLoading) R.string.dashboard_loading
                    else R.string.generic_no_elevation_data_cached_yet
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            RackDrawing(
                blocks,
                face,
                devices,
                highlightDeviceId,
                onDeviceClick,
                onAddDevice = { onAddDevice(it, face) },
            )
        }
    }
}

@Composable
private fun FaceSwitch(face: RackFace, onFace: (RackFace) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        RackFace.entries.forEachIndexed { index, entry ->
            SegmentedButton(
                selected = entry == face,
                onClick = { onFace(entry) },
                shape = SegmentedButtonDefaults.itemShape(index, RackFace.entries.size),
                icon = {
                    Icon(
                        when {
                            entry == face -> Icons.Default.Check
                            entry == RackFace.FRONT -> Icons.Default.FlipToFront
                            else -> Icons.Default.FlipToBack
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                label = { Text(stringResource(entry.labelRes), maxLines = 1) },
            )
        }
    }
}

@Composable
private fun OtherRacksButton(racks: List<RefTarget>, onRackClick: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Icon(
                Icons.Default.Storage,
                contentDescription = stringResource(R.string.rack_other_racks),
                modifier = Modifier.size(20.dp),
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            racks.forEach { rack ->
                DropdownMenuItem(
                    text = { Text(rack.display) },
                    leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onRackClick(rack.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun RackDrawing(
    blocks: List<RackBlock>,
    face: RackFace,
    devices: Map<Int, RackDevicePreview>,
    highlightDeviceId: Int?,
    onDeviceClick: (Int) -> Unit,
    onAddDevice: (position: Int) -> Unit,
) {
    val density = LocalDensity.current
    // Two lines of text have to fit into one unit at every font size.
    val unitHeight = UnitHeight * density.fontScale.coerceAtLeast(1f)
    val drawnUnits = blocks.sumOf { it.drawnUnits }
    val height = unitHeight * drawnUnits.toFloat()
    val mapHeight = minOf(MapMaxHeight, height)
    var visibleTop by remember { mutableFloatStateOf(0f) }
    var visibleBottom by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier.fillMaxWidth().onGloballyPositioned { coordinates ->
            val top = coordinates.positionInWindow().y
            val visible = coordinates.boundsInWindow()
            visibleTop = visible.top - top
            visibleBottom = visible.bottom - top
        }
    ) {
        Column(Modifier.weight(1f)) {
            blocks.forEach { block ->
                RackBlockRow(
                    block,
                    unitHeight,
                    face,
                    block.deviceId?.let(devices::get),
                    highlighted = block.deviceId != null && block.deviceId == highlightDeviceId,
                    onDeviceClick,
                    onAddDevice,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        val frameColor = MaterialTheme.colorScheme.primary
        Box(
            Modifier.keepInView()
                .size(MapWidth, mapHeight)
                .background(
                    MaterialTheme.colorScheme.surfaceContainerHigh,
                    RoundedCornerShape(8.dp),
                )
                .drawWithContent {
                    drawContent()
                    val unitPx = unitHeight.toPx()
                    val top = blocks.miniatureFraction((visibleTop / unitPx).toDouble())
                    val bottom = blocks.miniatureFraction((visibleBottom / unitPx).toDouble())
                    if (bottom > top) {
                        drawRoundRect(
                            frameColor,
                            topLeft = Offset(0f, top * size.height),
                            size = Size(size.width, (bottom - top) * size.height),
                            cornerRadius = CornerRadius(8.dp.toPx()),
                            style = Stroke(2.dp.toPx()),
                        )
                    }
                }
                .clearAndSetSemantics {}
        ) {
            RackMiniature(
                blocks,
                usedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                freeColor = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                highlightDeviceId = highlightDeviceId,
                highlightColor = frameColor,
            )
        }
    }
}

/** Slides down inside its parent while that scrolls, like a sticky header. */
private fun Modifier.keepInView(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0))
    layout(placeable.width, placeable.height) {
        // Read while placing: this runs again whenever a parent moves, in the same frame.
        val self = coordinates
        val parent = self?.parentLayoutCoordinates
        val shift =
            if (self == null || parent == null || !parent.isAttached) 0f
            else {
                val hidden = parent.boundsInWindow().top - parent.positionInWindow().y
                hidden.coerceIn(
                    0f,
                    (parent.size.height - placeable.height).coerceAtLeast(0).toFloat(),
                )
            }
        placeable.place(0, shift.roundToInt())
    }
}

@Composable
private fun RackBlockRow(
    block: RackBlock,
    unitHeight: Dp,
    face: RackFace,
    device: RackDevicePreview?,
    highlighted: Boolean,
    onDeviceClick: (Int) -> Unit,
    onAddDevice: (position: Int) -> Unit,
) {
    val height = unitHeight * block.drawnUnits.toFloat()
    Row(Modifier.fillMaxWidth().height(height)) {
        Box(Modifier.width(32.dp).height(height).clearAndSetSemantics {}) {
            val labels = block.unitLabels()
            labels.forEachIndexed { index, unit ->
                val shortened = block.drawnUnits < block.units
                val top =
                    if (shortened && index == labels.lastIndex) height - unitHeight
                    else unitHeight * index
                Box(
                    Modifier.offset(y = top).width(24.dp).height(minOf(unitHeight, height)),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text(
                        unit.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Box(Modifier.weight(1f).height(height).padding(vertical = 2.dp)) {
            if (block.state == RackBlockState.Free) FreeBlock(block, onAddDevice)
            else DeviceBlock(block, unitHeight, face, device, highlighted, onDeviceClick)
        }
    }
}

@Composable
private fun FreeBlock(block: RackBlock, onAddDevice: (position: Int) -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    val position = ceil(block.bottomPosition).toInt()
    // A left-over half unit is too small for a device.
    val usable = block.units >= 1.0
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier.fillMaxSize()
                .clip(BlockShape)
                .drawBehind {
                    drawRoundRect(
                        outline,
                        topLeft = Offset(1f, 1f),
                        size = Size(size.width - 2f, size.height - 2f),
                        cornerRadius = CornerRadius(14.dp.toPx()),
                        style =
                            Stroke(
                                1.dp.toPx(),
                                pathEffect =
                                    PathEffect.dashPathEffect(
                                        floatArrayOf(4.dp.toPx(), 3.dp.toPx())
                                    ),
                            ),
                    )
                }
                .clickable(
                    enabled = usable,
                    onClickLabel = stringResource(R.string.rack_add_device),
                ) {
                    onAddDevice(position)
                }
                .padding(horizontal = 12.dp),
    ) {
        Text(
            if (block.units <= 1.0) stringResource(R.string.rack_slot_free, block.unitName())
            else
                stringResource(
                    R.string.rack_slots_free,
                    "U${block.unitLabels().first()}",
                    "U${block.unitLabels().last()}",
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (usable) {
            Icon(
                Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun DeviceBlock(
    block: RackBlock,
    unitHeight: Dp,
    face: RackFace,
    device: RackDevicePreview?,
    highlighted: Boolean,
    onDeviceClick: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val offline = block.state == RackBlockState.Offline
    val container =
        if (offline) OfflineOrange.copy(alpha = 0.28f).compositeOver(scheme.surface)
        else scheme.secondaryContainer
    val content = if (offline) scheme.onSurface else scheme.onSecondaryContainer
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val flashAlpha = remember { Animatable(0f) }
    val area =
        with(LocalDensity.current) {
            val height = (unitHeight * block.drawnUnits.toFloat()).toPx()
            Rect(0f, -unitHeight.toPx(), 1f, height + 88.dp.toPx())
        }
    LaunchedEffect(highlighted) {
        if (highlighted) {
            delay(150) // let the tab switch/recomposition settle first
            // With its neighbours, and clear of the button at the bottom.
            bringIntoViewRequester.bringIntoView(area)
            flashAlpha.snapTo(1f)
            flashAlpha.animateTo(0f, animationSpec = tween(1200))
        }
    }
    val units = block.unitLabels()
    val place =
        when (units.size) {
            0 -> block.topSlot
            1 -> stringResource(R.string.rack_unit, units.first())
            else -> stringResource(R.string.rack_units, units.last(), units.first())
        }
    val details =
        listOfNotNull(
                device?.model,
                block.units
                    .toInt()
                    .takeIf { it > 1 }
                    ?.let { pluralStringResource(R.plurals.rack_unit_count, it, it) },
                stringResource(R.string.rack_marked_offline).takeIf { offline },
            )
            .joinToString(", ")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.fillMaxSize()
                .bringIntoViewRequester(bringIntoViewRequester)
                .clip(BlockShape)
                .background(container)
                .drawBehind { drawRect(scheme.primary.copy(alpha = flashAlpha.value * 0.35f)) }
                .then(
                    if (highlighted) Modifier.border(3.dp, scheme.primary, BlockShape) else Modifier
                )
                .clickable(enabled = block.deviceId != null) {
                    block.deviceId?.let(onDeviceClick)
                }
                .semantics(mergeDescendants = true) { stateDescription = place }
                .padding(horizontal = 12.dp),
    ) {
        Box(
            Modifier.size(6.dp, 20.dp)
                .background(if (offline) OfflineOrange else scheme.primary, CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                block.name
                    ?: block.deviceId?.let { stringResource(R.string.generic_device, it) }
                    ?: stringResource(R.string.rack_slot_in_use),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = content,
                maxLines = if (block.drawnUnits >= 2) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = content,
                    maxLines = if (block.drawnUnits >= 2) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val imageUrl =
            if (face == RackFace.FRONT) device?.frontUrl ?: device?.rearUrl
            else device?.rearUrl ?: device?.frontUrl
        if (imageUrl != null) {
            Spacer(Modifier.width(8.dp))
            RemoteThumbnail(
                imageUrl = imageUrl,
                contentDescription = null,
                modifier = Modifier.size(72.dp, unitHeight - 12.dp),
                contentScale = ContentScale.Fit,
            )
        }
    }
}
