package com.khodroyar.app.workreport

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khodroyar.app.core.text.PersianInput
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.core.rates.ServiceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import com.khodroyar.app.scanner.DocumentScanner
import com.khodroyar.app.scanner.ScannerBitmaps
import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.scanner.core.Gray

class WorkReportViewModel @JvmOverloads constructor(
    app: Application, private val reader: FastOcrReportReader = FastOcrReportReader(),
) : AndroidViewModel(app) {
    val documents = ReportDocuments(app)
    private val draft = WorkReportDraft(documents.directory)
    private val repository = AppRepository(app)
    private val persistLock = Mutex()
    private var saveJob: Job? = null
    private var dateComparisonJob: Job? = null
    private var dateComparisonRevision = 0
    private var job: Job? = null
    private var sourceRevision = 0
    val progress = MutableStateFlow("")
    var pages by mutableStateOf<List<ReportPage>>(emptyList()); private set
    var recognized by mutableStateOf<List<OcrPage>>(emptyList()); private set
    var rows by mutableStateOf<List<ReportRow>>(emptyList()); private set
    var busy by mutableStateOf(true); private set
    var error by mutableStateOf<String?>(null); private set
    var start by mutableStateOf(""); private set
    var end by mutableStateOf(""); private set
    var periodNote by mutableStateOf(""); private set
    var links by mutableStateOf<List<ReportMatchLink>>(emptyList()); private set
    var comparison by mutableStateOf<WorkComparison?>(null); private set
    var sparseComparison by mutableStateOf<SparseHoursResult?>(null); private set
    var reviewConfirmed by mutableStateOf(false); private set
    val readWarnings get() = ReportReadCoverage.warnings(pages, recognized, rows)
    /** Mandatory output: per-date company service count vs app-registered count. */
    var dateComparison by mutableStateOf<List<DateServiceComparison>>(emptyList()); private set
    var dateComparisonError by mutableStateOf<String?>(null); private set
    /** Transparent, user-entered daily count corrections; never service rows. */
    var companyCounts by mutableStateOf<Map<String, Int>>(emptyMap()); private set
    private val fastOcrKeys = com.khodroyar.app.ai.FastOcrApiKeyStore(app)
    /** Whether the user once stored their own FastOCR key (encrypted at rest). */
    var fastOcrKeySaved by mutableStateOf(false); private set

    // ---- optional on-device document scanner (off by default) ---------------------------
    private val scannerPrefs = app.getSharedPreferences("khodroyar_work_report", android.content.Context.MODE_PRIVATE)
    val scans = ReportScans(documents.directory)
    /** User opt-in; when off the 6.8.1 import/upload flow is unchanged. */
    var scannerEnabled by mutableStateOf(scannerPrefs.getBoolean(SCANNER_ENABLED, false)); private set
    var scan by mutableStateOf<ReportScanState?>(null); private set
    private var scanQueue: List<String> = emptyList()
    private var scanJob: Job? = null
    private var scanSource: Gray? = null
    private var scanRectified: DocumentScanner.Rectified? = null
    private var scanVariant: DocumentScanner.Variant? = null
    /** Bumped on every scan/revert so the pages dialog re-reads scan markers. */
    var scanRevision by mutableStateOf(0); private set
    /** FastOCR found no text on a page: the page it named, for the one-tap scan recovery. */
    var noTextPage by mutableStateOf<ReportNoText?>(null); private set

    init {
        fastOcrKeySaved = fastOcrKeys.key() != null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { draft.load() }?.let { saved ->
                    pages = saved.pages; recognized = saved.recognized; rows = saved.rows; start = saved.start; end = saved.end
                    links = saved.links; periodNote = saved.periodNote; companyCounts = saved.companyCounts
                    refreshDateComparison()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { error = "برای باز کردن پیش‌نویس حافظه کافی نبود؛ فایل‌های اصلی حفظ شده‌اند. می‌توانید پیش‌نویس را پاک و سند کوچک‌تری انتخاب کنید." }
            catch (_: Exception) { error = "پیش‌نویس قبلی قابل بازیابی نیست؛ فایل‌های اصلی پاک نشده‌اند. برای شروع دوباره «پاک کردن پیش‌نویس» را انتخاب کنید." }
            finally { busy = false }
        }
        viewModelScope.launch {
            repository.maintenanceInputsChanged().collect {
                sourceRevision++
                refreshDateComparison()
                if (comparison != null || sparseComparison != null) { comparison = null; sparseComparison = null; error = "سوابق برنامه تغییر کرد؛ برای نتیجهٔ تازه دوباره مقایسه کنید." }
            }
        }
    }
    fun clearError() { error = null; noTextPage = null }

    /**
     * Explicit recovery for a no_text_detected page: open the on-device scanner on exactly that
     * page, whether or not automatic scanning is turned on. Nothing is sent; the user confirms
     * the crop and then chooses to read online again.
     */
    fun scanNoTextPage() {
        val target = noTextPage ?: return
        if (busy || scan != null || !target.canScan || pages.none { it.id == target.pageId }) return
        error = null; noTextPage = null
        queueScans(listOf(target.pageId))
    }
    fun showError(message: String) { error = message }
    private fun snapshot() = WorkReportDraft.Draft(pages, recognized, rows, start, end, links, periodNote, companyCounts)
    private fun persist() {
        saveJob?.cancel()
        val snapshot = snapshot()
        saveJob = viewModelScope.launch {
            delay(150)
            try { withContext(Dispatchers.IO) { persistLock.withLock { draft.save(snapshot) } } }
            catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { error = "حافظه برای ذخیرهٔ پیش‌نویس کافی نیست؛ سند را به چند بخش کوچک‌تر تقسیم کنید. نتیجهٔ فعلی هنوز در صفحه است." }
            catch (_: Exception) { error = "ذخیرهٔ پیش‌نویس کامل نشد؛ فضای گوشی را بررسی کنید. نتیجه هنوز در این صفحه موجود است." }
        }
    }
    private fun invalidate() {
        comparison = null; sparseComparison = null; reviewConfirmed = false
        refreshDateComparison()
    }

    /** Cancel stale reads after edits, range changes, draft restore or DB changes. */
    private fun refreshDateComparison() {
        dateComparisonJob?.cancel()
        val revision = ++dateComparisonRevision
        dateComparison = emptyList(); dateComparisonError = null
        val snapshot = rows
        val correctedCounts = companyCounts
        val a = PersianInput.date(start) ?: return
        val b = PersianInput.date(end) ?: return
        if (a > b) return
        dateComparisonJob = viewModelScope.launch {
            try {
                delay(100) // Coalesce keystrokes without holding up OCR or draft saving.
                val appDates = repository.servicesInRangeOnce(a, b).map { it.date }
                val result = DateServiceCountComparison.compare(snapshot, appDates, a, b, correctedCounts)
                if (revision == dateComparisonRevision) dateComparison = result
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (revision == dateComparisonRevision)
                    dateComparisonError = "دریافت تعدادهای برنامه انجام نشد؛ دوباره تلاش کنید."
            }
        }
    }
    /** Explicit daily count entry, stored separately from extraction and app data. */
    fun correctCompanyCount(date: String, count: String): Boolean {
        if (busy) return false
        val day = PersianInput.date(date) ?: return false
        val n = PersianInput.count(count) ?: return false
        if (day !in companyCounts && companyCounts.size >= 3660) return false
        companyCounts = companyCounts + (day to n)
        refreshDateComparison(); persist()
        return true
    }
    fun restoreCompanyCount(date: String) {
        if (busy) return
        val day = PersianInput.date(date) ?: return
        companyCounts = companyCounts - day
        refreshDateComparison(); persist()
    }
    fun retryDateComparison() { if (!busy) refreshDateComparison() }
    fun setReview(value: Boolean) { if (!busy) { reviewConfirmed = value; comparison = null; sparseComparison = null } }
    fun range(a: String, b: String) { if (!busy) { start = a; end = b; invalidate(); persist() } }
    fun importDocuments(uris: List<Uri>, afterImport: () -> Unit = {}) = work {
        val before = pages.map { it.id }.toSet()
        try {
            pages = withContext(Dispatchers.IO) { documents.import(uris, pages) }
        } finally { afterImport() }
        recognized = emptyList(); rows = emptyList(); links = emptyList(); companyCounts = emptyMap(); periodNote = ""; invalidate(); persist()
        noTextPage = null
        // Photos go through the scanner only when the user turned it on; PDFs are usually
        // already scans and can be scanned per page from the pages list.
        if (scannerEnabled) queueScans(pages.filter { it.id !in before && it.pdfPage < 0 }.map { it.id })
    }

    fun updateScannerEnabled(value: Boolean) {
        scannerEnabled = value
        scannerPrefs.edit().putBoolean(SCANNER_ENABLED, value).apply()
    }

    /** Explicit per-page scan from the pages list (photos and PDF pages). */
    fun scanPage(id: String) { if (!busy && scan == null) queueScans(listOf(id)) }

    fun isScanned(page: ReportPage): Boolean = scans.isScan(page)

    private fun queueScans(ids: List<String>) {
        if (ids.isEmpty()) return
        scanQueue = scanQueue + ids.filter { it !in scanQueue }
        if (scan == null) nextScan()
    }

    private fun nextScan() {
        scanJob?.cancel()
        scanSource = null; scanRectified = null; scanVariant = null
        var id: String? = null
        while (scanQueue.isNotEmpty() && id == null) {
            val head = scanQueue.first(); scanQueue = scanQueue.drop(1)
            if (pages.any { it.id == head }) id = head
        }
        val page = pages.firstOrNull { it.id == id }
        if (page == null) { scan = null; return }
        scan = ReportScanState(page.id, page.name, scanQueue.size, ReportScanState.Stage.LOADING, message = "در حال باز کردن صفحه…")
        scanJob = viewModelScope.launch {
            try {
                val source = withContext(Dispatchers.IO) {
                    val bitmap = documents.renderForScan(page)
                    try { ScannerBitmaps.toGray(bitmap) } finally { bitmap.recycle() }
                }
                val preview = withContext(Dispatchers.Default) { ScannerBitmaps.toBitmap(source, PREVIEW_EDGE) }
                val detection = withContext(Dispatchers.Default) { DocumentScanner.detect(source) }
                scanSource = source
                scan = scan?.copy(stage = ReportScanState.Stage.CROP, sourceWidth = source.w, sourceHeight = source.h,
                    preview = preview, detection = detection, quad = detection.quad, message = detection.reasonFa)
            } catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { scanFailed("حافظه برای اسکن این صفحه کافی نبود؛ صفحه بدون تغییر حفظ شد.") }
            catch (_: Exception) { scanFailed("این صفحه برای اسکن خوانده نشد؛ صفحه بدون تغییر حفظ شد.") }
        }
    }

    private fun scanFailed(message: String) {
        scan = scan?.copy(stage = ReportScanState.Stage.FAILED, message = message)
    }

    /** Warps exactly the corners the user confirmed. */
    fun confirmScanCrop(quad: DocumentDetector.Quad) {
        val state = scan ?: return
        val source = scanSource ?: return
        if (state.stage != ReportScanState.Stage.CROP) return
        if (!DocumentScanner.usable(quad, source.w, source.h)) {
            scan = state.copy(quad = quad, message = "گوشه‌ها را طوری تنظیم کنید که کادر به هم نپیچد و بخش بزرگی از برگه را بپوشاند."); return
        }
        scan = state.copy(stage = ReportScanState.Stage.PROCESSING, quad = quad, message = "در حال صاف‌کردن صفحه…")
        scanJob = viewModelScope.launch {
            try {
                val rectified = withContext(Dispatchers.Default) { DocumentScanner.rectify(source, quad) }
                if (rectified == null) {
                    scan = scan?.copy(stage = ReportScanState.Stage.CROP, message = "از این کادر صفحهٔ قابل استفاده‌ای ساخته نشد؛ گوشه‌ها را اصلاح کنید.")
                    return@launch
                }
                scanRectified = rectified
                showVariant(DocumentScanner.Output.RECTIFIED, 0)
            } catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { scanFailed("حافظه برای صاف‌کردن این صفحه کافی نبود؛ صفحه بدون تغییر حفظ شد.") }
            catch (_: Exception) { scanFailed("صاف‌کردن صفحه انجام نشد؛ صفحه بدون تغییر حفظ شد.") }
        }
    }

    fun setScanOutput(output: DocumentScanner.Output) {
        val state = scan ?: return
        if (state.stage == ReportScanState.Stage.REVIEW && state.output != output) relaunchVariant(output, state.turns)
    }

    fun rotateScan() {
        val state = scan ?: return
        if (state.stage == ReportScanState.Stage.REVIEW) relaunchVariant(state.output, (state.turns + 1) % 4)
    }

    /** Back from review to the corner editor, keeping the user's corners. */
    fun editScanCorners() {
        val state = scan ?: return
        if (state.stage != ReportScanState.Stage.REVIEW) return
        scanRectified = null; scanVariant = null
        scan = state.copy(stage = ReportScanState.Stage.CROP, review = null, message = "گوشه‌ها را اصلاح و دوباره تأیید کنید.")
    }

    private fun relaunchVariant(output: DocumentScanner.Output, turns: Int) {
        scan = scan?.copy(stage = ReportScanState.Stage.PROCESSING, message = "در حال آماده‌سازی پیش‌نمایش…")
        scanJob = viewModelScope.launch {
            try { showVariant(output, turns) }
            catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { scanFailed("حافظه برای پیش‌نمایش کافی نبود؛ صفحه بدون تغییر حفظ شد.") }
            catch (_: Exception) { scanFailed("پیش‌نمایش اسکن آماده نشد؛ صفحه بدون تغییر حفظ شد.") }
        }
    }

    private suspend fun showVariant(output: DocumentScanner.Output, turns: Int) {
        val rectified = scanRectified ?: return
        val variant = withContext(Dispatchers.Default) { DocumentScanner.variant(rectified.page, output, turns) }
        val preview = withContext(Dispatchers.Default) { ScannerBitmaps.toBitmap(variant.image, PREVIEW_EDGE) }
        scanVariant = variant
        scan = scan?.copy(stage = ReportScanState.Stage.REVIEW, output = variant.output, turns = turns, review = preview,
            outputWidth = variant.image.w, outputHeight = variant.image.h,
            message = (rectified.notesFa + variant.reasonFa).distinct().joinToString("\n"))
    }

    /** Replaces the page with the scan; the original stays on disk and can be restored. */
    fun acceptScan() {
        val state = scan ?: return
        val variant = scanVariant ?: return
        if (state.stage != ReportScanState.Stage.REVIEW) return
        if (busy) { scan = state.copy(message = "پردازش دیگری در جریان است؛ کمی بعد دوباره تأیید کنید."); return }
        scan = state.copy(stage = ReportScanState.Stage.SAVING, message = "در حال ذخیرهٔ اسکن…")
        scanJob = viewModelScope.launch {
            try {
                val original = pages.firstOrNull { it.id == state.pageId } ?: throw IllegalStateException("صفحه حذف شده است.")
                val file = withContext(Dispatchers.IO) {
                    val jpeg = ScannerBitmaps.jpeg(variant.image, FastOcrClient.MAX_IMAGE_BYTES)
                    documents.saveScan(jpeg).also { scans.record(it, original) }
                }
                val scanned = ReportPage(java.util.UUID.randomUUID().toString(), file, ("اسکن · " + original.name).take(100))
                replacePage(original.id, scanned)
                nextScan()
            } catch (e: CancellationException) { throw e }
            catch (_: OutOfMemoryError) { scan = scan?.copy(stage = ReportScanState.Stage.REVIEW, message = "حافظه برای ذخیرهٔ اسکن کافی نبود؛ صفحهٔ اصلی بدون تغییر حفظ شد.") }
            catch (e: Exception) {
                scan = scan?.copy(stage = ReportScanState.Stage.REVIEW,
                    message = e.message?.take(200) ?: "ذخیرهٔ اسکن انجام نشد؛ صفحهٔ اصلی بدون تغییر حفظ شد.")
            }
        }
    }

    /** Keep this page exactly as imported and continue with the next one. */
    fun skipScan() { if (scan?.stage != ReportScanState.Stage.SAVING) nextScan() }

    /** Close the scanner; every page not yet confirmed stays exactly as imported. */
    fun closeScanner() {
        if (scan?.stage == ReportScanState.Stage.SAVING) return
        scanQueue = emptyList(); scanJob?.cancel(); scanSource = null; scanRectified = null; scanVariant = null; scan = null
    }

    /** Puts the untouched original back in place of a scanned page. */
    fun revertScan(id: String) {
        if (busy) return
        val page = pages.firstOrNull { it.id == id } ?: return
        val original = scans.originalOf(page) ?: return
        if (!java.io.File(documents.directory, original.file).isFile) { error = "فایل اصلی این صفحه دیگر موجود نیست."; return }
        replacePage(id, original.copy(id = java.util.UUID.randomUUID().toString()))
    }

    private fun replacePage(id: String, replacement: ReportPage) {
        if (pages.none { it.id == id }) return
        changePages(pages.map { if (it.id == id) replacement else it })
        scanRevision++
    }
    fun rotate(id: String) = changePages(pages.map { if (it.id == id) it.copy(rotation = (it.rotation + 1) % 4) else it })
    fun remove(id: String) = changePages(pages.filter { it.id != id })
    fun move(id: String, delta: Int) {
        val index = pages.indexOfFirst { it.id == id }; val target = index + delta
        if (index < 0 || target !in pages.indices) return
        val list = pages.toMutableList(); list.add(target, list.removeAt(index)); changePages(list)
    }
    private fun changePages(value: List<ReportPage>) {
        if (busy) return
        pages = value; recognized = emptyList(); rows = emptyList(); links = emptyList(); companyCounts = emptyMap(); periodNote = ""; invalidate(); persist()
        if (noTextPage?.let { t -> value.none { it.id == t.pageId } } == true) noTextPage = null
        // Keep removed source files until explicit reset. This also makes interrupted
        // draft writes recoverable; no stale background prune can delete a fresh import.
    }
    fun reset() = work {
        saveJob?.cancel()
        val empty = WorkReportDraft.Draft(emptyList(), emptyList(), emptyList(), "", "")
        closeScanner()
        withContext(Dispatchers.IO) { persistLock.withLock { draft.save(empty); documents.prune(emptyList()); scans.clear() } }
        pages = emptyList(); recognized = emptyList(); rows = emptyList(); links = emptyList(); companyCounts = emptyMap(); periodNote = ""; start = ""; end = ""; invalidate()
        noTextPage = null
    }
    /** One-time key entry; stored encrypted. Returns true when the key was valid and saved. */
    fun saveFastOcrKey(raw: String): Boolean {
        if (busy) return false
        val saved = fastOcrKeys.save(raw) ?: return false
        fastOcrKeySaved = true
        return saved.isNotBlank()
    }
    fun clearFastOcrKey() { if (!busy) { fastOcrKeys.clear(); fastOcrKeySaved = false } }

    /** Online only; no local OCR pass or model installation is required. */
    fun recognizeFastOcr() = work {
        noTextPage = null
        val key = fastOcrKeys.key() ?: error("ابتدا کلید API خود را وارد کنید.")
        val context = currentCoroutineContext()
        val result = try {
            reader.read(documents, pages, key, progress = { progress.value = it }) { context.ensureActive() }
        } catch (e: FastOcrReportReader.PageFailed) {
            // Pages read before the failure were already processed (and paid for): keep their text.
            if (e.completed.pages.isNotEmpty()) applyReadResult(e.completed.pages, e.completed.rows,
                "فقط صفحه‌های پیش از خطا خوانده شدند؛ با اصل سند بررسی کنید.")
            val page = pages.firstOrNull { it.id == e.pageId }
            val advice = page?.let { ReportNoText.from(e, scans.isScan(it)) } ?: throw e
            noTextPage = advice
            error = advice.messageFa()
            return@work
        }
        applyReadResult(result.pages, result.rows,
            "تعدادهای خوانده‌شده؛ با اصل سند بررسی کنید.")
    }

    /** Re-run just the parser against privately saved text: no network/charge. */
    fun reparseSavedText() = work {
        val saved = recognized
        val oldRows = rows
        require(saved.any { it.source != ReportTextSource.LEGACY && it.text.isNotBlank() }) {
            "متن ذخیره‌شده موجود نیست؛ یک‌بار گزارش را بخوانید یا متن صفحه را وارد کنید."
        }
        val extracted = withContext(Dispatchers.Default) {
            saved.flatMap { page ->
                if (page.source == ReportTextSource.LEGACY) oldRows.filter { it.pageId == page.id }
                else FastOcrReportText.parsePage(page.id, page.number, page.text)
            }
        }
        applyReadResult(saved, extracted, "متن دوباره تحلیل شد؛ بدون ارسال.")
    }

    /** A user's pasted/exported OCR text is review input, not a trusted OCR claim. */
    fun importText(pageId: String, text: String) = work {
        val index = pages.indexOfFirst { it.id == pageId }
        require(index >= 0 && text.isNotBlank() && text.length <= FastOcrReportReader.MAX_DRAFT_TEXT)
        val extracted = withContext(Dispatchers.Default) { FastOcrReportText.parsePage(pageId, index + 1, text) }
        val updated = recognized.filterNot { it.id == pageId } +
            OcrPage(pageId, index + 1, emptyList(), text, source = ReportTextSource.USER_TEXT)
        applyReadResult(updated.sortedBy { it.number }, rows.filterNot { it.pageId == pageId } + extracted,
            "متن واردشده توسط شما؛ بدون ارسال.")
    }

    private fun applyReadResult(read: List<OcrPage>, extracted: List<ReportRow>, note: String) {
        require(extracted.size <= 10000)
        val order = pages.withIndex().associate { it.value.id to it.index }
        recognized = read
        rows = extracted.sortedWith(compareBy<ReportRow> { order[it.pageId] ?: it.page }.thenBy { it.line })
        links = emptyList(); companyCounts = emptyMap()
        val range = DateServiceCountComparison.suggestedRange(extracted)
        start = range?.first.orEmpty(); end = range?.second.orEmpty(); periodNote = note
        invalidate(); persist()
        error = if (rows.isEmpty()) "ردیفی خوانده نشد؛ متن یا اصل سند را بررسی کنید." else null
    }
    fun edit(row: ReportRow) { if (!busy) {
        val previous = rows.firstOrNull { it.id == row.id }
        val edited = row.copy(date = ReportDateText.normalize(row.date), hours = ReportHoursText.normalize(row.hours),
            hoursBlank = if (previous?.hours != row.hours) ReportHoursText.isEmpty(row.hours) else row.hoursBlank)
        rows = rows.map { if (it.id == row.id) edited else it }
        links = links.filterNot { row.id in it.companyIds }; invalidate(); persist()
    } }
    fun clearLinks() { if (!busy) { links = emptyList(); invalidate(); persist() } }
    fun link(companyIds: List<String>, appIds: List<String>) {
        if (busy) return
        val result = comparison ?: sparseComparison?.completeDays ?: return
        if (companyIds.isEmpty() || appIds.isEmpty() || companyIds.any { id -> result.companyRows.none { it.id == id } } || appIds.any { id -> result.appServices.none { it.id == id } }) return
        val link = ReportMatchLink(companyIds.distinct(), appIds.distinct(), ServiceWorkComparison.fingerprint(result.appServices.filter { it.id in appIds }))
        links = links.filterNot { old -> old.companyIds.any { it in companyIds } || old.appIds.any { it in appIds } } + link
        invalidate(); persist()
    }
    fun addRow() {
        if (busy || pages.isEmpty() || rows.size >= 10000) return
        rows = rows + ReportRow("manual:${java.util.UUID.randomUUID()}", pages.first().id, 1, rows.size, "ردیف واردشده توسط کاربر", count = "1",
            note = "سرویس واردشده توسط شما", kind = ReportRowKind.SERVICE)
        invalidate(); persist()
    }
    fun compare() = work {
        require(reviewConfirmed) { "ابتدا جدول، ردیف‌های کنارگذاشته‌شده و بازه را بازبینی و تأیید کنید." }
        require(ReportReadCoverage.complete(pages, recognized)) { "همهٔ صفحه‌ها باید کامل خوانده شوند؛ صفحهٔ ناقص/ناخوانا را اصلاح یا صریحاً حذف کنید." }
        val selected = rows.filter { it.included }.map { it.copy(date = ReportDateText.parse(it.date) ?: it.date, hours = ReportHoursText.normalize(it.hours)) }
        require(selected.isNotEmpty()) { "هیچ ردیفی برای مقایسه انتخاب نشده است." }
        val values = selected.map { r -> requireNotNull(r.reviewed()) { "ردیف ${r.ordinal.ifBlank { (r.line + 1).toString() }} صفحهٔ ${r.page}: ${r.fieldMessages().joinToString("؛ ")}؛ خانهٔ مشخص‌شده را اصلاح کنید. صفر جایگزین نمی‌شود." } }
        val a = requireNotNull(PersianInput.date(start)) { "ابتدای بازه معتبر نیست." }
        val b = requireNotNull(PersianInput.date(end)) { "پایان بازه معتبر نیست." }
        require(a <= b && values.all { it.date in a..b }) { "بازه باید تمام روزهای جدول را دربر بگیرد." }
        val revision = sourceRevision
        val saved = repository.servicesInRangeOnce(a, b).map { s ->
            require(s.km.isFinite() && s.km >= 0 && s.hours.isFinite() && s.hours >= 0) { "یکی از سوابق برنامه مقدار معتبر ندارد؛ ابتدا آن را اصلاح کنید." }
            // Same manually-entered hours as Reports/Excel, NOT elapsed start/end time.
            AppWorkService(s.id, s.date, BigDecimal.valueOf(s.km), BigDecimal.valueOf(s.hours), s.origin, s.destination,
                s.startTime, s.endTime, ServiceType.fromWireOrNull(s.type)?.label ?: s.type, s.requestNumber)
        }
        val result: Pair<WorkComparison?, SparseHoursResult?> = withContext(Dispatchers.Default) {
            if (values.any { it.hours == null }) null to SparseHoursComparison.compare(selected, saved, a, b, links)
            else ServiceWorkComparison.compare(selected, saved, a, b, links) to null
        }
        require(revision == sourceRevision) { "سوابق برنامه حین پردازش تغییر کرد؛ دوباره مقایسه کنید تا نتیجه تازه باشد." }
        comparison = result.first; sparseComparison = result.second
    }
    fun stop() { job?.cancel() }
    override fun onCleared() { scanJob?.cancel(); super.onCleared() }
    private companion object {
        const val SCANNER_ENABLED = "document_scanner_enabled"
        const val PREVIEW_EDGE = 1600
    }
    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        job = viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { error = "پردازش متوقف شد؛ اطلاعات ثبت‌شدهٔ برنامه تغییری نکرد."; throw e }
            catch (e: OutOfMemoryError) { error = "حافظه برای این صفحه کافی نبود؛ تصویر کوچک‌تر یا PDF با صفحه‌های کمتر انتخاب کنید." }
            catch (e: Exception) {
                val detail = (listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": ")).take(240)
                error = if (detail.isNotBlank()) detail else "پردازش انجام نشد؛ فایل یا مقدارهای ورودی را بررسی کنید."
            }
            finally { busy = false; progress.value = "" }
        }
    }
}
