package dev.pschmitt.nyetbox.ui.rack

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.pschmitt.nyetbox.ui.theme.OfflineOrange

/** A small picture of a rack face. Decorative: whoever shows it says the same in words. */
@Composable
internal fun RackMiniature(
    blocks: List<RackBlock>,
    usedColor: Color,
    freeColor: Color,
    modifier: Modifier = Modifier,
    highlightDeviceId: Int? = null,
    highlightColor: Color = usedColor,
) {
    Canvas(modifier) {
        val total = blocks.sumOf { it.units }.toFloat()
        if (total <= 0f) return@Canvas
        val perUnit = size.height / total
        // The gap shrinks with the rack so that single units of a tall rack stay visible.
        val gap = (perUnit * 0.35f).coerceAtMost(2.dp.toPx())
        var y = 0f
        blocks.forEach { block ->
            val height = block.units.toFloat() * perUnit
            val highlighted = highlightDeviceId != null && block.deviceId == highlightDeviceId
            val barHeight = (height - gap).coerceAtLeast(1f)
            drawRoundRect(
                color =
                    when {
                        highlighted -> highlightColor
                        block.state == RackBlockState.Offline -> OfflineOrange
                        block.state == RackBlockState.Used -> usedColor
                        else -> freeColor
                    },
                topLeft = Offset(0f, y),
                size = Size(size.width, barHeight),
                cornerRadius = CornerRadius(minOf(4.dp.toPx(), barHeight / 2)),
            )
            y += height
        }
    }
}
