package com.khodroyar.app.scanner

import androidx.camera.core.ImageProxy
import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ImageOps
import com.khodroyar.app.scanner.core.ScanQuality
import com.khodroyar.app.scanner.core.TableScan
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 7.0.8 live camera guidance: one CameraX analysis frame (YUV_420_888) → a small upright grey frame, its paper map,
 * the sheet's outline ([TableScan.findPaper], the same detector the capture uses) and a quality verdict.
 * ~10–25 ms per frame at [LONG_EDGE] on a phone, so the green frame follows the sheet smoothly.
 */
object LiveFrame {
    const val LONG_EDGE = 320

    class Result(
        /** Sheet corners TL TR BR BL in [width]×[height] (upright frame) pixels, or null. */
        val quad: DocumentDetector.Quad?,
        val width: Int,
        val height: Int,
        val luma: Gray,
        val quality: ScanQuality.Quality,
    ) {
        /** Share of the frame the sheet covers (0 without a sheet). */
        val coverage: Float get() = quad?.let { ImageOps.quadArea(it.x, it.y).toFloat() / (width * height) } ?: 0f

        /** Opposite sides differ by more than 30 %: the phone is tilted against the sheet. */
        val tilted: Boolean get() {
            val q = quad ?: return false
            fun side(i: Int, j: Int) = hypot((q.x[i] - q.x[j]).toDouble(), (q.y[i] - q.y[j]).toDouble())
            val tb = side(0, 1) / max(1.0, side(3, 2)); val lr = side(0, 3) / max(1.0, side(1, 2))
            return max(tb, 1 / max(tb, 1e-6)) > 1.3 || max(lr, 1 / max(lr, 1e-6)) > 1.3
        }
    }

    /** Analyses [image] without closing it (the caller closes). Null when the format is not YUV_420_888. */
    fun analyze(image: ImageProxy): Result? {
        val planes = image.planes
        if (planes.size < 3) return null
        val w = image.width; val h = image.height
        val yb = planes[0].buffer; val ub = planes[1].buffer; val vb = planes[2].buffer
        val yRow = planes[0].rowStride; val yPix = planes[0].pixelStride
        val uRow = planes[1].rowStride; val uPix = planes[1].pixelStride
        val vRow = planes[2].rowStride; val vPix = planes[2].pixelStride
        val k = min(1.0, LONG_EDGE.toDouble() / max(w, h))
        val ow = max(1, (w * k).roundToInt()); val oh = max(1, (h * k).roundToInt())
        val luma = ByteArray(ow * oh); val paper = ByteArray(ow * oh)
        for (oy in 0 until oh) {
            val sy = min(h - 2, ((oy + 0.5) / k).toInt()).coerceAtLeast(0)
            for (ox in 0 until ow) {
                val sx = min(w - 2, ((ox + 0.5) / k).toInt()).coerceAtLeast(0)
                // 2×2 mean of Y (a point sample aliases thin rules), chroma at the block's 2×2-subsampled position.
                var ys = 0
                for (dy in 0..1) for (dx in 0..1) ys += yb.get((sy + dy) * yRow + (sx + dx) * yPix).toInt() and 0xFF
                val y = ys / 4
                val u = (ub.get((sy / 2) * uRow + (sx / 2) * uPix).toInt() and 0xFF) - 128
                val v = (vb.get((sy / 2) * vRow + (sx / 2) * vPix).toInt() and 0xFF) - 128
                val r = (y + 1.402 * v).toInt().coerceIn(0, 255)
                val g = (y - 0.344 * u - 0.714 * v).toInt().coerceIn(0, 255)
                val b = (y + 1.772 * u).toInt().coerceIn(0, 255)
                val i = oy * ow + ox
                luma[i] = y.toByte()
                paper[i] = TableScan.pixelPaper((0xFF shl 24) or (r shl 16) or (g shl 8) or b).toByte()
            }
        }
        val degrees = image.imageInfo.rotationDegrees
        val l = Gray(ow, oh, luma).let { if (degrees == 0) it else ImageOps.rotateRightAngle(it, degrees) }
        val p = Gray(ow, oh, paper).let { if (degrees == 0) it else ImageOps.rotateRightAngle(it, degrees) }
        return Result(TableScan.findPaper(p), l.w, l.h, l, ScanQuality.analyze(l))
    }
}
