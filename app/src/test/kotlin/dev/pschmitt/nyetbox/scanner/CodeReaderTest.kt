package dev.pschmitt.nyetbox.scanner

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeReaderTest {
    private class Frame(val pixels: ByteArray, val width: Int, val height: Int)

    /** A camera frame with a grey, slightly noisy background and a white label with the code. */
    private fun frame(text: String, format: BarcodeFormat, quarterTurns: Int = 0): Frame {
        val qr = format == BarcodeFormat.QR_CODE
        val matrix =
            MultiFormatWriter().encode(text, format, if (qr) 360 else 620, if (qr) 360 else 160)
        val turned = matrix.clone().apply { rotate(quarterTurns * 90) }
        val width = 1280
        val height = 720
        val left = (width - turned.width) / 2
        val top = (height - turned.height) / 2
        val random = Random(1)
        val pixels =
            ByteArray(width * height) { index ->
                val x = index % width - left
                val y = index / width - top
                val inside = x in 0 until turned.width && y in 0 until turned.height
                val brightness = if (!inside) 120 else if (turned[x, y]) 45 else 205
                (brightness + random.nextInt(-12, 13)).toByte()
            }
        return Frame(pixels, width, height)
    }

    private fun CodeReader.read(frame: Frame) = read(frame.pixels, frame.width, frame.height)

    /** What the scanner reports when the camera rests on the code. */
    private fun textAfterTwoFrames(frame: Frame): String? {
        val reader = CodeReader()
        reader.read(frame)
        return reader.read(frame)?.text
    }

    @Test
    fun `QR codes are read from the first frame in every direction`() {
        val url = "https://netbox.example.com/dcim/devices/42/"
        for (turns in 0..3) {
            assertEquals(url, CodeReader().read(frame(url, BarcodeFormat.QR_CODE, turns))?.text)
        }
    }

    @Test
    fun `Code 128 asset tags are read in every direction`() {
        for (turns in 0..3) {
            val frame = frame("ACME-1001", BarcodeFormat.CODE_128, turns)
            assertEquals("$turns quarter turns", "ACME-1001", textAfterTwoFrames(frame))
        }
    }

    @Test
    fun `Code 39 asset tags are read in every direction`() {
        for (turns in 0..3) {
            val frame = frame("ACME-1001", BarcodeFormat.CODE_39, turns)
            assertEquals("$turns quarter turns", "ACME-1001", textAfterTwoFrames(frame))
        }
    }

    @Test
    fun `a barcode counts once two frames agree`() {
        val reader = CodeReader()
        assertNull(reader.read(frame("ACME-1001", BarcodeFormat.CODE_128)))
        assertNull(reader.read(frame("ACME-1002", BarcodeFormat.CODE_128)))
        assertEquals("ACME-1002", reader.read(frame("ACME-1002", BarcodeFormat.CODE_128))?.text)
    }

    @Test
    fun `product barcodes are left alone`() {
        assertNull(textAfterTwoFrames(frame("4006381333931", BarcodeFormat.EAN_13)))
        assertNull(textAfterTwoFrames(frame("4006381333931", BarcodeFormat.EAN_13, 1)))
    }

    @Test
    fun `a setup code only works as a QR code`() {
        val setup = "nyetbox://setup?p=abc"
        assertEquals(setup, CodeReader().read(frame(setup, BarcodeFormat.QR_CODE))?.text)
        assertNull(textAfterTwoFrames(frame(setup, BarcodeFormat.CODE_128)))
    }

    @Test
    fun `the marked points lie on the barcode in the frame as the camera saw it`() {
        for (turns in 0..3) {
            val frame = frame("ACME-1001", BarcodeFormat.CODE_128, turns)
            val reader = CodeReader()
            reader.read(frame)
            val points = reader.read(frame)!!.points
            assertEquals(2, points.size)
            val halfWidth = if (turns % 2 == 0) 310 else 80
            val halfHeight = if (turns % 2 == 0) 80 else 310
            for (point in points) {
                assertTrue("$turns: $point", point.x in 640f - halfWidth..640f + halfWidth)
                assertTrue("$turns: $point", point.y in 360f - halfHeight..360f + halfHeight)
            }
        }
    }
}
