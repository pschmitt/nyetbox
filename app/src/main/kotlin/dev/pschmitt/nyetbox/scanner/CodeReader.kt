package dev.pschmitt.nyetbox.scanner

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.Result
import com.google.zxing.common.HybridBinarizer
import dev.pschmitt.nyetbox.qrsetup.QrConfigCodec

/** Finds a QR code or a barcode in the brightness values of a camera frame. */
class CodeReader {
    data class Point(val x: Float, val y: Float)

    /** [points] mark the code in the pixel coordinates of the frame. */
    data class Code(val text: String, val points: List<Point>)

    private val allCodes = readerFor(listOf(BarcodeFormat.QR_CODE) + BARCODES)
    private val barcodes = readerFor(BARCODES)
    private var unconfirmedBarcode: String? = null

    /** The code in this frame. A barcode only counts once two frames read the same. */
    fun read(luminance: ByteArray, width: Int, height: Int): Code? {
        val direct = allCodes.find(luminance, width, height)
        if (direct?.barcodeFormat == BarcodeFormat.QR_CODE) return direct.toCode { it }
        val result =
            direct
                ?: barcodes.find(turned(luminance, width, height), width = height, height = width)
                ?: return null
        // Setup codes carry a token and only exist as QR codes.
        if (QrConfigCodec.looksLikeQrConfigUri(result.text)) return null
        if (result.text != unconfirmedBarcode) {
            unconfirmedBarcode = result.text
            return null
        }
        return result.toCode { if (direct != null) it else Point(it.y, height - 1 - it.x) }
    }

    private fun MultiFormatReader.find(luminance: ByteArray, width: Int, height: Int): Result? {
        val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
        return try {
            decodeWithState(BinaryBitmap(HybridBinarizer(source)))
        } catch (_: NotFoundException) {
            // Expected on most frames.
            null
        } finally {
            reset()
        }
    }

    private fun Result.toCode(place: (Point) -> Point) =
        Code(text, resultPoints.orEmpty().filterNotNull().map { place(Point(it.x, it.y)) })

    /**
     * The frame turned by 90 degrees. ZXing reads barcodes along the rows of the picture, but in a
     * phone held upright they run along its columns.
     */
    private fun turned(luminance: ByteArray, width: Int, height: Int): ByteArray {
        val turned = ByteArray(width * height)
        for (y in 0 until height) {
            val column = height - 1 - y
            for (x in 0 until width) turned[x * height + column] = luminance[y * width + x]
        }
        return turned
    }

    private companion object {
        /**
         * What asset labels use (NBC-94). Product barcodes (EAN, UPC) are left out: they are on
         * almost every device and never an asset tag.
         */
        val BARCODES = listOf(BarcodeFormat.CODE_128, BarcodeFormat.CODE_39)

        fun readerFor(formats: List<BarcodeFormat>) =
            MultiFormatReader().apply {
                setHints(
                    mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to formats,
                        // Copes better with blur, skew and low contrast.
                        DecodeHintType.TRY_HARDER to true,
                    )
                )
            }
    }
}
