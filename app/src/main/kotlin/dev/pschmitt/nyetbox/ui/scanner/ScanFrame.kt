package dev.pschmitt.nyetbox.ui.scanner

import androidx.compose.ui.geometry.Offset
import kotlin.math.max

/**
 * Maps a point in the analysis image's own pixel space (as ZXing sees it) into the displayed
 * PreviewView's pixel space, replicating PreviewView's default FILL_CENTER scale type: rotate
 * clockwise by the buffer's sensor-to-display rotation, scale up to cover the view while preserving
 * aspect ratio, center-crop the overflow, then mirror horizontally for a front camera's selfie
 * flip.
 */
internal fun mapImagePointToView(
    x: Float,
    y: Float,
    imageWidth: Int,
    imageHeight: Int,
    rotationDegrees: Int,
    viewWidth: Float,
    viewHeight: Float,
    mirror: Boolean,
): Offset {
    val (rx, ry, rotatedWidth, rotatedHeight) =
        when (((rotationDegrees % 360) + 360) % 360) {
            90 -> Quadruple(imageHeight - y, x, imageHeight.toFloat(), imageWidth.toFloat())
            180 ->
                Quadruple(
                    imageWidth - x,
                    imageHeight - y,
                    imageWidth.toFloat(),
                    imageHeight.toFloat(),
                )
            270 -> Quadruple(y, imageWidth - x, imageHeight.toFloat(), imageWidth.toFloat())
            else -> Quadruple(x, y, imageWidth.toFloat(), imageHeight.toFloat())
        }
    val scale = max(viewWidth / rotatedWidth, viewHeight / rotatedHeight)
    val offsetX = (viewWidth - rotatedWidth * scale) / 2f
    val offsetY = (viewHeight - rotatedHeight * scale) / 2f
    val vx = rx * scale + offsetX
    val vy = ry * scale + offsetY
    return Offset(if (mirror) viewWidth - vx else vx, vy)
}

private data class Quadruple(val a: Float, val b: Float, val c: Float, val d: Float)
