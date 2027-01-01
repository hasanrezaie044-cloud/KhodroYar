package com.khodroyar.app.vision

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khodroyar.app.core.jalali.Jalali
import com.khodroyar.app.core.rates.ServiceType
import com.khodroyar.app.data.db.ServiceEntity
import com.khodroyar.app.data.repo.AppRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State of «گزارش‌خوان هوشمند آفلاین». The model is loaded only inside [read] and freed in its `finally`;
 * [release] (screen left / ViewModel cleared) cancels and frees immediately. App records change only via
 * [insertFromReport] / [applyKm], both called after an explicit confirmation dialog.
 */
class VisionReportViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = AppRepository(app)
    private val store = VisionModelStore(app)
    private val templates = ReportTemplateStore(app)
    /** 7.0.6 «حافظهٔ خواندن»: titles and words of earlier pages (see [GlyphMemory]); private app storage only. */
    private val memoryStore = GlyphMemoryStore(java.io.File(app.filesDir, "vision/glyph-memory.txt"))
    /** Entries in the reading memory (all / confirmed by the user), shown on the screen with a clear button. */
    var memoryEntries by mutableStateOf(0); private set
    var memoryConfirmed by mutableStateOf(0); private set
    private val pipeline = ReportVisionPipeline(app)

    var image by mutableStateOf<Uri?>(null); private set
    /** 7.0.1: the user's clockwise quarter turns of the photo («چرخش»); 0 lets the reader turn a sideways sheet itself. */
    var quarterTurns by mutableStateOf(0); private set
    var progress by mutableStateOf<ReportVisionPipeline.Progress?>(null); private set
    var message by mutableStateOf(""); private set
    var notes by mutableStateOf<List<String>>(emptyList()); private set
    var result by mutableStateOf<ReportRead?>(null); private set
    var confirmed by mutableStateOf(false); private set
    var comparison by mutableStateOf<VisionReportComparison.Result?>(null); private set
    var lastStats by mutableStateOf(""); private set
    /** Column boundaries of the last ruled page (saved as the template on confirmation). */
    var signature by mutableStateOf<List<Float>?>(null); private set

    /** How the page is read (see [ReportVisionPipeline.ReadMode]); 7.0.4: HYBRID by default. */
    var mode by mutableStateOf(ReportVisionPipeline.ReadMode.HYBRID)
    /** 7.0.3 «گزارش عیب‌یابی»: live lines of the current/last read (on screen) and its recorder (for the export). */
    val diagnosticLines = mutableStateListOf<String>()
    var diagnostics by mutableStateOf<VisionDiagnostics?>(null); private set
    var exporting by mutableStateOf(false); private set

    /**
     * 7.3.0: the prepared page as read (cell boxes are relative to it) — shown under the laser while reading, as the
     * «عکس» view of the form review and as the crop of each cell in the edit sheet. UI only; the reader never sees it.
     */
    var pageBitmap by mutableStateOf<android.graphics.Bitmap?>(null); private set
    /** 7.3.0: rows/columns of the table found on the page (the laser screen draws the app-built form with them). */
    var gridSize by mutableStateOf<Pair<Int, Int>?>(null); private set

    /** 8.0.0 «بایگانی اسکن‌ها»: the archive entry of the page on screen (null before the first read finishes). */
    private val archive = repository.scanArchive
    val archiveStore: com.khodroyar.app.vision.archive.ScanArchive get() = archive
    /** Scans in the archive (for the «اسکن‌های قبلی» entry). */
    var archiveCount by mutableStateOf(0); private set
    fun refreshArchiveCount() { viewModelScope.launch(Dispatchers.IO) { archiveCount = runCatching { archive.list().size }.getOrDefault(0) } }
    var archiveId by mutableStateOf<String?>(null); private set
    private var archiveSave: Job? = null

    private var job: Job? = null
    @Volatile private var session: VisionSession? = null
    val busy: Boolean get() = job?.isActive == true

    fun chooseImage(uri: Uri?) {
        if (busy) return
        image = uri; quarterTurns = 0; result = null; comparison = null; confirmed = false; message = ""; notes = emptyList()
        pageBitmap = null; gridSize = null; undoSnapshot = null; canUndo = false; archiveId = null; lastBulkIds = emptyList(); bulkUndoCount = 0
        registeredRows.clear()
    }

    fun rotate() {
        if (busy || image == null) return
        quarterTurns = (quarterTurns + 1) % 4; result = null; comparison = null; confirmed = false; message = ""; notes = emptyList()
        pageBitmap = null; gridSize = null; undoSnapshot = null; canUndo = false; archiveId = null
    }

    fun read() {
        val uri = image ?: return
        if (busy) return
        message = ""; result = null; comparison = null; confirmed = false
        undoSnapshot = null; canUndo = false; gridSize = null; archiveId = null
        diagnosticLines.clear()
        val readMode = mode
        job = viewModelScope.launch {
            val diag = withContext(Dispatchers.IO) { runCatching { VisionDiagnosticsExport.start(getApplication()) }.getOrElse { VisionDiagnostics() } }
            diagnostics = diag
            diag.snapshot().forEach { diagnosticLines += it.line() }
            diag.listener = { e -> viewModelScope.launch(Dispatchers.Main.immediate) { diagnosticLines += e.line() } }
            diag.meta("mode", readMode.name)
            // 7.1.1: a page from the scanner brings the photo as captured into the diagnostic export.
            withContext(Dispatchers.IO) {
                runCatching {
                    com.khodroyar.app.scanner.TableScanner.originalFor(getApplication(), uri)?.let { f ->
                        f.copyTo(java.io.File(VisionDiagnosticsExport.dir(getApplication()), VisionDiagnosticsExport.ORIGINAL_PHOTO), overwrite = true)
                        diag.meta("originalPhoto", VisionDiagnosticsExport.ORIGINAL_PHOTO)
                    }
                }
            }
            diag.meta("userQuarterTurns", quarterTurns)
            fun fail(text: String) { message = text; diag.fail(text) }
            try {
                // 7.2.0: reader priority — the offline assistant stops and frees its copy of the model before reading
                // starts, and cannot load again until readerDone() below. The reading itself is unchanged.
                com.khodroyar.app.ai.local.LocalModelHost.yieldToReader()
                val prepared = withContext(Dispatchers.Default) { pipeline.prepare(uri, quarterTurns, diag) { p -> progress = p } }
                notes = prepared.notes
                // 7.3.0 (display only): a copy of the prepared page for the laser screen / form review.
                pageBitmap = withContext(Dispatchers.Default) {
                    runCatching { com.khodroyar.app.scanner.ScannerBitmaps.toBitmap(prepared.page, 1600) }.getOrNull()
                }
                gridSize = prepared.grid.rows.size to prepared.grid.columns.size
                signature = prepared.grid.takeIf { it.ruled }?.columnSignature()
                val before = VisionSession.memory(getApplication())
                diag.log("MEMORY", "پیش از اجرا: آزاد ${VisionFormat.size(before.availBytes)} از ${VisionFormat.size(before.totalBytes)}")
                // 7.0.6: the model is loaded only at the first call it is really needed for (lazy); titles and words
                // known from earlier pages come from the reading memory, and a fully known page never loads it.
                val opener = lazy {
                    val previous = progress
                    progress = ReportVisionPipeline.Progress(ReportVisionPipeline.Stage.LOAD)
                    val loadStarted = System.currentTimeMillis()
                    val opened = VisionSession.open(getApplication(), store)
                    val loaded = VisionSession.memory(getApplication())
                    diag.log("LOAD", "مدل در ${System.currentTimeMillis() - loadStarted}ms بارگذاری شد · آزاد پس از بارگذاری ${VisionFormat.size(loaded.availBytes)}")
                    diag.meta("loadMs", System.currentTimeMillis() - loadStarted)
                    diag.meta("ramAvailableAfterLoad", loaded.availBytes)
                    session = opened
                    progress = previous
                    opened
                }
                val memory = withContext(Dispatchers.IO) { memoryStore.load() }
                diag.meta("memoryEntries", memory.size)
                diag.log("MEMORY", "حافظهٔ خواندن: ${memory.size} مورد (${memory.confirmedCount} تأییدشده)")
                val read = try {
                    withContext(Dispatchers.Default) { pipeline.read(prepared, opener, templates.load(), readMode, diag, memory, templates::load) { p -> progress = p } }
                } finally {
                    session = null
                    // NonCancellable: after «توقف» the model must still be freed and the memory kept.
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (opener.isInitialized()) opener.value.close()
                        if (memory.changed) memoryStore.save(memory)
                    }
                    diag.meta("modelLoaded", opener.isInitialized())
                    memoryEntries = memory.size; memoryConfirmed = memory.confirmedCount
                }
                result = read
                lastStats = "${read.rows.size} ردیف در ${read.elapsedMs / 1000} ثانیه · ${diag.callCount} فراخوانی مدل" +
                    (if (!opener.isInitialized()) " (مدل لازم نشد)" else "") + " · حافظهٔ آزاد پیش از اجرا ${VisionFormat.size(before.availBytes)}"
                // 8.0.0: every finished read goes to the scan archive (original photo, page, prepared page, all data).
                archiveId = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { archiveRead(uri, read, readMode.name, diag.callCount, opener.isInitialized(), prepared.notes) }
                        .onFailure { diag.log("ARCHIVE", "بایگانی اسکن انجام نشد: ${it.javaClass.simpleName}") }.getOrNull()
                }
                refreshArchiveCount()
            } catch (e: CancellationException) {
                message = "خواندن متوقف شد؛ مدل از حافظه آزاد شد."
                diag.fail("متوقف شد (کاربر یا خروج از صفحه)")
                throw e
            } catch (e: VisionSession.OpenException) {
                fail(e.userMessage)
            } catch (e: ReportVisionPipeline.PipelineException) {
                fail(e.userMessage)
            } catch (_: OutOfMemoryError) {
                fail("حافظه کافی نبود؛ برنامه‌های دیگر را ببندید و دوباره امتحان کنید.")
            } catch (e: Exception) {
                fail("خواندن انجام نشد (${e.javaClass.simpleName}: ${e.message.orEmpty().take(200)}).")
            } finally {
                com.khodroyar.app.ai.local.LocalModelHost.readerDone()
                diag.listener = null
                progress = null
            }
        }
    }

    fun cancel() { session?.cancel(); job?.cancel() }

    /** Leaving the screen: stop and free the model right away. */
    fun release() {
        session?.cancel()
        job?.cancel()
    }

    override fun onCleared() { release(); super.onCleared() }

    // ---------------------------------------------------------------- manual review
    /** 7.3.0: the table before the last review change, for «برگرداندن» in the form review (one step). */
    private var undoSnapshot: ReportRead? = null
    var canUndo by mutableStateOf(false); private set

    private fun change(next: ReportRead) {
        undoSnapshot = result; canUndo = undoSnapshot != null
        result = next
        confirmed = false; comparison = null
        persistCorrections()
    }

    fun editCell(rowIndex: Int, column: Int, text: String) {
        val r = result ?: return
        change(r.copy(rows = r.rows.map { row ->
            if (row.index != rowIndex) row else row.copy(cells = row.cells.mapIndexed { c, cell ->
                if (c != column) cell else {
                    val rule = CellRules.check(cell.field, text)
                    cell.copy(raw = text, value = rule.value, readable = rule.readable, issue = rule.issue,
                        confidence = 1f, needsReview = !rule.readable || rule.issue.isNotEmpty(), edited = true, checked = false)
                }
            }, issue = "")
        }))
    }

    /** 7.3.0: the user accepts a cell exactly as read (green in the form). A blank cell stays blank. */
    fun confirmCell(rowIndex: Int, column: Int) {
        val r = result ?: return
        change(r.copy(rows = r.rows.map { row ->
            if (row.index != rowIndex) row else row.copy(cells = row.cells.mapIndexed { c, cell ->
                if (c != column || !cell.readable) cell else cell.copy(needsReview = false, checked = true)
            })
        }))
    }

    /** 7.3.0 row menu «تأیید همهٔ خانه‌های ردیف»: every readable cell accepted; an unread («؟») cell still needs a value. */
    fun confirmRow(rowIndex: Int) {
        val r = result ?: return
        change(r.copy(rows = r.rows.map { row ->
            if (row.index != rowIndex) row else row.copy(issue = "", cells = row.cells.map { cell ->
                if (!cell.readable) cell else cell.copy(needsReview = false, checked = true)
            })
        }))
    }

    /** 7.3.0 row menu «افزودن ردیف زیر این»: an empty row (every cell blank — never 0) the user fills in. */
    fun insertRowBelow(rowIndex: Int) {
        val r = result ?: return
        val at = r.rows.indexOfFirst { it.index == rowIndex }.takeIf { it >= 0 } ?: return
        val template = r.rows[at]
        val blank = ReportRowRead(0, template.cells.map { c ->
            ReportCell(c.field, c.header, "", "", 1f, true, null, needsReview = true, issue = "ردیف افزوده‌شده", edited = true)
        }, null, issue = "")
        val rows = r.rows.toMutableList().apply { add(at + 1, blank) }.mapIndexed { i, row -> row.copy(index = i + 1) }
        change(r.copy(rows = rows))
    }

    fun deleteRow(rowIndex: Int) {
        val r = result ?: return
        change(r.copy(rows = r.rows.filter { it.index != rowIndex }.mapIndexed { i, row -> row.copy(index = i + 1) }))
    }

    /** «برگرداندن»: the table as it was before the last change. */
    fun undo() {
        val previous = undoSnapshot ?: return
        result = previous; undoSnapshot = null; canUndo = false
        confirmed = false; comparison = null
        persistCorrections()
    }

    // ---------------------------------------------------------------- 8.0.0 scan archive

    /** Copies the captured photo, the scanned page and the prepared page in, with every extracted value. */
    private fun archiveRead(uri: Uri, read: ReportRead, mode: String, calls: Int, modelLoaded: Boolean, prepNotes: List<String>): String {
        val app = getApplication<Application>()
        val work = java.io.File(app.cacheDir, "scan-archive-in").apply { deleteRecursively(); mkdirs() }
        try {
            val files = linkedMapOf<com.khodroyar.app.vision.archive.ScanFile.Role, java.io.File>()
            val scannerOriginal = com.khodroyar.app.scanner.TableScanner.originalFor(app, uri)
            val picked = java.io.File(work, "picked").also { f ->
                app.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
            }
            if (scannerOriginal != null) {
                files[com.khodroyar.app.vision.archive.ScanFile.Role.ORIGINAL] = scannerOriginal
                files[com.khodroyar.app.vision.archive.ScanFile.Role.PAGE] = picked
            } else files[com.khodroyar.app.vision.archive.ScanFile.Role.ORIGINAL] = picked
            pageBitmap?.let { bmp ->
                val f = java.io.File(work, "prepared")
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                files[com.khodroyar.app.vision.archive.ScanFile.Role.PREPARED] = f
            }
            val now = System.currentTimeMillis()
            val clock = java.util.Calendar.getInstance()
            val record = com.khodroyar.app.vision.archive.ScanRecord(
                id = "scan-" + java.util.UUID.randomUUID().toString().take(13),
                createdAt = now, date = Jalali.todayString(),
                time = "%02d:%02d".format(clock.get(java.util.Calendar.HOUR_OF_DAY), clock.get(java.util.Calendar.MINUTE)),
                source = if (scannerOriginal != null) "اسکنر برنامه" else "تصویر انتخاب‌شده",
                mode = mode, quarterTurns = quarterTurns, modelCalls = calls, modelLoaded = modelLoaded,
                gridRows = gridSize?.first ?: 0, gridColumns = gridSize?.second ?: 0, notes = prepNotes.take(20),
            ).withRead(read)
            return archive.create(record, read, files).id
        } finally {
            work.deleteRecursively()
        }
    }

    /** Corrections are kept in the archive as they are made (debounced), so a reopened scan shows them. */
    private fun persistCorrections() {
        val id = archiveId ?: return
        val r = result ?: return
        archiveSave?.cancel()
        archiveSave = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(600)
            runCatching { archive.updateRead(id, r, com.khodroyar.app.vision.archive.ScanRecord.Status.READ) }
        }
    }

    /** 8.0.0 step «ثبت»: sheet rows registered in this session (row index → service id). */
    val registeredRows = androidx.compose.runtime.mutableStateMapOf<Int, String>()

    private fun linkToArchive(ids: List<Pair<String, ReportServiceDraft>>) {
        ids.forEach { (sid, d) -> registeredRows[d.rowIndex] = sid }
        val id = archiveId ?: return
        if (ids.isEmpty()) return
        viewModelScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching { archive.linkServices(id, ids.map { (sid, d) -> com.khodroyar.app.vision.archive.ScanRecord.ServiceLink(sid, d.rowIndex, d.date) }) }
        }
    }

    /**
     * «بازیابی بدون اسکن دوباره»: puts an archived scan back on screen exactly as it was left — the table with every
     * correction, the prepared page (cell crops / «عکس» view) and the original picture. Nothing is read again.
     */
    fun openArchived(id: String, onDone: (Boolean) -> Unit = {}) {
        if (busy) return
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val rec = archive.get(id) ?: error("missing")
                    val read = archive.read(id) ?: error("no data")
                    val prepared = archive.file(id, com.khodroyar.app.vision.archive.ScanFile.Role.PREPARED)
                        ?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }
                    val picture = archive.file(id, com.khodroyar.app.vision.archive.ScanFile.Role.PAGE)
                        ?: archive.file(id, com.khodroyar.app.vision.archive.ScanFile.Role.ORIGINAL)
                    Triple(rec, read, prepared to picture)
                }.getOrNull()
            }
            if (loaded == null) { message = "این اسکن در بایگانی پیدا نشد."; onDone(false); return@launch }
            val (rec, read, rest) = loaded
            image = rest.second?.let { Uri.fromFile(it) }
            quarterTurns = rec.quarterTurns
            result = read; pageBitmap = rest.first
            gridSize = if (rec.gridRows > 0) rec.gridRows to rec.gridColumns else null
            notes = rec.notes; comparison = null; confirmed = false; undoSnapshot = null; canUndo = false
            lastBulkIds = emptyList(); bulkUndoCount = 0
            registeredRows.clear(); rec.services.forEach { registeredRows[it.row] = it.serviceId }
            lastStats = "از بایگانی · اسکن ${rec.date} ساعت ${rec.time} · ${read.rows.size} ردیف"
            archiveId = id
            onDone(true)
        }
    }

    /** User accepts the reviewed table: remembers the form structure (template), then compares with the app. */
    fun confirmAndCompare(saveTemplate: Boolean) {
        val r = result ?: return
        confirmed = true
        ReaderLastScan.save(getApplication(), r)
        archiveId?.let { id ->
            archiveSave?.cancel()
            viewModelScope.launch(NonCancellable + Dispatchers.IO) { runCatching { archive.updateRead(id, r, com.khodroyar.app.vision.archive.ScanRecord.Status.CONFIRMED) } }
        }
        val columnSignature = signature
        if (saveTemplate && columnSignature != null && columnSignature.size == r.headers.size) templates.save(ReportTemplate(r.headers.size, columnSignature, r.headers))
        viewModelScope.launch {
            // 7.0.6: the confirmed words (as the user left them) are remembered and beat the model's answers next time.
            withContext(Dispatchers.IO) {
                val memory = memoryStore.load()
                memory.learn(r.rows)
                if (memory.changed) memoryStore.save(memory)
                memoryEntries = memory.size; memoryConfirmed = memory.confirmedCount
            }
            val rows = r.rows
            val dates = rows.mapNotNull { com.khodroyar.app.core.text.PersianInput.date(it.date) }
            if (dates.isEmpty()) { message = "هیچ ردیفی تاریخ معتبر ندارد؛ مقایسه ممکن نیست."; return@launch }
            val services = repository.servicesInRangeOnce(dates.min(), dates.max())
            comparison = VisionReportComparison.compare(rows, services.map { it.toCompare() })
        }
    }

    /** Forget every remembered title and word («پاک کردن حافظهٔ خواندن»). */
    fun clearMemory() {
        viewModelScope.launch(Dispatchers.IO) { memoryStore.clear(); memoryEntries = 0; memoryConfirmed = 0 }
    }

    fun refreshMemoryCount() {
        viewModelScope.launch(Dispatchers.IO) { val m = memoryStore.load(); memoryEntries = m.size; memoryConfirmed = m.confirmedCount }
    }

    private fun ServiceEntity.toCompare() = VisionReportComparison.AppService(id, date, startTime, km, origin, destination,
        ServiceType.fromWire(type).label)

    /** Confirmed insert of a report-only row as a new service. Returns the Persian outcome. */
    fun insertFromReport(row: ReportRowRead, type: ServiceType, km: Double, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val outcome = runCatching {
                val date = com.khodroyar.app.core.text.PersianInput.date(row.date) ?: error("تاریخ معتبر نیست")
                val carType = repository.ratesFor(Jalali.parse(date)?.year ?: Jalali.currentYear()).defaultCarType.wire
                repository.addService(date, type, carType, km, 0.0, 0.0, row.value(ReportField.TIME), "",
                    row.value(ReportField.ORIGIN), row.value(ReportField.DESTINATION), "", "", 0, 0.0, 0.0, 0.0,
                    description = "ثبت از گزارش‌خوان آفلاین (ردیف ${row.index})").also { sid ->
                    linkToArchive(listOf(sid to ReportServiceDraft(row.index, date, type, km)))
                }
            }.fold({ "سرویس ${row.date} ثبت شد." }, { "ثبت نشد: ${it.message}" })
            refreshComparison()
            onDone(outcome)
        }
    }

    /**
     * 7.3.0 «فرم کامل افزودن سرویس» (board 09): one report row as a full service — times, type, passengers, costs,
     * serial and an optional crop of the same row from the sheet. Only after the user's «ثبت سرویس».
     */
    fun insertService(draft: ReportServiceDraft, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val added = runCatching { addDraft(draft) }
            added.onSuccess { linkToArchive(listOf(it to draft)) }
            val outcome = added.fold({ "سرویس ردیف ${draft.rowIndex} (${draft.date}) ثبت شد." }, { "ثبت نشد: ${it.message}" })
            refreshComparison()
            onDone(outcome)
        }
    }

    /** Income of a draft at the rates of its own year (shown live in the form; nothing is saved). */
    suspend fun estimateIncome(draft: ReportServiceDraft): Long? = runCatching {
        val date = com.khodroyar.app.core.text.PersianInput.date(draft.date) ?: return null
        val rates = repository.ratesFor(Jalali.parse(date)?.year ?: Jalali.currentYear())
        com.khodroyar.app.core.rates.IncomeCalculator.calculate(draft.type, draft.km, draft.hours, draft.tollCount,
            draft.food, draft.toll, draft.fine, rates, draft.startTime.ifEmpty { null }, draft.endTime.ifEmpty { null })
    }.getOrNull()

    /** People saved in the app (passenger chips of the add-service form). */
    val personnel = repository.personnel()

    /** 7.3.0 «ثبت یک‌جای کل فرم» (board 10): ids of the last bulk insert, for «بازگردانی». */
    private var lastBulkIds: List<String> = emptyList()
    var bulkUndoCount by mutableStateOf(0); private set
    var bulkBusy by mutableStateOf(false); private set

    fun registerMany(drafts: List<ReportServiceDraft>, onDone: (String) -> Unit) {
        if (bulkBusy || drafts.isEmpty()) return
        bulkBusy = true
        viewModelScope.launch {
            val ids = mutableListOf<String>()
            val linked = mutableListOf<Pair<String, ReportServiceDraft>>()
            val failed = mutableListOf<String>()
            withContext(NonCancellable) {
                drafts.forEach { d -> runCatching { addDraft(d) }.onSuccess { ids += it; linked += it to d }.onFailure { failed += "ردیف ${d.rowIndex}: ${it.message}" } }
            }
            linkToArchive(linked)
            lastBulkIds = ids; bulkUndoCount = ids.size; bulkBusy = false
            refreshComparison()
            onDone("${ids.size} سرویس یک‌جا ثبت شد" + if (failed.isEmpty()) "." else " · ${failed.size} ردیف ثبت نشد (${failed.take(3).joinToString("؛ ")})")
        }
    }

    /** «بازگردانی»: removes exactly the services of the last bulk insert (the odometer follows, as for any delete). */
    fun undoBulk(onDone: (String) -> Unit) {
        val ids = lastBulkIds
        if (ids.isEmpty() || bulkBusy) return
        bulkBusy = true
        viewModelScope.launch {
            var removed = 0
            withContext(NonCancellable) { ids.forEach { id -> if (runCatching { repository.deleteService(id) }.isSuccess) removed++ } }
            archiveId?.let { aid -> withContext(NonCancellable + Dispatchers.IO) { runCatching { archive.unlinkServices(aid, ids) } } }
            registeredRows.filterValues { it in ids }.keys.toList().forEach { registeredRows.remove(it) }
            lastBulkIds = emptyList(); bulkUndoCount = 0; bulkBusy = false
            refreshComparison()
            onDone("ثبت گروهی برگردانده شد ($removed سرویس حذف شد).")
        }
    }

    private suspend fun addDraft(d: ReportServiceDraft): String {
        val date = com.khodroyar.app.core.text.PersianInput.date(d.date) ?: error("تاریخ معتبر نیست")
        val carType = repository.ratesFor(Jalali.parse(date)?.year ?: Jalali.currentYear()).defaultCarType.wire
        val attachment = if (!d.attachRowCrop) "" else withContext(Dispatchers.IO) { saveRowCrop(d.rowIndex) }.orEmpty()
        return repository.addService(date, d.type, carType, d.km, d.hours, 0.0, d.startTime, d.endTime,
            d.origin, d.destination, d.passengers, d.requestNumber, d.tollCount, d.food, d.toll, d.fine,
            attachmentPath = attachment, personnelIds = d.personnelIds,
            description = listOf(d.description.trim(), "ثبت از گزارش‌خوان آفلاین (ردیف ${d.rowIndex})").filter { it.isNotEmpty() }.joinToString(" · "))
    }

    /** The row's band of the prepared page as a JPEG in the app's attachment folder (null when there is no box). */
    private fun saveRowCrop(rowIndex: Int): String? = runCatching {
        val page = pageBitmap ?: return null
        val box = result?.rows?.firstOrNull { it.index == rowIndex }?.box ?: return null
        val pad = 0.012f
        val top = ((box.top - pad).coerceIn(0f, 1f) * page.height).toInt()
        val bottom = ((box.bottom + pad).coerceIn(0f, 1f) * page.height).toInt().coerceAtLeast(top + 1).coerceAtMost(page.height)
        val crop = android.graphics.Bitmap.createBitmap(page, 0, top, page.width, (bottom - top).coerceAtLeast(1))
        val file = java.io.File(com.khodroyar.app.data.attachments.Attachments.dir(getApplication()), "report-row-${System.currentTimeMillis()}-$rowIndex.jpg")
        file.outputStream().use { crop.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        file.absolutePath
    }.getOrNull()

    /** Confirmed correction of ONLY the kilometres of one existing service. */
    fun applyKm(appId: String, km: Double, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val outcome = runCatching {
                val entity = repository.service(appId) ?: error("سرویس پیدا نشد")
                repository.updateService(entity.copy(km = km))
            }.fold({ "کیلومتر سرویس اصلاح شد." }, { "اصلاح نشد: ${it.message}" })
            refreshComparison()
            onDone(outcome)
        }
    }

    private suspend fun refreshComparison() {
        val r = result ?: return
        val dates = r.rows.mapNotNull { com.khodroyar.app.core.text.PersianInput.date(it.date) }
        if (dates.isEmpty()) return
        comparison = VisionReportComparison.compare(r.rows, repository.servicesInRangeOnce(dates.min(), dates.max()).map { it.toCompare() })
    }

    /** 7.3.0 board 08 «↻»: compares the confirmed table with the app again (nothing is learnt or saved). */
    fun recompare() { viewModelScope.launch { refreshComparison() } }

    fun clearMessage() { message = "" }

    /**
     * 7.0.3: builds the diagnostic zip of the last read and either saves it in Documents/KhodroYar/Diagnostics
     * ([share] = false) or hands a content Uri to the share sheet ([share] = true). Only on the user's tap.
     */
    fun exportDiagnostics(share: Boolean, onShare: (android.net.Uri) -> Unit) {
        val diag = diagnostics ?: run { message = "هنوز گزارشی ثبت نشده؛ ابتدا یک بار «خواندن گزارش» را بزنید."; return }
        if (exporting) return
        exporting = true
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val name = VisionDiagnosticsExport.fileName()
                val bytes = withContext(Dispatchers.IO) { VisionDiagnosticsExport.zip(app, diag) }
                if (share) {
                    val uri = withContext(Dispatchers.IO) { VisionDiagnosticsExport.shareUri(app, name, bytes) }
                    onShare(uri)
                } else {
                    val uri = withContext(Dispatchers.IO) { VisionDiagnosticsExport.saveToDocuments(app, name, bytes) }
                    message = if (uri != null) "فایل گزارش عیب‌یابی ذخیره شد: ${VisionDiagnosticsExport.placeLabel()}/$name (${VisionFormat.size(bytes.size.toLong())})"
                    else "ذخیرهٔ فایل گزارش ممکن نشد؛ «اشتراک‌گذاری» را امتحان کنید."
                }
            } catch (e: Exception) {
                message = "ساخت فایل گزارش ممکن نشد (${e.javaClass.simpleName})."
            } catch (_: OutOfMemoryError) {
                message = "حافظه برای ساخت فایل گزارش کافی نبود."
            } finally {
                exporting = false
            }
        }
    }

    /** Plain-text log of the last read (for «کپی متن»). */
    fun diagnosticText(): String = diagnostics?.logText() ?: diagnosticLines.joinToString("\n")
}
