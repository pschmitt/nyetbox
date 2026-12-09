package dev.pschmitt.nyetbox.ui.topology

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.pschmitt.nyetbox.data.topology.TopologyEdge
import dev.pschmitt.nyetbox.data.topology.TopologyGraph
import dev.pschmitt.nyetbox.data.topology.TopologyNode
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NBC-494's "visuals unchanged at rest" claim (NBC-499): the edges and node boxes recorded into a
 * `GraphicsLayer` and replayed at ratio 1 must look like the same graph drawn directly into the
 * canvas, which is how it was drawn every frame before NBC-494. Both go through the production
 * functions in `TopologyGraphDrawing.kt` ([recordTopologyLayer] / [replayTopologyLayer] vs
 * [drawTopologyDirect]); only the way the pixels reach the canvas differs.
 *
 * Pixel equality is exact ([TOLERANCE] = 0) unless a run on the CI emulator shows antialiasing
 * differences; any tolerance added there is documented next to the constant and in TODO.md.
 */
@RunWith(AndroidJUnit4::class)
class TopologyLayerReplayTest {
    @get:Rule val composeRule = createComposeRule()

    private val graph =
        TopologyGraph(
            nodes =
                listOf(
                    TopologyNode("a", "core-sw-1", 0f, 0f, 120f, 48f),
                    TopologyNode("b", "rack-sw-2", 260f, 20f, 120f, 48f),
                    TopologyNode("c", "srv-01", 40f, 180f, 120f, 48f),
                    TopologyNode("d", "srv-02", 300f, 200f, 120f, 48f),
                ),
            edges =
                listOf(
                    TopologyEdge("a", "b", "#2E7D32"),
                    TopologyEdge("a", "c", "#C62828"),
                    TopologyEdge("b", "d", "#1565C0"),
                    TopologyEdge("c", "d", "not-a-color"),
                ),
        )
    private val fallbackEdgeColor = Color(0xFF777777)
    private val palette =
        TopologyPalette(
            fill = Color(0xFFE6E0F0),
            border = Color(0xFF6750A4),
            focusedBorder = Color(0xFF7D5260),
        )
    private val background = Color.White
    private val focusedNodeId = "b"

    private enum class Mode {
        /** Recorded layer replayed under the pan. */
        REPLAY,
        /** The pre-NBC-494 draw, straight into the canvas. */
        DIRECT,
    }

    private fun Modifier.topologyPass(mode: Mode, zoom: Float, pan: Offset): Modifier =
        drawWithCache {
            val renderData = buildTopologyRenderData(graph, fallbackEdgeColor)
            val edgeEnds = topologyEdgeEnds(renderData)
            val fitScale =
                topologyFitScale(
                    renderData.bounds,
                    (size.width - 32f).coerceAtLeast(1f),
                    (size.height - 32f).coerceAtLeast(1f),
                )
            val layer = obtainGraphicsLayer()
            val recording =
                if (mode == Mode.REPLAY) {
                    recordTopologyLayer(
                        density = this,
                        layoutDirection = layoutDirection,
                        size = size,
                        layer = layer,
                        renderData = renderData,
                        edgeEnds = edgeEnds,
                        dragOffsets = emptyMap(),
                        palette = palette,
                        focusedNodeId = focusedNodeId,
                        fitScale = fitScale,
                        // At rest the layer is recorded at the live zoom, so the replay ratio is 1.
                        recordedZoom = zoom,
                    )
                } else {
                    null
                }
            onDrawBehind {
                drawRect(background)
                if (mode == Mode.REPLAY) {
                    replayTopologyLayer(layer, checkNotNull(recording), zoom, pan)
                } else {
                    drawDirect(renderData, edgeEnds, fitScale, zoom, pan)
                }
            }
        }

    private fun DrawScope.drawDirect(
        renderData: TopologyRenderData,
        edgeEnds: FloatArray,
        fitScale: Float,
        zoom: Float,
        pan: Offset,
    ) =
        drawTopologyDirect(
            renderData = renderData,
            edgeEnds = edgeEnds,
            dragOffsets = emptyMap(),
            palette = palette,
            focusedNodeId = focusedNodeId,
            fitScale = fitScale,
            zoom = zoom,
            pan = pan,
        )

    /** Renders the four variants (same size each) and returns them by tag. */
    private fun render(zoom: Float, pan: Offset): Map<String, ImageBitmap> {
        composeRule.setContent {
            Column {
                Row {
                    Variant("replay-rest", Mode.REPLAY, zoom, Offset.Zero)
                    Variant("direct-rest", Mode.DIRECT, zoom, Offset.Zero)
                }
                Row {
                    Variant("replay-pan", Mode.REPLAY, zoom, pan)
                    Variant("direct-pan", Mode.DIRECT, zoom, pan)
                }
            }
        }
        composeRule.waitForIdle()
        return listOf("replay-rest", "direct-rest", "replay-pan", "direct-pan").associateWith {
            composeRule.onNodeWithTag(it).captureToImage()
        }
    }

    @androidx.compose.runtime.Composable
    private fun Variant(tag: String, mode: Mode, zoom: Float, pan: Offset) {
        androidx.compose.foundation.layout.Box(
            Modifier.size(BOX_WIDTH_DP.dp, BOX_HEIGHT_DP.dp)
                .testTag(tag)
                .clipToBounds()
                .topologyPass(mode, zoom, pan)
        )
    }

    private class Pixels(bitmap: ImageBitmap) {
        val width = bitmap.width
        val height = bitmap.height
        val argb = IntArray(width * height).also { bitmap.readPixels(it) }

        operator fun get(x: Int, y: Int) = argb[y * width + x]
    }

    /** Largest per-channel difference of the compared pixels, and how many pixels differ at all. */
    private data class Diff(val maxChannel: Int, val differing: Int, val compared: Int)

    private fun diff(
        a: Pixels,
        b: Pixels,
        xRange: IntRange = 0 until a.width,
        yRange: IntRange = 0 until a.height,
        offsetX: Int = 0,
        offsetY: Int = 0,
    ): Diff {
        var max = 0
        var differing = 0
        var compared = 0
        for (y in yRange) for (x in xRange) {
            val p = a[x, y]
            val q = b[x - offsetX, y - offsetY]
            compared++
            var pixelMax = 0
            for (shift in intArrayOf(0, 8, 16, 24)) {
                pixelMax = maxOf(pixelMax, abs(((p shr shift) and 0xFF) - ((q shr shift) and 0xFF)))
            }
            if (pixelMax > 0) differing++
            max = maxOf(max, pixelMax)
        }
        return Diff(max, differing, compared)
    }

    private fun assertSameImage(what: String, result: Diff) {
        assertTrue("$what: nothing compared", result.compared > 0)
        assertTrue(
            "$what: max channel diff ${result.maxChannel} (> $TOLERANCE), " +
                "${result.differing}/${result.compared} pixels differ",
            result.maxChannel <= TOLERANCE,
        )
    }

    private fun assertDrawsSomething(what: String, pixels: Pixels) {
        val nonBackground = pixels.argb.count { it != 0xFFFFFFFF.toInt() }
        assertTrue("$what: the graph was not drawn at all", nonBackground > 200)
    }

    @Test
    fun replayAtRestEqualsDirectDraw() {
        val images = render(zoom = 1f, pan = Offset.Zero)
        val replay = Pixels(images.getValue("replay-rest"))
        val direct = Pixels(images.getValue("direct-rest"))

        assertEquals(direct.width, replay.width)
        assertEquals(direct.height, replay.height)
        assertDrawsSomething("direct", direct)
        assertSameImage("replay vs direct at rest (zoom 1)", diff(replay, direct))
    }

    @Test
    fun replayAtRestEqualsDirectDrawWhenZoomed() {
        // A settled zoom other than 1 is recorded at that zoom (ratio stays 1): same pixels.
        val images = render(zoom = 1.75f, pan = Offset.Zero)
        val replay = Pixels(images.getValue("replay-rest"))
        val direct = Pixels(images.getValue("direct-rest"))

        assertDrawsSomething("direct", direct)
        assertSameImage("replay vs direct at rest (zoom 1.75)", diff(replay, direct))
    }

    @Test
    fun replayAfterPanEqualsDirectDrawAtThePan() {
        val images = render(zoom = 1f, pan = PAN)
        val replay = Pixels(images.getValue("replay-pan"))
        val direct = Pixels(images.getValue("direct-pan"))

        assertDrawsSomething("direct", direct)
        assertSameImage("replay vs direct after a pan", diff(replay, direct))
    }

    @Test
    fun replayAfterPanEqualsTheRestDrawTranslated() {
        // The pan is a whole number of pixels, so the panned replay is the rest drawing shifted:
        // compare the region of the panned image that the shifted rest image covers.
        val images = render(zoom = 1f, pan = PAN)
        val panned = Pixels(images.getValue("replay-pan"))
        val rest = Pixels(images.getValue("direct-rest"))
        val dx = PAN.x.toInt()
        val dy = PAN.y.toInt()

        assertSameImage(
            "replay after a pan vs direct draw at rest, translated",
            diff(
                panned,
                rest,
                xRange = dx until panned.width,
                yRange = dy until panned.height,
                offsetX = dx,
                offsetY = dy,
            ),
        )
    }

    private companion object {
        const val BOX_WIDTH_DP = 150
        const val BOX_HEIGHT_DP = 120

        /** Largest accepted per-channel difference (0-255); 0 means pixel-exact. */
        const val TOLERANCE = 0

        /** A whole number of pixels, so translation does not resample. */
        val PAN = Offset(24f, 16f)
    }
}
