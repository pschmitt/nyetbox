package dev.pschmitt.nyetbox.scanner

import android.graphics.ImageFormat
import android.graphics.PointF
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import timber.log.Timber

/**
 * Decodes QR codes and barcodes from CameraX frames with ZXing - no Google Play Services
 * dependency.
 */
class BarcodeAnalyzer(private val onResult: (Detection) -> Unit) : ImageAnalysis.Analyzer {
    data class Detection(
        val text: String,
        /** Points on the code that ZXing found, in the analysis image's own pixel coordinates. */
        val points: List<PointF>,
        val imageWidth: Int,
        val imageHeight: Int,
        val rotationDegrees: Int,
    )

    private val reader = CodeReader()

    override fun analyze(image: ImageProxy) {
        try {
            if (image.format != ImageFormat.YUV_420_888) return
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride
            val buffer = plane.buffer
            // The Y plane's row stride can exceed the image width (rows are padded to a hardware
            // alignment boundary). Handing that padded buffer straight to PlanarYUVLuminanceSource
            // as if it were tightly packed skews every row after the first, corrupting the image
            // ZXing sees - copy row by row, dropping the padding, whenever they differ.
            val data =
                if (rowStride == width) {
                    ByteArray(buffer.remaining()).also { buffer.get(it) }
                } else {
                    ByteArray(width * height).also { packed ->
                        val row = ByteArray(rowStride)
                        for (y in 0 until height) {
                            buffer.position(y * rowStride)
                            buffer.get(row, 0, minOf(rowStride, buffer.remaining()))
                            System.arraycopy(row, 0, packed, y * width, width)
                        }
                    }
                }

            val code = reader.read(data, width, height) ?: return
            onResult(
                Detection(
                    text = code.text,
                    points = code.points.map { PointF(it.x, it.y) },
                    imageWidth = width,
                    imageHeight = height,
                    rotationDegrees = image.imageInfo.rotationDegrees,
                )
            )
        } catch (e: Exception) {
            Timber.w(e, "Barcode decode failed")
        } finally {
            image.close()
        }
    }
}
