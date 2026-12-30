package com.khodroyar.app.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.khodroyar.app.scanner.DocumentScanner
import com.khodroyar.app.scanner.ScannerBitmaps
import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ImageOps
import com.khodroyar.app.scanner.core.ScanPipeline
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Page → structured rows, entirely on the device:
 * EXIF rotation → paper detection → perspective/deskew (existing scanner core) → gentle enhancement →
 * ruling-line table grid → row bands (header + ≤3 rows, one image at a time) → Qwen3-VL → per-cell values
 * with confidence, box and validation → [ReportRead]. No image or value leaves the phone or is logged.
 */
class ReportVisionPipeline(private val context: Context) {
    enum class Stage(val labelFa: String) {
        PREPARE("آماده‌سازی تصویر (چرخش، کادر برگه، صاف‌کردن)"), GRID("پیدا کردن خطوط جدول و ردیف‌ها"),
        LOAD("بارگذاری مدل در حافظه"), HEADER("خواندن عنوان ستون‌ها"), ROWS("خواندن ردیف‌ها"), DONE("پایان")
    }

    data class Progress(val stage: Stage, val done: Int = 0, val total: Int = 0, val rowsRead: Int = 0)

    class PipelineException(val userMessage: String) : Exception(userMessage)

    data class Prepared(val page: Gray, val grid: TableGrid.Grid, val notes: List<String>)

    /** Steps 1–4: decode with EXIF, find the sheet, rectify, enhance, find the grid. No model needed. */
    suspend fun prepare(uri: Uri, quarterTurns: Int = 0, onProgress: (Progress) -> Unit): Prepared {
        onProgress(Progress(Stage.PREPARE))
        val bitmap = decode(uri) ?: throw PipelineException("تصویر باز نشد؛ فایل دیگری انتخاب کنید.")
        val decoded = try { ScannerBitmaps.toGray(bitmap) } finally { bitmap.recycle() }
        // 7.0.1: the user's «چرخش» quarter turns (clockwise) come first; when the user turned the photo, no auto-turn.
        val turns = ((quarterTurns % 4) + 4) % 4
        val source = if (turns == 0) decoded else ImageOps.rotateRightAngle(decoded, turns * 90)
        currentCoroutineContext().ensureActive()
        val notes = mutableListOf<String>()
        val detection = DocumentScanner.detect(source)
        if (!detection.found) notes += "کادر برگه پیدا نشد؛ کل تصویر استفاده شد."
        val rectified = DocumentScanner.rectify(source, detection.quad)?.page ?: source.also { notes += "صاف‌کردن پرسپکتیو ممکن نشد." }
        val enhanced = DocumentScanner.variant(rectified, DocumentScanner.Output.GENTLE)
        if (!enhanced.safe) notes += enhanced.reasonFa
        val scaled = ScanPipeline.downscaleTo(enhanced.image, WORK_LONG_EDGE)
        currentCoroutineContext().ensureActive()
        onProgress(Progress(Stage.GRID))
        val settled = if (turns == 0) PageOrientation.settle(scaled) else PageOrientation.Result(scaled, TableGrid.detect(scaled), 0)
        if (settled.turnedDegrees != 0) notes += "برگه به پهلو عکاسی شده بود؛ خودکار ${settled.turnedDegrees}° چرخانده شد. اگر وارونه است، دکمهٔ «چرخش» را بزنید."
        val page = settled.page
        val grid = settled.grid ?: throw PipelineException("جدولی در تصویر پیدا نشد. عکس را صاف، روشن و از کل برگه بگیرید؛ اگر برگه کج یا به پهلوست، «چرخش» را بزنید.")
        if (!grid.ruled) notes += "خطوط ستون‌ها پیدا نشد؛ ستون‌ها را مدل تشخیص می‌دهد و همهٔ ردیف‌ها نیاز به بازبینی دارند."
        return Prepared(page, grid, notes)
    }

    /** Steps 5–9: header + rows through the model (session already open), validation, JSON-ready result. */
    suspend fun read(prepared: Prepared, session: VisionSession, template: ReportTemplate?, onProgress: (Progress) -> Unit): ReportRead {
        val started = System.currentTimeMillis()
        val (page, grid) = prepared
        val headerRow = grid.rows.first()
        val dataRows = grid.rows.drop(1)
        if (dataRows.isEmpty()) throw PipelineException("فقط یک ردیف در جدول پیدا شد.")
        val columns = grid.columns.size

        // Header: reuse the saved template's titles when the structure is the same; otherwise read them.
        val sameAsTemplate = template != null && grid.ruled &&
            TemplateDiff.compare(template, columns, grid.columnSignature(), null).same
        val headers: List<String> = if (sameAsTemplate) template!!.headers else {
            onProgress(Progress(Stage.HEADER))
            val (rgb, w, h) = rgbOf(page, grid, listOf(headerRow))
            val out = session.run(rgb, w, h, SYSTEM, VisionPrompts.header(if (grid.ruled) columns else null), 160)
            failIfNeeded(out)
            VisionOutputParser.headers(out.text)?.map { it.trim() } ?: List(columns) { "" }
        }
        val effectiveColumns = if (grid.ruled) columns else headers.size.coerceAtLeast(1)
        val titles = (0 until effectiveColumns).map { headers.getOrElse(it) { "" } }
        val fields = assignFields(titles)
        val templateNote = if (template != null) TemplateDiff.compare(template, columns, grid.columnSignature(), headers).note else ""

        val rows = mutableListOf<ReportRowRead>()
        val bands = dataRows.chunked(BAND_ROWS)
        bands.forEachIndexed { b, band ->
            currentCoroutineContext().ensureActive()
            onProgress(Progress(Stage.ROWS, b, bands.size, rows.size))
            val (rgb, w, h) = rgbOf(page, grid, listOf(headerRow) + band)
            val out = session.run(rgb, w, h, SYSTEM, VisionPrompts.rows(band.size, effectiveColumns, titles), 120 + band.size * effectiveColumns * 14)
            failIfNeeded(out)
            val parsed = VisionOutputParser.rows(out.text)
            val map = out.tokenMap
            band.forEachIndexed { i, range ->
                val index = rows.size + 1
                val literals = parsed?.getOrNull(i)
                rows += buildRow(index, literals?.let { VisionOutputParser.values(it, map) }, effectiveColumns, titles, fields, grid, range,
                    when {
                        parsed == null -> "پاسخ مدل برای این ردیف قابل خواندن نبود"
                        parsed.size != band.size -> "مدل ${parsed.size} ردیف به‌جای ${band.size} برگرداند"
                        literals != null && literals.size != effectiveColumns -> "تعداد خانه‌ها (${literals.size}) با ستون‌ها ($effectiveColumns) نمی‌خواند"
                        !grid.ruled -> "جدول بدون خط ستون؛ جای خانه‌ها تقریبی است"
                        else -> ""
                    })
            }
        }
        onProgress(Progress(Stage.DONE, bands.size, bands.size, rows.size))
        // 7.0.2: confident-but-impossible answers (a value repeated across columns, a date outside the date column, a
        // column title copied, row numbers or dates out of order) become unreadable / needs-review, never trusted.
        val kept = VisionRowSanity.checkAll(rows)
            .filterNot { r -> r.issue.isEmpty() && r.cells.all { it.empty } } // fully blank printed rows
            .mapIndexed { i, r -> r.copy(index = i + 1) }
        return ReportRead(titles, fields, kept, grid.ruled, templateNote, elapsedMs = System.currentTimeMillis() - started)
    }

    private fun failIfNeeded(out: VisionSession.Output) {
        if (out.ok) return
        throw PipelineException(when (out.error) {
            "cancelled" -> "خواندن متوقف شد."
            "out_of_memory" -> "حافظه هنگام خواندن تمام شد؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید."
            "context_too_small" -> "این بخش از تصویر برای مدل بزرگ است؛ عکس را نزدیک‌تر بگیرید."
            else -> "مدل نتوانست این بخش را بخواند (${out.error})."
        })
    }

    private fun buildRow(index: Int, values: List<VisionOutputParser.Value>?, columns: Int, titles: List<String>, fields: List<ReportField>,
        grid: TableGrid.Grid, range: IntRange, issue: String): ReportRowRead {
        val cells = (0 until columns).map { c ->
            val v = values?.getOrNull(c)
            val box = if (grid.ruled) grid.columns.getOrNull(c)?.let { grid.box(range, it) } else grid.rowBox(range)
            if (v == null) {
                ReportCell(fields[c], titles[c], "", "", 0f, false, box, true, "خوانده نشد")
            } else {
                val checked = CellRules.check(fields[c], v.text)
                val review = !checked.readable || checked.issue.isNotEmpty() || v.confidence < CellRules.REVIEW_BELOW || issue.isNotEmpty()
                ReportCell(fields[c], titles[c], v.text, checked.value, v.confidence, checked.readable, box, review, checked.issue)
            }
        }
        return ReportRowRead(index, cells, grid.rowBox(range), issue)
    }

    /** Header titles → fields; a field already taken becomes OTHER (the printed title is kept). */
    internal fun assignFields(titles: List<String>): List<ReportField> = VisionFieldMapping.assign(titles)

    /**
     * Crops the rows across the TABLE's width (7.0.2: not the whole page — the margins only cost resolution), stacks
     * them, scales to at most [MODEL_WIDTH] and packs RGB bytes.
     */
    private fun rgbOf(page: Gray, grid: TableGrid.Grid, ranges: List<IntRange>): Triple<ByteArray, Int, Int> {
        val margin = (page.w / 100).coerceAtLeast(4)
        val left = if (grid.ruled) (grid.columns.minOf { it.first } - margin).coerceAtLeast(0) else 0
        val right = if (grid.ruled) (grid.columns.maxOf { it.last } + 1 + margin).coerceAtMost(page.w) else page.w
        val pad = 3
        val pieces = ranges.map { r -> (r.first - pad).coerceAtLeast(0)..(r.last + pad).coerceAtMost(page.h - 1) }
        val srcH = pieces.sumOf { it.last - it.first + 1 }
        val scale = minOf(1.0, MODEL_WIDTH.toDouble() / (right - left))
        val w = ((right - left) * scale).toInt().coerceAtLeast(16)
        val h = (srcH * scale).toInt().coerceAtLeast(16)
        val out = ByteArray(w * h * 3)
        // Map every output row to its source row across the stacked pieces (area-average horizontally).
        val rowsSrc = IntArray(srcH).also { a -> var k = 0; pieces.forEach { p -> for (y in p) a[k++] = y } }
        for (y in 0 until h) {
            val sy = rowsSrc[minOf(srcH - 1, (y / scale).toInt())]
            for (x in 0 until w) {
                val x0 = left + (x / scale).toInt(); val x1 = minOf(right, left + ((x + 1) / scale).toInt().coerceAtLeast(x0 + 1))
                var sum = 0
                for (sx in x0 until x1) sum += page.data[sy * page.w + sx].toInt() and 0xFF
                val v = (sum / (x1 - x0)).toByte()
                val o = (y * w + x) * 3
                out[o] = v; out[o + 1] = v; out[o + 2] = v
            }
        }
        return Triple(out, w, h)
    }

    /** Decodes with EXIF rotation; long edge ≤ [DECODE_LONG_EDGE] via inSampleSize (bounded memory). */
    internal fun decode(uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // 7.0.1: a bounds-only decode ALWAYS returns null by design (it only fills outWidth/outHeight). 7.0.0 chained
        // that null into `?: return null`, so every photo failed with «تصویر باز نشد». Only a missing stream fails here.
        val stream = resolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DECODE_LONG_EDGE) sample *= 2
        val sampled = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
        } ?: return null
        // 7.0.1: inSampleSize only halves, so a 4000 px photo stayed 4000 px; finish with one filtered scale so the
        // documented bound (long edge ≤ DECODE_LONG_EDGE) really holds and later steps use bounded memory.
        val long = maxOf(sampled.width, sampled.height)
        val bitmap = if (long <= DECODE_LONG_EDGE) sampled else {
            val f = DECODE_LONG_EDGE.toDouble() / long
            Bitmap.createScaledBitmap(sampled, (sampled.width * f).toInt().coerceAtLeast(1), (sampled.height * f).toInt().coerceAtLeast(1), true)
                .also { if (it !== sampled) sampled.recycle() }
        }
        val orientation = runCatching { resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) } }
            .getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    companion object {
        const val DECODE_LONG_EDGE = 3200
        const val WORK_LONG_EDGE = 2400
        /** Width of the strip given to the model: enough for printed digits, bounded vision tokens. */
        /**
         * 7.0.2: 1280 → 1600 (quality first, as the owner asked). On Sepahan page 143 a row is ~48 px tall at the
         * 2400 px working size; at 1280 px across the whole page the digits were ~14 px, now ~19 px across the table.
         * A band (header + 3 rows) stays ≈ 50 × 7 vision tokens, far inside IMAGE_MAX_TOKENS and N_CTX.
         */
        const val MODEL_WIDTH = 1600
        const val BAND_ROWS = 3
        val SYSTEM = VisionPrompts.SYSTEM
    }
}
