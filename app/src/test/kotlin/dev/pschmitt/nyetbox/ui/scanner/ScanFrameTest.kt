package dev.pschmitt.nyetbox.ui.scanner

import androidx.compose.ui.geometry.Offset
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import dev.pschmitt.nyetbox.scanner.CodeReader
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ScanFrameTest {
    /** What the phone's user sees: a code in the upper left part of an upright picture. */
    private class Scene(width: Int, height: Int) {
        val picture = BitMatrix(width, height)
        private val code =
            MultiFormatWriter()
                .encode("https://netbox.example.com/1/", BarcodeFormat.QR_CODE, 300, 300)

        /** The middle of the square in the code's own upper left corner. */
        val corner: Offset

        init {
            for (y in 0 until code.height) {
                for (x in 0 until code.width) if (code[x, y]) picture.set(LEFT + x, TOP + y)
            }
            val (left, top) = code.enclosingRectangle
            val square = generateSequence(left) { it + 1 }.takeWhile { code[it, top] }.count()
            corner = Offset(LEFT + left + square / 2f, TOP + top + square / 2f)
        }

        /** The same scene as a sensor delivers it that needs [degrees] clockwise to be upright. */
        fun fromSensor(degrees: Int): BitMatrix =
            // ZXing turns counterclockwise.
            picture.clone().apply { rotate(degrees) }
    }

    private fun assertCornerIsMarked(degrees: Int, view: Offset, mirror: Boolean) {
        val upright = degrees % 180 != 0
        val scene = if (upright) Scene(720, 960) else Scene(960, 720)
        val frame = scene.fromSensor(degrees)
        val luminance =
            ByteArray(frame.width * frame.height) {
                (if (frame[it % frame.width, it / frame.width]) 30 else 220).toByte()
            }
        val code = CodeReader().read(luminance, frame.width, frame.height)
        assertNotNull("$degrees: not read", code)
        // ZXing's second point is the code's own upper left corner, however it is turned.
        val point = code!!.points[1]
        val marked =
            mapImagePointToView(
                x = point.x,
                y = point.y,
                imageWidth = frame.width,
                imageHeight = frame.height,
                rotationDegrees = degrees,
                viewWidth = view.x,
                viewHeight = view.y,
                mirror = mirror,
            )

        // The preview fills the view around its middle.
        val middle = Offset(scene.picture.width / 2f, scene.picture.height / 2f)
        val scale = max(view.x / scene.picture.width, view.y / scene.picture.height)
        val seen = view / 2f + (scene.corner - middle) * scale
        val expected = if (mirror) Offset(view.x - seen.x, seen.y) else seen
        assertEquals("$degrees, $view: x", expected.x, marked.x, 4f)
        assertEquals("$degrees, $view: y", expected.y, marked.y, 4f)
    }

    @Test
    fun `the frame is on the code for every sensor orientation`() {
        for (degrees in listOf(0, 90, 180, 270)) {
            assertCornerIsMarked(degrees, WIDE_VIEW, mirror = false)
            assertCornerIsMarked(degrees, TALL_VIEW, mirror = false)
        }
    }

    @Test
    fun `the frame is on the code in the mirrored picture of a front camera`() {
        for (degrees in listOf(90, 270)) {
            assertCornerIsMarked(degrees, WIDE_VIEW, mirror = true)
            assertCornerIsMarked(degrees, TALL_VIEW, mirror = true)
        }
    }

    private companion object {
        const val LEFT = 60
        const val TOP = 90

        /** Cuts off the top and bottom of an upright picture. */
        val WIDE_VIEW = Offset(996f, 625f)

        /** Cuts off its sides. */
        val TALL_VIEW = Offset(1080f, 2000f)
    }
}
