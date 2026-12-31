package com.khodroyar.app.vision

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.scanner.core.Gray
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 7.0.3: Android side of «گزارش عیب‌یابی». Crop images go to the app's PRIVATE cache (`cache/vision-diag/`, replaced
 * on every read); one zip — report.json + log.txt + all images — is produced only when the user taps «ذخیره» (saved
 * in `Documents/KhodroYar/Diagnostics/`, like the A3 backups) or «اشتراک‌گذاری». Nothing is uploaded by the app.
 */
object VisionDiagnosticsExport {
    const val SUBFOLDER = "KhodroYar/Diagnostics"
    private const val MIME = "application/zip"
    /** 7.1.1: the scanner's original colour photo (JPEG, ≤ 1600 px), present when the page came from the scanner. */
    const val ORIGINAL_PHOTO = "0-original-photo.jpg"

    fun placeLabel(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "Documents/$SUBFOLDER"
        else "Android/data/com.khodroyar.app/files/Documents/$SUBFOLDER"

    fun dir(context: Context): File = File(context.cacheDir, "vision-diag")

    /** A fresh recorder for one read; the previous read's images are deleted. */
    fun start(context: Context): VisionDiagnostics {
        val dir = dir(context)
        dir.deleteRecursively()
        dir.mkdirs()
        val diag = VisionDiagnostics(CacheSink(dir))
        deviceFacts(context).forEach { (k, v) -> diag.meta(k, v) }
        diag.log("START", "KhodroYar ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        return diag
    }

    fun deviceFacts(context: Context): Map<String, Any?> {
        val mem = VisionSession.memory(context)
        val store = VisionModelStore(context)
        return linkedMapOf(
            "app" to BuildConfig.VERSION_NAME, "appCode" to BuildConfig.VERSION_CODE,
            "device" to "${Build.MANUFACTURER} ${Build.MODEL}", "board" to Build.BOARD, "hardware" to Build.HARDWARE,
            "soc" to if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else null,
            "android" to Build.VERSION.RELEASE, "sdk" to Build.VERSION.SDK_INT, "abis" to Build.SUPPORTED_ABIS.toList(),
            "cores" to Runtime.getRuntime().availableProcessors(), "threads" to VisionSession.threads(),
            "ramTotal" to mem.totalBytes, "ramAvailable" to mem.availBytes,
            "model" to VisionModelManifest.MODEL_VERSION, "runtime" to VisionModelManifest.RUNTIME_VERSION,
            "nativeRuntime" to runCatching { VisionNative.runtimeVersion() }.getOrDefault("?"),
            "nativeSupport" to VisionNative.support().toString(),
            "modelFilesReady" to runCatching { store.allReady() }.getOrDefault(false),
            "modelFiles" to VisionModelManifest.files.map { f -> "${f.name}=${runCatching { store.file(f).length() }.getOrDefault(-1L)}/${f.bytes}" },
            "nCtx" to VisionSession.N_CTX, "imageMaxTokens" to VisionSession.IMAGE_MAX_TOKENS,
            "workLongEdge" to ReportVisionPipeline.WORK_LONG_EDGE, "bandWidth" to ReportVisionPipeline.MODEL_WIDTH,
            "columnRows" to ReportVisionPipeline.COLUMN_ROWS, "targetRowPx" to VisionCrops.TARGET_ROW_PX,
            "lowMargin" to ReportVisionPipeline.LOW_MARGIN, "latticeTrackPx" to TableLattice.TRACK_PX, "defaultDigitHeight" to DigitReader.DEFAULT_H,
        )
    }

    /** Writes PNGs into the private cache directory. */
    private class CacheSink(private val dir: File) : VisionDiagnostics.Sink {
        override fun image(name: String, image: Gray) {
            val pixels = IntArray(image.w * image.h) { i -> val v = image.data[i].toInt() and 0xFF; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
            png(name, pixels, image.w, image.h)
        }

        /** The working page with the detected grid: rows red, columns blue, the title box above the table green. */
        override fun overlay(name: String, page: Gray, grid: TableGrid.Grid) {
            val w = page.w; val h = page.h
            val px = IntArray(w * h) { i -> val v = (page.data[i].toInt() and 0xFF) / 2 + 127; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
            fun hline(y: Int, x0: Int, x1: Int, color: Int) { if (y in 0 until h) for (x in x0.coerceAtLeast(0)..x1.coerceAtMost(w - 1)) px[y * w + x] = color }
            fun vline(x: Int, y0: Int, y1: Int, color: Int) { if (x in 0 until w) for (y in y0.coerceAtLeast(0)..y1.coerceAtMost(h - 1)) px[y * w + x] = color }
            val left = grid.columns.minOf { it.first }; val right = grid.columns.maxOf { it.last }
            val top = grid.rows.first().first; val bottom = grid.rows.last().last
            val red = 0xFFE53935.toInt(); val blue = 0xFF1E88E5.toInt(); val green = 0xFF43A047.toInt()
            grid.rows.forEachIndexed { i, r ->
                hline(r.first, left, right, red); hline(r.last, left, right, red)
                if (i == 0) { hline(r.first + 1, left, right, red); hline(r.last - 1, left, right, red) }
            }
            val perRow = grid.rowColumns
            if (perRow != null && perRow.size == grid.rows.size) {
                // 7.0.4: each row's own column boundaries (lattice) — bent rules show as steps.
                grid.rows.forEachIndexed { i, r -> perRow[i].forEach { c -> vline(c.first, r.first, r.last, blue); vline(c.last, r.first, r.last, blue) } }
            } else {
                grid.columns.forEach { c -> vline(c.first, top, bottom, blue); vline(c.last, top, bottom, blue) }
            }
            grid.preamble?.let { p -> hline(p.first, left, right, green); hline(p.last, left, right, green); hline(p.first + 1, left, right, green); hline(p.last - 1, left, right, green) }
            png(name, px, w, h)
        }

        private fun png(name: String, pixels: IntArray, w: Int, h: Int) {
            val file = File(dir, name).apply { parentFile?.mkdirs() }
            val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            try { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } } finally { bmp.recycle() }
        }
    }

    fun fileName(now: Date = Date()): String = "khodroyar-vision-diag-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + ".zip"

    /** report.json + log.txt + README + every image of the last read, as one zip. */
    fun zip(context: Context, diag: VisionDiagnostics): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            fun put(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
            put("README.txt", ("KhodroYar offline report reader — diagnostic export\n" +
                "report.json : device, model, every preparation step, the table grid, every model call (image file, prompts,\n" +
                "              raw answer, tokens with probabilities, timings, parser verdict) and the final table.\n" +
                "log.txt     : the same events as shown on screen.\n" +
                "0-source.png: the photo after EXIF/rotation (reduced); 1-page.png: the straightened working page;\n" +
                "page-grid.png: detected rows (red), columns (blue), title box (green); calls/: the exact image of each model call.\n" +
                "0-original-photo.jpg: the photo as the camera took it, before the scanner (only for pages from the scanner).\n").toByteArray())
            put("report.json", diag.reportJson().toByteArray())
            put("log.txt", diag.logText().toByteArray())
            val root = dir(context)
            diag.imageNames().forEach { name -> File(root, name).takeIf { it.isFile }?.let { put(name, it.readBytes()) } }
            File(root, ORIGINAL_PHOTO).takeIf { it.isFile }?.let { put(ORIGINAL_PHOTO, it.readBytes()) }
        }
        return bytes.toByteArray()
    }

    /** Saves the zip in Documents/KhodroYar/Diagnostics. Returns null when it could not be written. */
    fun saveToDocuments(context: Context, name: String, bytes: ByteArray): Uri? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveMediaStore(context, name, bytes)
        else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: return null, SUBFOLDER).apply { mkdirs() }
            val file = File(dir, name)
            file.writeBytes(bytes)
            Uri.fromFile(file)
        }
    }.getOrNull()

    @RequiresApi(29)
    private fun saveMediaStore(context: Context, name: String, bytes: ByteArray): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$SUBFOLDER/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
        return try {
            resolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: error("no stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** A content Uri for the share sheet (cache/exports, served by the app's FileProvider). */
    fun shareUri(context: Context, name: String, bytes: ByteArray): Uri {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("khodroyar-vision-diag-") }?.forEach { it.delete() }
        val file = File(dir, name).apply { writeBytes(bytes) }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}
