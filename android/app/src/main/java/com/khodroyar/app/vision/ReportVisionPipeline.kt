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
 * EXIF rotation → (7.0.4) the page as scanned, or paper detection + perspective rectification when that reads better
 * → gentle enhancement → table lattice (per-row column rules) → digits read WITHOUT the model from templates the page
 * teaches itself (its «ردیف» column) → only the header and the text columns (مبداء/مقصد, one call per group of cells
 * printing the same word) through Qwen3-VL → per-cell values with confidence, box and validation → [ReportRead].
 * No image or value leaves the phone or is logged.
 */
class ReportVisionPipeline(private val context: Context) {
    enum class Stage(val labelFa: String) {
        PREPARE("آماده‌سازی تصویر (چرخش، کادر برگه، صاف‌کردن)"), GRID("پیدا کردن خطوط جدول و ردیف‌ها"),
        LOAD("بارگذاری مدل در حافظه"), HEADER("خواندن عنوان ستون‌ها"), DIGITS("خواندن ارقام (بدون مدل)"),
        TEXT("خواندن مبدأ و مقصد"), ROWS("خواندن ردیف‌ها"), DONE("پایان")
    }

    data class Progress(val stage: Stage, val done: Int = 0, val total: Int = 0, val rowsRead: Int = 0, val detail: String = "")

    /**
     * 7.0.3: how the rows are given to the model.
     *  - [COLUMNS] (default): one column at a time, ≤ [COLUMN_ROWS] cells stacked top to bottom and enlarged; a
     *    wrong cell count is re-read in halves down to single cells, so a value can never slide into another column.
     *  - [BANDS]: the 7.0.2 way (header + 3 whole rows per image), kept for comparison in the diagnostic report.
     */
    enum class ReadMode(val labelFa: String) {
        /**
         * 7.0.4 (default): every digit column (ردیف، تاریخ، کیلومتر، ساعات، عوارض، هتل، غذا، سری …) read by [DigitReader]
         * without the model; the model reads only the header cells and one cell per group of identical text cells.
         * Falls back to [COLUMNS] when the page has no lattice or its row numbers cannot teach every digit 1–9.
         */
        HYBRID("ترکیبی (پیشنهادی)"),
        COLUMNS("ستونی با مدل (۷.۰.۳)"),
        BANDS("ردیفی (۷.۰.۲)"),
    }

    class PipelineException(val userMessage: String) : Exception(userMessage)

    /** [classic] = the model-free reading of the page (7.0.4); null when no usable lattice was found. */
    data class Prepared(val page: Gray, val grid: TableGrid.Grid, val notes: List<String>, val classic: ClassicTable? = null)

    /** Steps 1–4: decode with EXIF, choose the page (as scanned / rectified), enhance, find the table. No model needed. */
    suspend fun prepare(uri: Uri, quarterTurns: Int = 0, diag: VisionDiagnostics? = null, onProgress: (Progress) -> Unit): Prepared {
        onProgress(Progress(Stage.PREPARE))
        val t0 = System.currentTimeMillis()
        val bitmap = decode(uri, diag) ?: throw PipelineException("تصویر باز نشد؛ فایل دیگری انتخاب کنید.")
        val decoded = try { ScannerBitmaps.toGray(bitmap) } finally { bitmap.recycle() }
        // 7.0.1: the user's «چرخش» quarter turns (clockwise) come first; when the user turned the photo, no auto-turn.
        val turns = ((quarterTurns % 4) + 4) % 4
        val source = if (turns == 0) decoded else ImageOps.rotateRightAngle(decoded, turns * 90)
        diag?.step("decode", linkedMapOf("w" to source.w, "h" to source.h, "userQuarterTurns" to turns, "ms" to System.currentTimeMillis() - t0))
        diag?.image("0-source", ScanPipeline.downscaleTo(source, 1400))
        currentCoroutineContext().ensureActive()
        return preparePage(source, turns, diag, onProgress)
    }

    /**
     * 7.0.4: the page is first read AS SCANNED (gentle enhancement only). Perspective rectification is tried only
     * when that page cannot be verified ([ClassicTable.confident]); then the better-scoring page wins. Measured on the
     * owner's pages: rectification cut the Shahrivar 1405 scan to a wrong quad (no table at all) and cost 4 correct
     * cells on Ordibehesht 1404, but a phone photo read far better rectified. Pure (no Android types): JVM-tested.
     */
    internal suspend fun preparePage(source: Gray, turns: Int, diag: VisionDiagnostics?, onProgress: (Progress) -> Unit): Prepared {
        val notes = mutableListOf<String>()
        onProgress(Progress(Stage.GRID))
        // Candidate A: as scanned.
        var t = System.currentTimeMillis()
        val plainEnh = DocumentScanner.variant(source, DocumentScanner.Output.GENTLE)
        val plain = settle(ScanPipeline.downscaleTo(plainEnh.image, WORK_LONG_EDGE), turns)
        val plainClassic = ClassicTable.analyse(plain.page)
        diag?.step("page-as-scanned", linkedMapOf<String, Any?>("w" to plain.page.w, "h" to plain.page.h, "autoTurnedDegrees" to plain.turnedDegrees,
            "enhanceSafe" to plainEnh.safe, "ms" to System.currentTimeMillis() - t) + (plainClassic?.summary()?.mapKeys { "classic." + it.key } ?: mapOf("classic" to "no lattice")))
        currentCoroutineContext().ensureActive()
        if (plainClassic != null && plainClassic.confident) {
            diag?.log("PREP", "صفحه همان‌طور که اسکن/عکاسی شده خوانده می‌شود (صاف‌کردن لازم نشد): ${plainClassic.datesOrdered}/${plainClassic.datesInked} تاریخ معتبر و مرتب")
            return finish(plain, plainClassic, plainEnh, notes, diag)
        }
        // Candidate B: paper detection + perspective rectification (the 7.0.3 chain).
        onProgress(Progress(Stage.PREPARE, detail = "صاف‌کردن برگه"))
        t = System.currentTimeMillis()
        val detection = DocumentScanner.detect(source)
        diag?.step("paper", linkedMapOf("found" to detection.found, "clipped" to detection.clipped,
            "quadX" to detection.quad.x.map { it.toDouble() }, "quadY" to detection.quad.y.map { it.toDouble() },
            "confidence" to detection.confidence.map { it.toDouble() }, "reason" to detection.reasonFa, "ms" to detection.elapsedMs))
        val rectifiedResult = DocumentScanner.rectify(source, detection.quad)
        diag?.step("rectify", linkedMapOf("ok" to (rectifiedResult != null), "w" to rectifiedResult?.page?.w, "h" to rectifiedResult?.page?.h,
            "notes" to rectifiedResult?.notesFa.orEmpty(), "ms" to (rectifiedResult?.elapsedMs ?: 0L)))
        currentCoroutineContext().ensureActive()
        val rect = rectifiedResult?.page?.let { r ->
            val enh = DocumentScanner.variant(r, DocumentScanner.Output.GENTLE)
            val settled = settle(ScanPipeline.downscaleTo(enh.image, WORK_LONG_EDGE), turns)
            Triple(settled, ClassicTable.analyse(settled.page), enh)
        }
        rect?.let { (settled, classic, _) ->
            diag?.step("page-rectified", linkedMapOf<String, Any?>("w" to settled.page.w, "h" to settled.page.h, "autoTurnedDegrees" to settled.turnedDegrees,
                "ms" to System.currentTimeMillis() - t) + (classic?.summary()?.mapKeys { "classic." + it.key } ?: mapOf("classic" to "no lattice")))
        }
        val rectClassic = rect?.second
        val useRect = rect != null && when {
            rectClassic == null -> plainClassic == null && rect.first.grid != null
            plainClassic == null -> true
            else -> rectClassic.score > plainClassic.score
        }
        diag?.log("PREP", "انتخاب صفحه: " + (if (useRect) "صاف‌شده" else "همان‌طور که اسکن شده") +
            " (امتیاز بدون صاف‌کردن ${plainClassic?.score ?: "-"} · صاف‌شده ${rectClassic?.score ?: "-"})")
        return if (useRect) {
            if (!detection.found) notes += "کادر برگه پیدا نشد؛ کل تصویر استفاده شد."
            finish(rect.first, rectClassic, rect.third, notes, diag)
        } else {
            finish(plain, plainClassic, plainEnh, notes, diag)
        }
    }

    private fun settle(scaled: Gray, turns: Int): PageOrientation.Result =
        if (turns == 0) PageOrientation.settle(scaled) else PageOrientation.Result(scaled, TableGrid.detect(scaled), 0)

    private fun finish(settled: PageOrientation.Result, classic: ClassicTable?, enhanced: DocumentScanner.Variant, notes: MutableList<String>,
        diag: VisionDiagnostics?): Prepared {
        if (!enhanced.safe) notes += enhanced.reasonFa
        diag?.step("orientation", linkedMapOf("autoTurnedDegrees" to settled.turnedDegrees, "latticeFound" to (classic != null), "gridFound" to (settled.grid != null)))
        if (settled.turnedDegrees != 0) notes += "برگه به پهلو عکاسی شده بود؛ خودکار ${settled.turnedDegrees}° چرخانده شد. اگر وارونه است، دکمهٔ «چرخش» را بزنید."
        val page = settled.page
        diag?.image("1-page", page)
        // The lattice (per-row columns) when there is one; otherwise the 7.0.3 straight grid.
        val grid = classic?.lattice?.toGrid() ?: settled.grid
            ?: throw PipelineException("جدولی در تصویر پیدا نشد. عکس را صاف، روشن و از کل برگه بگیرید؛ اگر برگه کج یا به پهلوست، «چرخش» را بزنید.")
        diag?.grid(page, grid)
        if (classic != null) diag?.step("classic", classic.summary())
        if (!grid.ruled) notes += "خطوط ستون‌ها پیدا نشد؛ ستون‌ها را مدل تشخیص می‌دهد و همهٔ ردیف‌ها نیاز به بازبینی دارند."
        if (classic != null && !classic.ready) notes += "شماره‌های ردیف برای یادگرفتن ارقام کافی نبود؛ ارقام هم با مدل خوانده می‌شوند (کندتر)."
        notes.forEach { diag?.log("NOTE", it) }
        return Prepared(page, grid, notes, classic)
    }

    /** One model call, recorded in the diagnostic report, failing with a Persian message on engine errors. */
    private fun ask(session: Lazy<VisionSession>, diag: VisionDiagnostics?, kind: String, label: String, image: Gray,
        prompt: String, maxTokens: Int): Pair<VisionSession.Output, Int> {
        val out = session.value.run(VisionCrops.rgb(image), image.w, image.h, SYSTEM, prompt, maxTokens)
        val id = diag?.call(kind, label, image, SYSTEM, prompt, maxTokens, out.ok, out.error, out.text, out.pieces, out.probs,
            out.encodeMs, out.generateMs, out.promptTokens) ?: 0
        failIfNeeded(out)
        return out to id
    }

    /** Pixel span of column [c] (of grid row [rowIndex]) plus a small margin, so a Persian zero next to the line is inside. */
    private fun columnSpan(page: Gray, grid: TableGrid.Grid, c: Int, rowIndex: Int = 0): IntRange {
        val col = grid.column(rowIndex, c)
        val m = (page.w / 400).coerceAtLeast(2)
        return (col.first - m).coerceAtLeast(0)..(col.last + m).coerceAtMost(page.w - 1)
    }

    /**
     * Steps 5–9: header + rows, validation, JSON-ready result. 7.0.6: [session] is opened (the model loaded) only when
     * the first model call is really needed — a page whose titles and words are all in [memory] reads without it.
     */
    /**
     * [recentTemplate] = the most recent confirmed form; [templateFor] (7.1.2) = the confirmed form with a given column count,
     * so a 10-column (1403) and an 11-column (1405) form each reuse their own titles. Without a template for this
     * column count the most recent one is still compared, which reports the changed column count.
     */
    suspend fun read(prepared: Prepared, session: Lazy<VisionSession>, recentTemplate: ReportTemplate?, mode: ReadMode = ReadMode.HYBRID,
        diag: VisionDiagnostics? = null, memory: GlyphMemory? = null, templateFor: ((Int) -> ReportTemplate?)? = null,
        onProgress: (Progress) -> Unit): ReportRead {
        val started = System.currentTimeMillis()
        val page = prepared.page; val grid = prepared.grid
        val headerRow = grid.rows.first()
        val dataRows = grid.rows.drop(1)
        if (dataRows.isEmpty()) throw PipelineException("فقط یک ردیف در جدول پیدا شد.")
        val columns = grid.columns.size
        val template = templateFor?.invoke(columns)?.takeIf { it.columns == columns } ?: recentTemplate
        val classic = prepared.classic?.takeIf { it.ready && it.lattice.columns == columns && it.lattice.rows.size == grid.rows.size }
        val effectiveMode = when {
            !grid.ruled -> ReadMode.BANDS
            mode == ReadMode.HYBRID && classic == null -> ReadMode.COLUMNS
            else -> mode
        }
        diag?.log("READ", "روش: ${effectiveMode.labelFa}" + when {
            effectiveMode == mode -> ""
            !grid.ruled -> " (جدول بدون خط ستون؛ روش ستونی ممکن نیست)"
            else -> " (ارقام بدون مدل ممکن نشد: " + (prepared.classic?.let { "شماره‌های ردیف ${it.reader.calibration?.let { c -> "${c.rowsMatched}/${c.rowsTotal}" } ?: "-"}، ارقام بی‌نمونه ${it.reader.calibration?.digitsMissing?.joinToString("") ?: "همه"}" } ?: "جدول شبکه‌ای پیدا نشد") + ")"
        })
        val dataHeights = dataRows.map { it.last - it.first + 1 }

        // Header: reuse the saved template's titles when the structure is the same; otherwise read them.
        val sameAsTemplate = template != null && grid.ruled &&
            TemplateDiff.compare(template, columns, grid.columnSignature(), null).same
        val headers: List<String> = when {
            sameAsTemplate -> template.headers.also { diag?.log("HEADER", "عنوان‌ها از قالب ذخیره‌شده: " + it.joinToString(" | ")) }
            grid.ruled -> {
                // 7.0.3: ONE header cell per call. The whole-header call of 7.0.2 answered left-to-right on the real page.
                // 7.0.6: a title already read on an earlier page of this form comes from the memory (no call; ~3 s each).
                val headerInk = (0 until columns).map { c ->
                    classic?.reader?.cell(0, c)?.takeIf { it.count() > 0 }?.let { TextColumnClusters.signature(it) }
                }
                var fromMemory = 0
                (0 until columns).map { c ->
                    currentCoroutineContext().ensureActive()
                    onProgress(Progress(Stage.HEADER, c, columns, 0, "ستون ${c + 1} از $columns"))
                    val slot = GlyphMemory.headerSlot(c, columns)
                    memory?.lookup(GlyphMemory.Kind.HEADER, slot, headerInk[c])?.let { hit ->
                        fromMemory++
                        diag?.log("HEADER", "عنوان ستون ${c + 1} از حافظه: «${hit.text}» (شباهت ${"%.2f".format(hit.similarity)}${if (hit.user) "، تأییدشده" else ""})")
                        return@map hit.text
                    }
                    val span = columnSpan(page, grid, c, 0)
                    val scale = VisionCrops.scaleFor(dataHeights, span.last - span.first + 1, headerRow.last - headerRow.first + 1 + 2 * VisionCrops.PAD)
                    val img = VisionCrops.stack(page, span, listOf(headerRow), scale)
                    val (out, id) = ask(session, diag, "header", "عنوان ستون ${c + 1} (از راست)", img, VisionPrompts.headerCell(), 48)
                    val title = VisionOutputParser.single(out.text)?.text?.trim().orEmpty()
                    diag?.verdict(id, "عنوان ستون ${c + 1}: «$title»")
                    memory?.remember(GlyphMemory.Kind.HEADER, slot, headerInk[c], title, 1f, user = false)
                    title
                }.also { if (memory != null) diag?.meta("headersFromMemory", fromMemory) }
            }
            else -> {
                onProgress(Progress(Stage.HEADER))
                val (rgb, w, h) = rgbOf(page, grid, listOf(headerRow))
                val img = Gray(w, h, ByteArray(w * h) { rgb[it * 3] })
                val (out, id) = ask(session, diag, "header", "ردیف عنوان (کامل)", img, VisionPrompts.header(null), 160)
                (VisionOutputParser.headers(out.text)?.map { it.trim() } ?: List(columns) { "" }).also { diag?.verdict(id, "${it.size} عنوان") }
            }
        }
        val effectiveColumns = if (grid.ruled) columns else headers.size.coerceAtLeast(1)
        val titles = (0 until effectiveColumns).map { headers.getOrElse(it) { "" } }
        val fields = assignFields(titles)
        diag?.log("HEADER", "نگاشت: " + titles.zip(fields).joinToString(" | ") { (t, f) -> "${t.ifBlank { "—" }}→${f.name}" })
        val templateNote = if (template != null) TemplateDiff.compare(template, columns, grid.columnSignature(), headers).note else ""

        val totals = ArrayList<ReportTotals.Column>()
        val rows = when (effectiveMode) {
            ReadMode.HYBRID -> readHybrid(page, grid, classic!!, dataRows, session, titles, fields, diag, memory, totals, onProgress)
            ReadMode.COLUMNS -> readByColumns(page, grid, dataRows, session, titles, fields, diag, onProgress)
            ReadMode.BANDS -> readByBands(page, grid, headerRow, dataRows, session, effectiveColumns, titles, fields, diag, onProgress)
        }
        onProgress(Progress(Stage.DONE, 1, 1, rows.size))
        // 7.0.2: confident-but-impossible answers (a value repeated across columns, a date outside the date column, a
        // column title copied, row numbers or dates out of order) become unreadable / needs-review, never trusted.
        val kept = VisionRowSanity.checkAll(rows)
            .filterNot { r -> r.issue.isEmpty() && r.cells.all { it.empty } } // fully blank printed rows
            .mapIndexed { i, r -> r.copy(index = i + 1) }
        return ReportRead(titles, fields, kept, grid.ruled, templateNote, elapsedMs = System.currentTimeMillis() - started, totals = totals)
            .also { diag?.result(it) }
    }

    /** 7.0.2 band read: header + ≤ [BAND_ROWS] rows per image, every cell of a row in one answer. */
    private suspend fun readByBands(page: Gray, grid: TableGrid.Grid, headerRow: IntRange, dataRows: List<IntRange>, session: Lazy<VisionSession>,
        effectiveColumns: Int, titles: List<String>, fields: List<ReportField>, diag: VisionDiagnostics?, onProgress: (Progress) -> Unit): List<ReportRowRead> {
        val rows = mutableListOf<ReportRowRead>()
        val bands = dataRows.chunked(BAND_ROWS)
        bands.forEachIndexed { b, band ->
            currentCoroutineContext().ensureActive()
            onProgress(Progress(Stage.ROWS, b, bands.size, rows.size, "بخش ${b + 1} از ${bands.size}"))
            val (rgb, w, h) = rgbOf(page, grid, listOf(headerRow) + band)
            val img = Gray(w, h, ByteArray(w * h) { rgb[it * 3] })
            val (out, id) = ask(session, diag, "band", "ردیف‌های ${rows.size + 1} تا ${rows.size + band.size}", img,
                VisionPrompts.rows(band.size, effectiveColumns, titles), 120 + band.size * effectiveColumns * 14)
            val parsed = VisionOutputParser.rows(out.text)
            diag?.verdict(id, if (parsed == null) "JSON خوانده نشد" else "${parsed.size} ردیف (انتظار ${band.size}) · خانه‌ها: " +
                parsed.joinToString(",") { it.size.toString() } + " (انتظار $effectiveColumns)")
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
        return rows
    }

    /**
     * 7.0.3 column read. For each column, ≤ [COLUMN_ROWS] cells at a time are stacked and enlarged; cells with no ink
     * at all are blank without asking the model. When the answer has a different number of cells than asked, the
     * group is split in halves and re-read, down to single cells — values are never shifted between rows or columns.
     */
    private suspend fun readByColumns(page: Gray, grid: TableGrid.Grid, dataRows: List<IntRange>, session: Lazy<VisionSession>,
        titles: List<String>, fields: List<ReportField>, diag: VisionDiagnostics?, onProgress: (Progress) -> Unit): List<ReportRowRead> {
        val columns = grid.columns.size
        val mask = TableGrid.threshold(page)
        val values = Array(dataRows.size) { arrayOfNulls<VisionOutputParser.Value>(columns) }
        val failed = Array(dataRows.size) { arrayOfNulls<String>(columns) }
        val heights = dataRows.map { it.last - it.first + 1 }
        val groups = dataRows.indices.chunked(COLUMN_ROWS)
        val total = columns * groups.size
        var done = 0
        var blanks = 0

        suspend fun readCells(c: Int, idx: List<Int>) {
            if (idx.isEmpty()) return
            currentCoroutineContext().ensureActive()
            // 7.0.4: each row's own column span (the rules of a scanned sheet bend), stitched into one strip.
            val (strip, stripRows) = VisionCrops.stitch(page, idx.map { columnSpan(page, grid, c, it + 1) }, idx.map { dataRows[it] })
            val span = 0 until strip.w
            val stackedH = VisionCrops.pieces(strip, stripRows).sumOf { it.last - it.first + 1 }
            val scale = VisionCrops.scaleFor(heights, strip.w, stackedH)
            val img = VisionCrops.stack(strip, span, stripRows, scale)
            val title = titles.getOrElse(c) { "" }
            val label = "ستون ${c + 1} «${title.ifBlank { "—" }}» · ردیف " + if (idx.size == 1) "${idx[0] + 1}" else "${idx.first() + 1} تا ${idx.last() + 1}"
            if (idx.size == 1) {
                val (out, id) = ask(session, diag, "cell", label, img, VisionPrompts.cell(title), 48)
                val lit = VisionOutputParser.single(out.text)
                if (lit == null) { failed[idx[0]][c] = "پاسخ مدل برای این خانه قابل خواندن نبود"; diag?.verdict(id, "پاسخ قابل خواندن نبود") }
                else { values[idx[0]][c] = VisionOutputParser.Value(lit.text, out.tokenMap.minProb(lit.start, lit.end)); diag?.verdict(id, "«${lit.text}»") }
                return
            }
            val (out, id) = ask(session, diag, "column", label, img, VisionPrompts.column(idx.size, title), 32 + idx.size * 24)
            val lits = VisionOutputParser.column(out.text)
            if (lits != null && lits.size == idx.size) {
                val map = out.tokenMap
                VisionOutputParser.values(lits, map).forEachIndexed { k, v -> values[idx[k]][c] = v }
                diag?.verdict(id, "${lits.size} مقدار (درست)")
                return
            }
            diag?.verdict(id, (if (lits == null) "JSON خوانده نشد" else "${lits.size} مقدار به‌جای ${idx.size}") + " → دوباره در دو نیمه")
            val half = (idx.size + 1) / 2
            readCells(c, idx.take(half))
            readCells(c, idx.drop(half))
        }

        for (c in 0 until columns) {
            for (g in groups) {
                onProgress(Progress(Stage.ROWS, done, total, 0, "ستون ${c + 1} از $columns «${titles.getOrElse(c) { "" }.ifBlank { "—" }}» · ردیف ${g.first() + 1} تا ${g.last() + 1}"))
                val inked = g.filter { r -> VisionCrops.ink(mask, page.w, dataRows[r], grid.column(r + 1, c)) > 0 }
                for (r in g) if (r !in inked) { values[r][c] = VisionOutputParser.Value("", 1f); blanks++ }
                readCells(c, inked)
                done++
            }
        }
        diag?.log("ROWS", "$blanks خانه بدون هیچ جوهر (خالی، بدون مدل)")
        return dataRows.mapIndexed { r, range ->
            val row = buildRow(r + 1, values[r].toList(), columns, titles, fields, grid, range, "", gridRow = r + 1)
            row.copy(cells = row.cells.mapIndexed { c, cell -> failed[r][c]?.let { cell.copy(issue = it, needsReview = true, readable = false) } ?: cell })
        }
    }

    /**
     * 7.0.4 hybrid read. Digit columns: [DigitReader] (no model; < 1 s for the whole page on the sandbox JVM — not
     * measured on a phone). Text columns: [TextColumnClusters] groups the rows printing the same word and the model reads
     * ONE cell per group; blank cells are blank without the model. Every classical value keeps its template margin in
     * the diagnostic report; a margin below [LOW_MARGIN] (two digits looked alike) is shown for review.
     */
    private suspend fun readHybrid(page: Gray, grid: TableGrid.Grid, classic: ClassicTable, dataRows: List<IntRange>, session: Lazy<VisionSession>,
        titles: List<String>, fields: List<ReportField>, diag: VisionDiagnostics?, memory: GlyphMemory?, totalsOut: MutableList<ReportTotals.Column>,
        onProgress: (Progress) -> Unit): List<ReportRowRead> {
        val columns = grid.columns.size
        val reader = classic.reader
        val values = Array(dataRows.size) { arrayOfNulls<VisionOutputParser.Value>(columns) }
        val failed = Array(dataRows.size) { arrayOfNulls<String>(columns) }
        val review = Array(dataRows.size) { arrayOfNulls<String>(columns) }
        val heights = dataRows.map { it.last - it.first + 1 }
        // Digit or text column by the SHAPE of the ink (not by the titles the model read — it misspells them).
        val shapes = (0 until columns).map { reader.digitShape(it) }
        val digitCols = (0 until columns).filter { c ->
            val (like, inked) = shapes[c]
            c == reader.rowColumn || c == classic.dateColumn || inked == 0 || like >= DIGIT_SHAPE_SHARE * inked
        }
        val textCols = (0 until columns).filter { it !in digitCols }
        diag?.step("columnKinds", linkedMapOf("digitLikeOfInked" to shapes.map { "${it.first}/${it.second}" }, "share" to DIGIT_SHAPE_SHARE,
            "titlesSayNumber" to (0 until columns).filter { isDigitColumn(fields[it], titles[it]) }.map { it + 1 }))
        (0 until columns).filter { (it in digitCols) != isDigitColumn(fields[it], titles[it]) && it != reader.rowColumn && it != classic.dateColumn }
            .forEach { c -> diag?.log("READ", "ستون ${c + 1} «${titles[c].ifBlank { "—" }}»: عنوان و شکل جوهر هم‌خوان نیستند؛ شکل جوهر ملاک شد (${shapes[c].first}/${shapes[c].second} شبیه رقم)") }
        diag?.log("READ", "ستون‌های رقمی بدون مدل: " + digitCols.joinToString(" ") { "${it + 1}«${titles[it].ifBlank { "—" }}»" } +
            " · ستون‌های متنی با مدل: " + textCols.joinToString(" ") { "${it + 1}«${titles[it].ifBlank { "—" }}»" }.ifEmpty { "ندارد" })

        // ---- digits, no model
        val started = System.currentTimeMillis()
        val cellsLog = ArrayList<List<Any?>>()
        digitCols.forEachIndexed { k, c ->
            currentCoroutineContext().ensureActive()
            onProgress(Progress(Stage.DIGITS, k, digitCols.size, 0, "ستون ${c + 1} «${titles[c].ifBlank { "—" }}»"))
            val date = c == classic.dateColumn || fields[c] == ReportField.DATE
            var blank = 0; var low = 0; var unread = 0; var repaired = 0
            val reads = dataRows.indices.map { r -> if (reader.cell(r + 1, c).count() == 0) null else reader.read(r + 1, c, date) }
            // 7.0.5: the column's own agreement repairs what one cell got wrong (see DigitRepair).
            val dateFixes = if (date) DigitRepair.dates(reads.map { it?.text }) else null
            val cal = reader.calibration
            for (r in dataRows.indices) {
                val lr = r + 1
                val read = reads[r]
                if (read == null) { values[r][c] = VisionOutputParser.Value("", 1f); blank++; continue }
                cellsLog += listOf(lr, c + 1, read.text, read.margin?.let { Math.round(it * 10000) / 10000.0 })
                if (read.text.isEmpty()) {
                    failed[r][c] = "روی خانه علامت یا مهر هست و رقمی تشخیص داده نشد"; unread++; continue
                }
                val m = read.margin
                var text = read.text
                var note: String? = null
                when {
                    dateFixes != null -> dateFixes[r]?.let { f -> text = f.text; note = f.review; if (f.how != DigitRepair.How.KEPT) repaired++ }
                    c == reader.rowColumn && cal != null ->
                        DigitRepair.rowNumber(text, lr + cal.offset, cal.rowsMatched, cal.rowsTotal)?.let { text = it; repaired++ }
                    else -> DigitRepair.zeros(text).let { if (it != text) { text = it; repaired++ } }
                }
                if (text != read.text) diag?.log("REPAIR", "ستون ${c + 1} ردیف $lr: «${read.text}» → «$text»")
                values[r][c] = VisionOutputParser.Value(text, when { m == null -> 0.95f; m >= LOW_MARGIN -> 0.9f; else -> 0.45f })
                if (m != null && m < LOW_MARGIN) { review[r][c] = "دو رقم این خانه به هم شبیه بودند؛ بازبینی کنید"; low++ }
                if (note != null) review[r][c] = note
                if (!date && text.length > 1 && text.startsWith("0")) review[r][c] = "عدد با صفر شروع شده؛ احتمالاً یک نقطه یا لکه هم خوانده شده"
                // 7.0.7: a punch hole / blot touching the number swallows a digit with it (Mordad «1639» → «639»).
                if (review[r][c] == null && c != reader.rowColumn && reader.blotted(lr, c)) review[r][c] = BLOT_NOTE
                if (review[r][c] != null && (m == null || m >= LOW_MARGIN)) low++
                if (c == reader.rowColumn && cal != null && text != (lr + cal.offset).toString()) {
                    review[r][c] = "شمارهٔ ردیف با ترتیب نمی‌خواند (انتظار ${lr + cal.offset})"
                }
            }
            if (!date && c != reader.rowColumn) for (r in DigitRepair.repeats(dataRows.indices.map { values[it][c]?.text })) {
                if (review[r][c] == null && failed[r][c] == null) { review[r][c] = "این عدد در ردیف دیگری از همین ستون هم خوانده شد (ستون اعداد یکتا)؛ بازبینی کنید"; low++ }
            }
            diag?.log("DIGITS", "ستون ${c + 1} «${titles[c].ifBlank { "—" }}»: ${dataRows.size - blank} خانه خوانده شد · $blank خالی · " +
                "$low برای بازبینی (شباهت دو رقم <${LOW_MARGIN}، تاریخ نامعتبر یا خارج از ترتیب، صفر ابتدای عدد) · $unread بدون رقم قابل‌تشخیص · $repaired با هم‌خوانی ستون اصلاح شد")
        }
        diag?.step("digits", linkedMapOf("columns" to digitCols.map { it + 1 }, "ms" to System.currentTimeMillis() - started,
            "lowMargin" to LOW_MARGIN, "cells" to cellsLog))

        // ---- 7.0.7: the sheet's «جمع» row is not a trip; its sums check the columns (see ReportTotals)
        val numberCols = digitCols.filter { it != reader.rowColumn && it != classic.dateColumn }
        val digitTexts = dataRows.indices.map { r -> (0 until columns).map { c -> if (c in digitCols && failed[r][c] == null) values[r][c]?.text else null } }
        val totalsRow = ReportTotals.find(digitTexts, reader.rowColumn, classic.dateColumn, numberCols)
        if (totalsRow != null) {
            totalsOut += ReportTotals.columns(digitTexts, totalsRow, numberCols)
            diag?.log("TOTALS", "ردیف ${totalsRow + 1} ردیف «جمع» برگه است (بدون شماره و تاریخ؛ جمع ستون‌ها) و جزو ردیف‌ها نیست: " +
                totalsOut.joinToString(" · ") { t -> "ستون ${t.column + 1}=${t.printed}" })
        }

        // ---- text columns: one model call per group of identical cells
        val plans = textCols.map { c -> c to TextColumnClusters.group(grid.rows.size) { lr -> if (lr - 1 == totalsRow) GlyphOps.Mask(1, 1) else reader.cell(lr, c) } }
        val total = plans.sumOf { (_, g) -> g.groups.size + g.tiny.size }
        var done = 0
        // 7.0.6: every text cell's own ink signature (kept on the cell: a confirmed table teaches the memory) and the
        // groups whose answer came from the model (remembered after the spelling merge below).
        val glyphs = Array(dataRows.size) { arrayOfNulls<TextColumnClusters.Signature>(columns) }
        for (c in textCols) for (r in dataRows.indices) if (r != totalsRow) glyphs[r][c] = reader.cell(r + 1, c).takeIf { it.count() > 0 }?.let { TextColumnClusters.signature(it) }
        val asked = ArrayList<Pair<Int, Int>>() // (column, representative grid row)
        var remembered = 0
        for ((c, plan) in plans) {
            val title = titles[c]
            plan.blank.forEach { lr -> values[lr - 1][c] = VisionOutputParser.Value("", 1f) }
            diag?.log("TEXT", "ستون ${c + 1} «${title.ifBlank { "—" }}»: ${plan.groups.size} گروه · ${plan.tiny.size} خانهٔ کم‌جوهر · ${plan.blank.size} خالی · " +
                "گروه‌ها: " + plan.groups.joinToString(" ") { g -> g.rows.joinToString(",", "[", "]") })
            val units = plan.groups.map { it.rows } + plan.tiny.map { listOf(it) }
            for (members in units) {
                currentCoroutineContext().ensureActive()
                onProgress(Progress(Stage.TEXT, done, total, 0, "ستون ${c + 1} «${title.ifBlank { "—" }}» · گروه ${done + 1} از $total"))
                val rep = members.first()
                val hit = memory?.lookup(GlyphMemory.Kind.TEXT, 0, glyphs[rep - 1][c])
                if (hit != null) {
                    val v = VisionOutputParser.Value(hit.text, hit.confidence)
                    members.forEach { lr -> values[lr - 1][c] = v }
                    diag?.log("TEXT", "ستون ${c + 1} ردیف $rep از حافظه: «${hit.text}» → ${members.size} ردیف (شباهت ${"%.2f".format(hit.similarity)}${if (hit.user) "، تأییدشده" else ""})")
                    remembered++; done++
                    continue
                }
                val span = columnSpan(page, grid, c, rep)
                val row = grid.rows[rep]
                val scale = VisionCrops.scaleFor(heights, span.last - span.first + 1, row.last - row.first + 1 + 2 * VisionCrops.PAD)
                val img = VisionCrops.stack(page, span, listOf(row), scale)
                val label = "ستون ${c + 1} «${title.ifBlank { "—" }}» · ردیف $rep" + if (members.size > 1) " (برای ${members.size} ردیف: ${members.joinToString(",")})" else ""
                val (out, id) = ask(session, diag, "group", label, img, VisionPrompts.cell(title), 48)
                val lit = VisionOutputParser.single(out.text)
                if (lit == null) {
                    members.forEach { lr -> failed[lr - 1][c] = "پاسخ مدل برای این خانه قابل خواندن نبود" }
                    diag?.verdict(id, "پاسخ قابل خواندن نبود")
                } else {
                    val v = VisionOutputParser.Value(lit.text, out.tokenMap.minProb(lit.start, lit.end))
                    members.forEach { lr -> values[lr - 1][c] = v }
                    diag?.verdict(id, "«${lit.text}» → ${members.size} ردیف")
                    asked += c to rep
                }
                done++
            }
        }
        // 7.0.5: one spelling per word across the text columns (the model read «اصلهان» for some groups of «اصفهان»).
        if (textCols.isNotEmpty()) {
            val rowsOf = HashMap<String, Int>()
            for (r in dataRows.indices) for (c in textCols) values[r][c]?.text?.takeIf { it.isNotBlank() }?.let { rowsOf[it] = (rowsOf[it] ?: 0) + 1 }
            val fixes = TextVocabulary.merge(rowsOf)
            if (fixes.isNotEmpty()) {
                val best = HashMap<String, Float>()
                for (r in dataRows.indices) for (c in textCols) values[r][c]?.let { v -> best[v.text] = maxOf(best[v.text] ?: 0f, v.confidence) }
                for (r in dataRows.indices) for (c in textCols) {
                    val v = values[r][c] ?: continue
                    val to = fixes[v.text] ?: continue
                    values[r][c] = VisionOutputParser.Value(to, maxOf(v.confidence, best[to] ?: 0f))
                }
                fixes.forEach { (a, b) -> diag?.log("REPAIR", "متن «$a» (${rowsOf[a]} ردیف) → «$b»") }
            }
        }
        if (memory != null) {
            for ((c, rep) in asked) values[rep - 1][c]?.let { v -> memory.remember(GlyphMemory.Kind.TEXT, 0, glyphs[rep - 1][c], v.text, v.confidence, user = false) }
            diag?.meta("textFromMemory", remembered)
            if (textCols.isNotEmpty()) diag?.log("TEXT", "حافظهٔ خواندن: $remembered گروه بدون مدل · ${asked.size} گروه با مدل · ${memory.size} مورد در حافظه (${memory.confirmedCount} تأییدشده)")
        }
        return dataRows.mapIndexedNotNull { r, range ->
            if (r == totalsRow) return@mapIndexedNotNull null
            val row = buildRow(r + 1, values[r].toList(), columns, titles, fields, grid, range, "", gridRow = r + 1)
            row.copy(cells = row.cells.mapIndexed { c, plain ->
                val cell = glyphs[r][c]?.let { plain.copy(glyph = it) } ?: plain
                failed[r][c]?.let { cell.copy(issue = it, needsReview = true, readable = false) }
                    ?: review[r][c]?.let { cell.copy(issue = cell.issue.ifEmpty { it }, needsReview = true) } ?: cell
            })
        }
    }

    /** Columns whose cells are printed digits (read by [DigitReader]); everything else is text for the model. */
    internal fun isDigitColumn(field: ReportField, title: String): Boolean =
        field in setOf(ReportField.ROW, ReportField.DATE, ReportField.KM, ReportField.HOURS, ReportField.AMOUNT) ||
            ReportField.expectsNumber(field, title)

    private fun failIfNeeded(out: VisionSession.Output) {
        if (out.ok) return
        throw PipelineException(when (out.error) {
            "cancelled" -> "خواندن متوقف شد."
            "out_of_memory" -> "حافظه هنگام خواندن تمام شد؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید."
            "context_too_small" -> "این بخش از تصویر برای مدل بزرگ است؛ عکس را نزدیک‌تر بگیرید."
            else -> "مدل نتوانست این بخش را بخواند (${out.error})."
        })
    }

    private fun buildRow(index: Int, values: List<VisionOutputParser.Value?>?, columns: Int, titles: List<String>, fields: List<ReportField>,
        grid: TableGrid.Grid, range: IntRange, issue: String, gridRow: Int = index): ReportRowRead {
        val cells = (0 until columns).map { c ->
            val v = values?.getOrNull(c)
            val box = if (grid.ruled && c < grid.columns.size) grid.box(range, grid.column(gridRow, c)) else grid.rowBox(range)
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
    internal fun decode(uri: Uri, diag: VisionDiagnostics? = null): Bitmap? {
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
        diag?.step("file", linkedMapOf("originalW" to bounds.outWidth, "originalH" to bounds.outHeight, "mime" to bounds.outMimeType,
            "inSampleSize" to sample, "decodedW" to bitmap.width, "decodedH" to bitmap.height, "exifOrientation" to orientation))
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
        /** 7.0.3: cells of one column per model call (then halves, then single cells when the count is wrong). */
        const val COLUMN_ROWS = 10
        /**
         * 7.0.4: template margin below which a classical digit is shown for review. Measured on the three test pages
         * read end to end by this code from the original images (960 numeric cells, 24 wrong): margin < 0.05 together
         * with the two format rules of [readHybrid] (impossible date, number with a leading zero) flags 12 of the 24
         * wrong cells and 69 of the 936 correct ones. A weak signal — a review hint only, never a reason to drop a value.
         */
        const val LOW_MARGIN = 0.05
        /** 7.0.7: review note of a digit cell with a punch hole or blot on it ([DigitReader.blotted]). */
        const val BLOT_NOTE = "روی این خانه لکه یا جای سوراخ پانچ هست؛ ممکن است رقمی از عدد پاک شده باشد. با برگه مقایسه کنید"
        /** 7.0.4: a column is read as digits when at least this share of its inked cells look like digits ([DigitReader.digitShape]). */
        const val DIGIT_SHAPE_SHARE = 0.8
        val SYSTEM = VisionPrompts.SYSTEM
    }
}
