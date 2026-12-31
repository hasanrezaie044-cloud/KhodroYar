package com.khodroyar.app.scanner

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ImageOps
import com.khodroyar.app.scanner.core.TableScan
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 7.0.8 Android side of the report scanner ([TableScan] is the pure-Kotlin core): decoding a capture or a gallery
 * picture into the grey page + paper map, and writing the scanned page for the reader or into the gallery.
 * Everything stays on the phone; nothing here touches the network.
 */
object TableScanner {
    /** Long edge a capture is decoded at: a 12 MP photo (4000 px) stays at full resolution. */
    const val DECODE_LONG_EDGE = 4096
    /** Long edge of the colour preview the corner editor draws. */
    const val PREVIEW_LONG_EDGE = 1600

    /** One decoded picture, upright (EXIF applied). */
    class Source(
        val uri: Uri,
        /** Grey picture at decode resolution. */
        val luma: Gray,
        /** [TableScan.paperMap] of the colour picture. */
        val paper: Gray,
        /** Colour preview (long edge ≤ [PREVIEW_LONG_EDGE]) for the corner editor. */
        val preview: Bitmap,
    ) {
        /** 7.1.0: the colour preview as pixels — the UVDoc network's input (it looks at 488×712, so 1600 is plenty). */
        val color: com.khodroyar.app.scanner.core.ArgbImage by lazy {
            val px = IntArray(preview.width * preview.height)
            preview.getPixels(px, 0, preview.width, 0, 0, preview.width, preview.height)
            com.khodroyar.app.scanner.core.ArgbImage(preview.width, preview.height, px)
        }
    }

    /** Why a picture could not be opened; [message] is the Persian text the scanner shows. */
    class LoadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /**
     * Decodes [uri] (a capture or a gallery picture). The colour bitmap is read row by row into the grey page and the
     * paper map and freed at once, so peak memory is one bitmap plus two grey copies.
     *
     * 7.0.9: 7.0.8 chained the bounds-only decode (which ALWAYS returns null by design — it only fills
     * outWidth/outHeight; the same trap as 7.0.0's reader) into `?: return null`, so every picture failed with
     * «تصویر باز نشد». Each failure now throws a [LoadException] that says which step failed.
     */
    fun load(context: Context, uri: Uri): Source {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = try { resolver.openInputStream(uri) } catch (e: Exception) {
            throw LoadException("فایل عکس پیدا نشد یا اجازهٔ خواندنش نیست (${e.javaClass.simpleName}: ${e.message ?: ""}).", e)
        } ?: throw LoadException("فایل عکس پیدا نشد.")
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw LoadException("قالب این فایل تصویرِ قابل‌خواندن نیست (نوع: ${bounds.outMimeType ?: "ناشناخته"}).")
        }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > DECODE_LONG_EDGE) sample *= 2
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
        } ?: throw LoadException("عکس ${bounds.outWidth}×${bounds.outHeight} (${bounds.outMimeType ?: "?"}) باز نشد.")
        val degrees = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees }
        }.getOrNull() ?: 0
        try {
            val w = bitmap.width; val h = bitmap.height
            val luma = ByteArray(w * h)
            val paper = TableScan.paperMap(w, h) { y, buf ->
                bitmap.getPixels(buf, 0, w, 0, y, w, 1)
                val base = y * w
                for (x in 0 until w) {
                    val p = buf[x]
                    luma[base + x] = ((((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
                }
            }
            val f = minOf(1.0, PREVIEW_LONG_EDGE.toDouble() / maxOf(w, h))
            val m = Matrix().apply { postScale(f.toFloat(), f.toFloat()); if (degrees != 0) postRotate(degrees.toFloat()) }
            val preview = Bitmap.createBitmap(bitmap, 0, 0, w, h, m, true)
            val grey = Gray(w, h, luma)
            return Source(uri,
                if (degrees == 0) grey else ImageOps.rotateRightAngle(grey, degrees),
                if (degrees == 0) paper else ImageOps.rotateRightAngle(paper, degrees),
                preview)
        } finally {
            bitmap.recycle()
        }
    }

    /** Lossless PNG of [g] (the reader decodes it unchanged; a cleaned page compresses well). */
    fun writePng(g: Gray, out: java.io.OutputStream) {
        val bmp = ScannerBitmaps.toBitmap(g)
        try {
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) { "ذخیرهٔ تصویر اسکن انجام نشد." }
        } finally {
            bmp.recycle()
        }
    }

    /**
     * The scanned page as a private FileProvider URI for the reader (older scans of this kind are removed).
     * 7.1.1: [original] (the colour photo as captured, ≤ [PREVIEW_LONG_EDGE]) is kept beside it as a JPEG, so the
     * reader's diagnostic export can include what the camera really saw ([originalFor]). Private cache only.
     */
    fun forReader(context: Context, g: Gray, original: Bitmap? = null): Uri {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("vision-scan-") }?.forEach { it.delete() }
        val file = File(dir, "vision-scan-${UUID.randomUUID()}.png")
        FileOutputStream(file).use { writePng(g, it) }
        if (original != null) runCatching {
            FileOutputStream(File(dir, file.name.removeSuffix(".png") + ORIGINAL_SUFFIX)).use {
                original.compress(Bitmap.CompressFormat.JPEG, 90, it)
            }
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /** 7.1.1: the original photo kept by [forReader] for the scanned page [uri], or null (a gallery file, an older scan). */
    fun originalFor(context: Context, uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        if (!name.startsWith("vision-scan-") || !name.endsWith(".png")) return null
        return File(File(context.cacheDir, "exports"), name.removeSuffix(".png") + ORIGINAL_SUFFIX).takeIf { it.isFile }
    }

    private const val ORIGINAL_SUFFIX = ".original.jpg"

    /** A new private file for one camera capture (previous captures are removed). */
    fun captureFile(context: Context): File {
        val dir = File(context.cacheDir, "scanner-capture").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("vision-capture-") }?.forEach { it.delete() }
        return File(dir, "vision-capture-${UUID.randomUUID()}.jpg")
    }

    fun discardCaptures(context: Context) {
        File(context.cacheDir, "scanner-capture").listFiles()?.filter { it.name.startsWith("vision-capture-") }?.forEach { it.delete() }
    }

    /**
     * «ذخیره در گالری»: Pictures/KhodroYar through MediaStore (Android 10+, no storage permission); on older phones the
     * app's own Pictures folder (also permission-free). Returns where it went, in Persian.
     */
    fun saveToGallery(context: Context, g: Gray): String {
        val name = "KhodroYar-scan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/KhodroYar")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("ذخیره در گالری انجام نشد.")
            try {
                resolver.openOutputStream(uri)?.use { writePng(g, it) } ?: error("ذخیره در گالری انجام نشد.")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return "در گالری ذخیره شد: Pictures/KhodroYar/$name"
        }
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: File(context.filesDir, "Pictures")
        dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { writePng(g, it) }
        return "ذخیره شد: ${file.absolutePath}"
    }
}
