package com.khodroyar.app.scanner

import android.graphics.Bitmap
import com.khodroyar.app.scanner.core.Gray
import java.io.ByteArrayOutputStream

/** Conversions between Android bitmaps and the scanner core's 8-bit greyscale buffer. */
object ScannerBitmaps {
    /** ITU-R BT.601 luma, row by row so peak extra memory is one row of ints. */
    fun toGray(bitmap: Bitmap): Gray {
        val w = bitmap.width
        val h = bitmap.height
        val out = ByteArray(w * h)
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            val base = y * w
            for (x in 0 until w) {
                val p = row[x]
                val l = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
                out[base + x] = l.toByte()
            }
        }
        return Gray(w, h, out)
    }

    /** ARGB bitmap, nearest-neighbour downscaled so the long edge is at most [maxDim]. */
    fun toBitmap(g: Gray, maxDim: Int = Int.MAX_VALUE): Bitmap {
        val f = if (maxOf(g.w, g.h) > maxDim) maxDim.toDouble() / maxOf(g.w, g.h) else 1.0
        val nw = maxOf(1, (g.w * f).toInt())
        val nh = maxOf(1, (g.h * f).toInt())
        val bmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
        val row = IntArray(nw)
        for (y in 0 until nh) {
            val sy = if (f == 1.0) y else minOf(g.h - 1, (y / f).toInt())
            for (x in 0 until nw) {
                val sx = if (f == 1.0) x else minOf(g.w - 1, (x / f).toInt())
                val v = g.data[sy * g.w + sx].toInt() and 0xFF
                row[x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            bmp.setPixels(row, 0, nw, 0, y, nw, 1)
        }
        return bmp
    }

    /** High-quality JPEG of the full-resolution page, stepping quality down only to fit [maxBytes]. */
    fun jpeg(g: Gray, maxBytes: Int, qualities: IntArray = intArrayOf(94, 90, 85)): ByteArray {
        val bmp = toBitmap(g)
        try {
            for (q in qualities) {
                val out = ByteArrayOutputStream()
                check(bmp.compress(Bitmap.CompressFormat.JPEG, q, out)) { "ذخیرهٔ تصویر اسکن انجام نشد." }
                if (out.size() <= maxBytes) return out.toByteArray()
            }
        } finally {
            bmp.recycle()
        }
        throw IllegalArgumentException("تصویر اسکن برای ارسال بیش از حد بزرگ است.")
    }
}
