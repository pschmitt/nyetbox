package dev.pschmitt.nyetbox.ui.topology

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Colors of the edges-and-boxes layer (edge colors come with the render data). */
internal class TopologyPalette(val fill: Color, val border: Color, val focusedBorder: Color)

/** Undragged world-space edge endpoints: sx, sy, tx, ty per edge. */
internal fun topologyEdgeEnds(renderData: TopologyRenderData): FloatArray {
    val ends = FloatArray(renderData.edges.size * 4)
    renderData.edges.forEachIndexed { index, edge ->
        val source = renderData.nodes[edge.sourceIndex].node
        val target = renderData.nodes[edge.targetIndex].node
        ends[index * 4] = source.x + source.width / 2f
        ends[index * 4 + 1] = source.y + source.height / 2f
        ends[index * 4 + 2] = target.x + target.width / 2f
        ends[index * 4 + 3] = target.y + target.height / 2f
    }
    return ends
}

/**
 * Draws the edges and node boxes in world space, for a canvas whose transform maps world units to
 * pixels at [scale] (NBC-494, NBC-499). This is the one definition of how the graph looks: the
 * recorded layer ([recordTopologyLayer]) and the direct per-frame draw ([drawTopologyDirect], the
 * pre-NBC-494 path the instrumented test compares against) both call it, so stroke widths and
 * corner radii are compensated by [scale] identically.
 */
internal fun DrawScope.drawTopologyEdgesAndBoxes(
    renderData: TopologyRenderData,
    edgeEnds: FloatArray,
    dragOffsets: Map<String, Offset>,
    palette: TopologyPalette,
    focusedNodeId: String?,
    scale: Float,
) {
    val safeScale = scale.coerceAtLeast(0.0001f)
    val corner = 8f * scale.coerceAtLeast(0.5f) / safeScale
    val noDrags = dragOffsets.isEmpty()
    val edgeStroke = max(1.5f, 2.5f * scale) / safeScale
    renderData.edges.forEachIndexed { index, edge ->
        var start = Offset(edgeEnds[index * 4], edgeEnds[index * 4 + 1])
        var end = Offset(edgeEnds[index * 4 + 2], edgeEnds[index * 4 + 3])
        if (!noDrags) {
            dragOffsets[renderData.nodes[edge.sourceIndex].node.id]?.let { start += it }
            dragOffsets[renderData.nodes[edge.targetIndex].node.id]?.let { end += it }
        }
        drawLine(color = edge.color, start = start, end = end, strokeWidth = edgeStroke)
    }
    val boxStroke = max(1f, 1.5f * scale) / safeScale
    renderData.nodes.forEach { renderNode ->
        val node = renderNode.node
        val offset = if (noDrags) null else dragOffsets[node.id]
        val topLeft = Offset(node.x + (offset?.x ?: 0f), node.y + (offset?.y ?: 0f))
        val nodeSize = Size(node.width, node.height)
        drawRoundRect(
            color = palette.fill,
            topLeft = topLeft,
            size = nodeSize,
            cornerRadius = CornerRadius(corner),
        )
        drawRoundRect(
            color = if (node.id == focusedNodeId) palette.focusedBorder else palette.border,
            topLeft = topLeft,
            size = nodeSize,
            cornerRadius = CornerRadius(corner),
            style = Stroke(width = boxStroke),
        )
    }
}

/** Where a recorded layer sits (pan-zero screen space) and the zoom it was recorded at. */
internal class TopologyLayerRecording(val left: Float, val top: Float, val recordedZoom: Float)

/**
 * Records the edges and boxes into [layer] (called from `drawWithCache`, hence no `DrawScope`) in
 * "pan-zero" screen space at `fitScale * recordedZoom` (NBC-494). Returns where the layer sits, or
 * `null` when there is nothing to record.
 */
internal fun recordTopologyLayer(
    density: Density,
    layoutDirection: LayoutDirection,
    size: Size,
    layer: GraphicsLayer,
    renderData: TopologyRenderData,
    edgeEnds: FloatArray,
    dragOffsets: Map<String, Offset>,
    palette: TopologyPalette,
    focusedNodeId: String?,
    fitScale: Float,
    recordedZoom: Float,
): TopologyLayerRecording? {
    if (size.width <= 0f || size.height <= 0f || renderData.nodes.isEmpty()) return null
    val graphCenter = renderData.bounds.center
    val screenOrigin = Offset(size.width / 2f, size.height / 2f)
    val recordScale = fitScale * recordedZoom
    // World bounds of the boxes as drawn now (drag offsets included).
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    renderData.nodes.forEach { renderNode ->
        val node = renderNode.node
        val offset = dragOffsets[node.id] ?: Offset.Zero
        minX = min(minX, node.x + offset.x)
        minY = min(minY, node.y + offset.y)
        maxX = max(maxX, node.x + node.width + offset.x)
        maxY = max(maxY, node.y + node.height + offset.y)
    }
    val pad = TOPOLOGY_LAYER_PADDING
    val layerLeft = screenOrigin.x + (minX - graphCenter.x) * recordScale - pad
    val layerTop = screenOrigin.y + (minY - graphCenter.y) * recordScale - pad
    val layerWidth = ceil((maxX - minX) * recordScale + 2f * pad).toInt().coerceAtLeast(1)
    val layerHeight = ceil((maxY - minY) * recordScale + 2f * pad).toInt().coerceAtLeast(1)
    layer.record(
        density = density,
        layoutDirection = layoutDirection,
        size = IntSize(layerWidth, layerHeight),
    ) {
        withTransform({
            translate(screenOrigin.x - layerLeft, screenOrigin.y - layerTop)
            scale(recordScale, recordScale, pivot = Offset.Zero)
            translate(-graphCenter.x, -graphCenter.y)
        }) {
            drawTopologyEdgesAndBoxes(
                renderData,
                edgeEnds,
                dragOffsets,
                palette,
                focusedNodeId,
                recordScale,
            )
        }
    }
    return TopologyLayerRecording(layerLeft, layerTop, recordedZoom)
}

/** Replays a recorded layer for the live [zoom] and [pan]: a translate plus a ratio scale. */
internal fun DrawScope.replayTopologyLayer(
    layer: GraphicsLayer,
    recording: TopologyLayerRecording,
    zoom: Float,
    pan: Offset,
) {
    val screenOrigin = Offset(size.width / 2f, size.height / 2f)
    val screenCenter = screenOrigin + pan
    val ratio = zoom / recording.recordedZoom
    withTransform({
        translate(screenCenter.x, screenCenter.y)
        scale(ratio, ratio, pivot = Offset.Zero)
        translate(recording.left - screenOrigin.x, recording.top - screenOrigin.y)
    }) {
        drawLayer(layer)
    }
}

/**
 * The per-frame draw of the edges and boxes as it worked before NBC-494 (no recording): the same
 * [drawTopologyEdgesAndBoxes] under a world transform for [zoom] and [pan]. Not used by the screen
 * any more; it is the reference the instrumented test compares the layer replay against.
 */
internal fun DrawScope.drawTopologyDirect(
    renderData: TopologyRenderData,
    edgeEnds: FloatArray,
    dragOffsets: Map<String, Offset>,
    palette: TopologyPalette,
    focusedNodeId: String?,
    fitScale: Float,
    zoom: Float,
    pan: Offset,
) {
    val graphCenter = renderData.bounds.center
    val screenCenter = Offset(size.width / 2f, size.height / 2f) + pan
    val totalScale = fitScale * zoom
    withTransform({
        translate(screenCenter.x, screenCenter.y)
        scale(totalScale, totalScale, pivot = Offset.Zero)
        translate(-graphCenter.x, -graphCenter.y)
    }) {
        drawTopologyEdgesAndBoxes(
            renderData,
            edgeEnds,
            dragOffsets,
            palette,
            focusedNodeId,
            totalScale,
        )
    }
}
