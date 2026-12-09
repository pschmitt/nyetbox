package dev.pschmitt.nyetbox.ui.generic

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.R
import dev.pschmitt.nyetbox.data.db.RackElevationEntity
import dev.pschmitt.nyetbox.data.repository.RackFace
import dev.pschmitt.nyetbox.ui.common.RemoteThumbnail
import kotlinx.coroutines.delay

@Composable
internal fun RackElevationOverview(
    front: List<RackElevationEntity>,
    rear: List<RackElevationEntity>,
    previews: Map<Int, RackDevicePreview>,
    highlightDeviceId: Int? = null,
    onDeviceClick: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Storage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.generic_rack_elevation),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        if (front.isEmpty() && rear.isEmpty()) {
            Text(
                stringResource(R.string.generic_no_elevation_data_cached_yet),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            RackFaceOverview(RackFace.FRONT, front, previews, highlightDeviceId, onDeviceClick)
            RackFaceOverview(RackFace.REAR, rear, previews, highlightDeviceId, onDeviceClick)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun RackFaceOverview(
    face: RackFace,
    slots: List<RackElevationEntity>,
    previews: Map<Int, RackDevicePreview>,
    highlightDeviceId: Int?,
    onDeviceClick: (Int) -> Unit,
) {
    Column {
        Text(stringResource(face.labelRes), style = MaterialTheme.typography.titleMedium)
        if (slots.isEmpty()) {
            Text(
                stringResource(
                    R.string.generic_no_elevation_cached,
                    stringResource(face.labelRes).lowercase(),
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            return
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Column(Modifier.padding(vertical = 4.dp, horizontal = 6.dp)) {
                mergeRackSlots(slots).forEach { block ->
                    val firstSlot = block.slots.first()
                    val lastSlot = block.slots.last()
                    val deviceId = block.deviceId
                    val highlighted = deviceId != null && deviceId == highlightDeviceId
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    val flashAlpha = remember { Animatable(0f) }
                    LaunchedEffect(highlighted) {
                        if (highlighted) {
                            delay(150) // let the tab switch/recomposition settle first
                            bringIntoViewRequester.bringIntoView()
                            flashAlpha.snapTo(1f)
                            flashAlpha.animateTo(0f, animationSpec = tween(1200))
                        }
                    }
                    val preview = deviceId?.let(previews::get)
                    val imageUrl =
                        if (face == RackFace.FRONT) preview?.frontUrl ?: preview?.rearUrl
                        else preview?.rearUrl ?: preview?.frontUrl
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.height(28.dp * block.slots.size).fillMaxWidth(),
                    ) {
                        Text(
                            if (firstSlot.slotName == lastSlot.slotName) firstSlot.slotName
                            else "${firstSlot.slotName}–${lastSlot.slotName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(72.dp),
                            maxLines = 1,
                        )
                        Surface(
                            color =
                                if (deviceId != null) rackDeviceColor(deviceId)
                                else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(4.dp),
                            modifier =
                                Modifier.weight(1f)
                                    .fillMaxHeight()
                                    .bringIntoViewRequester(bringIntoViewRequester)
                                    .clickable(enabled = deviceId != null) {
                                        deviceId?.let(onDeviceClick)
                                    }
                                    .background(
                                        MaterialTheme.colorScheme.primary.copy(
                                            alpha = flashAlpha.value * 0.35f
                                        ),
                                        RoundedCornerShape(4.dp),
                                    )
                                    .then(
                                        if (highlighted) {
                                            Modifier.border(
                                                width = 3.dp,
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(4.dp),
                                            )
                                        } else Modifier
                                    ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .fillMaxHeight()
                                        .padding(horizontal = 6.dp),
                            ) {
                                if (deviceId != null) {
                                    RemoteThumbnail(
                                        imageUrl = imageUrl,
                                        contentDescription = firstSlot.deviceDisplay,
                                        modifier = Modifier.size(44.dp),
                                        contentScale = ContentScale.Fit,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        firstSlot.deviceDisplay
                                            ?: stringResource(R.string.generic_device, deviceId),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class RackElevationBlock(
    val deviceId: Int?,
    val slots: List<RackElevationEntity>,
)

private fun mergeRackSlots(slots: List<RackElevationEntity>): List<RackElevationBlock> {
    val blocks = mutableListOf<RackElevationBlock>()
    slots.forEach { slot ->
        val current = blocks.lastOrNull()
        if (current != null && current.deviceId == slot.deviceId) {
            blocks[blocks.lastIndex] = current.copy(slots = current.slots + slot)
        } else {
            blocks += RackElevationBlock(slot.deviceId, listOf(slot))
        }
    }
    return blocks
}

@Composable
private fun rackDeviceColor(deviceId: Int): Color {
    val scheme = MaterialTheme.colorScheme
    // Theme-derived palette (so dark mode gets dark blocks): the three accent containers, then
    // softer blends of them with the surface for more distinct neighbours.
    val containers =
        listOf(scheme.primaryContainer, scheme.secondaryContainer, scheme.tertiaryContainer)
    val palette = containers + containers.map { lerp(scheme.surface, it, 0.55f) }
    return palette[Math.floorMod(deviceId, palette.size)]
}
