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

    private var job: Job? = null
    @Volatile private var session: VisionSession? = null
    val busy: Boolean get() = job?.isActive == true

    fun chooseImage(uri: Uri?) {
        if (busy) return
        image = uri; quarterTurns = 0; result = null; comparison = null; confirmed = false; message = ""; notes = emptyList()
    }

    fun rotate() {
        if (busy || image == null) return
        quarterTurns = (quarterTurns + 1) % 4; result = null; comparison = null; confirmed = false; message = ""; notes = emptyList()
    }

    fun read() {
        val uri = image ?: return
        if (busy) return
        message = ""; result = null; comparison = null; confirmed = false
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
    fun editCell(rowIndex: Int, column: Int, text: String) {
        val r = result ?: return
        result = r.copy(rows = r.rows.map { row ->
            if (row.index != rowIndex) row else row.copy(cells = row.cells.mapIndexed { c, cell ->
                if (c != column) cell else {
                    val checked = CellRules.check(cell.field, text)
                    cell.copy(raw = text, value = checked.value, readable = checked.readable, issue = checked.issue,
                        confidence = 1f, needsReview = !checked.readable || checked.issue.isNotEmpty())
                }
            }, issue = "")
        })
        confirmed = false; comparison = null
    }

    fun deleteRow(rowIndex: Int) {
        val r = result ?: return
        result = r.copy(rows = r.rows.filter { it.index != rowIndex }.mapIndexed { i, row -> row.copy(index = i + 1) })
        confirmed = false; comparison = null
    }

    /** User accepts the reviewed table: remembers the form structure (template), then compares with the app. */
    fun confirmAndCompare(saveTemplate: Boolean) {
        val r = result ?: return
        confirmed = true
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
                    description = "ثبت از گزارش‌خوان آفلاین (ردیف ${row.index})")
            }.fold({ "سرویس ${row.date} ثبت شد." }, { "ثبت نشد: ${it.message}" })
            refreshComparison()
            onDone(outcome)
        }
    }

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
