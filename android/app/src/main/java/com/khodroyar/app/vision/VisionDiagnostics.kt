package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import java.util.Locale

/** Latin digits and "." in the log/file names whatever the phone language (fa locale would print ۱۲٫۳). */
internal fun us(format: String, vararg args: Any?): String = String.format(Locale.US, format, *args)

/**
 * 7.0.3 «گزارش عیب‌یابی» of the offline report reader (pure; unit-tested).
 *
 * Records EVERYTHING one read did — device/model facts, every preparation step, the table grid, and for every model
 * call: the exact image (via [Sink]), the exact prompts, the raw answer with each token and its probability, the
 * timings and what the parser made of it — then the final table. The owner asked for this so a wrong read on the
 * phone can be diagnosed from facts instead of guesses.
 *
 * Privacy: nothing leaves the phone. Entries live in memory, images in the app's private cache; a file is written
 * to Documents or shared ONLY when the user taps the export/share button ([VisionDiagnosticsExport]).
 */
class VisionDiagnostics(private val sink: Sink? = null, private val clock: () -> Long = { System.currentTimeMillis() }) {

    /** Where crop images go (Android: PNG files in the private cache). */
    interface Sink {
        fun image(name: String, image: Gray)
        fun overlay(name: String, page: Gray, grid: TableGrid.Grid)
    }

    data class Entry(val atMs: Long, val tag: String, val text: String) {
        fun line(): String = us("[%7.1fs] %-7s %s", atMs / 1000.0, tag, text)
    }

    private val startedAt = clock()
    private val lock = Any()
    private val entries = ArrayList<Entry>()
    private val meta = LinkedHashMap<String, Any?>()
    private val steps = ArrayList<Map<String, Any?>>()
    private val calls = ArrayList<Map<String, Any?>>()
    private var gridInfo: Map<String, Any?>? = null
    private var resultInfo: Any? = null
    private var failure: String? = null
    private val images = ArrayList<String>()

    /** Live listener for the on-screen panel (called on the reading thread). */
    @Volatile var listener: ((Entry) -> Unit)? = null

    val callCount: Int get() = synchronized(lock) { calls.size }
    fun snapshot(): List<Entry> = synchronized(lock) { entries.toList() }
    fun imageNames(): List<String> = synchronized(lock) { images.toList() }

    fun log(tag: String, text: String) {
        val e = Entry(clock() - startedAt, tag, text)
        synchronized(lock) { entries += e }
        listener?.invoke(e)
    }

    fun meta(key: String, value: Any?) { synchronized(lock) { meta[key] = value } }

    /** A preparation step with its facts (sizes, flags, timings). */
    fun step(name: String, facts: Map<String, Any?>) {
        synchronized(lock) { steps += linkedMapOf<String, Any?>("step" to name, "atMs" to clock() - startedAt) + facts }
        log("PREP", name + " · " + facts.entries.joinToString(" · ") { "${it.key}=${it.value.toLogString()}" })
    }

    fun image(name: String, image: Gray) {
        val file = "$name.png"
        runCatching { sink?.image(file, image) }.onSuccess { if (sink != null) synchronized(lock) { images += file } }
    }

    fun grid(page: Gray, grid: TableGrid.Grid) {
        val info = linkedMapOf<String, Any?>(
            "pageW" to page.w, "pageH" to page.h, "ruled" to grid.ruled,
            "preamble" to grid.preamble?.let { "${it.first}..${it.last}" },
            "rows" to grid.rows.map { "${it.first}..${it.last}" },
            "columnsRtl" to grid.columns.map { "${it.first}..${it.last}" },
            "columnSignature" to grid.columnSignature().map { it.toDouble() },
            // 7.0.4: per-row columns of the lattice (null for the straight 7.0.3 grid).
            "rowColumnsRtl" to grid.rowColumns?.map { cs -> cs.map { "${it.first}..${it.last}" } },
        )
        synchronized(lock) { gridInfo = info }
        val heights = grid.rows.drop(1).map { it.last - it.first + 1 }.sorted()
        log("GRID", "صفحه ${page.w}×${page.h} · خط‌دار=${grid.ruled} · ${grid.rows.size} ردیف (اولی عنوان ${grid.rows.firstOrNull()?.let { "${it.first}..${it.last}" }}) · " +
            "${grid.columns.size} ستون · کادر بالای جدول=${grid.preamble?.let { "${it.first}..${it.last}" } ?: "ندارد"} · " +
            "ارتفاع ردیف میانه=${heights.getOrNull(heights.size / 2) ?: 0}px")
        log("GRID", "ستون‌ها (راست→چپ): " + grid.columns.joinToString(" | ") { "${it.first}..${it.last}" })
        runCatching { sink?.overlay("page-grid.png", page, grid) }.onSuccess { if (sink != null) synchronized(lock) { images += "page-grid.png" } }
    }

    /**
     * One model call. Returns its number. [verdict] is filled in later via [verdict] once the answer is parsed.
     */
    fun call(kind: String, label: String, image: Gray, system: String, prompt: String, maxTokens: Int,
        ok: Boolean, error: String, text: String, pieces: List<String>, probs: FloatArray,
        encodeMs: Long, generateMs: Long, promptTokens: Int): Int {
        val id = synchronized(lock) { calls.size + 1 }
        val file = us("calls/%03d-%s.png", id, kind)
        val saved = runCatching { sink?.image(file, image) }.isSuccess && sink != null
        val minProb = probs.minOrNull()
        val record = linkedMapOf<String, Any?>(
            "id" to id, "kind" to kind, "label" to label, "atMs" to clock() - startedAt,
            "image" to if (saved) file else null, "imageW" to image.w, "imageH" to image.h,
            "imageTokensEstimate" to VisionCrops.tokens(image.w, image.h), "promptTokens" to promptTokens,
            "system" to system, "prompt" to prompt, "maxTokens" to maxTokens,
            "ok" to ok, "error" to error, "encodeMs" to encodeMs, "generateMs" to generateMs,
            "outputTokens" to pieces.size, "minProb" to minProb?.toDouble(), "text" to text,
            "tokens" to pieces.indices.map { listOf(pieces[it], probs.getOrElse(it) { 0f }.toDouble()) },
        )
        synchronized(lock) { calls += record; if (saved) images += file }
        log("CALL", "#$id $label · تصویر ${image.w}×${image.h} · ورودی $promptTokens توکن · رمزگذاری ${encodeMs}ms · " +
            "تولید ${generateMs}ms (${pieces.size} توکن، کمترین احتمال ${minProb?.let { us("%.2f", it) } ?: "-"})" +
            if (ok) "" else " · خطا: $error")
        log("ANSWER", "#$id " + text.replace('\n', ' ').let { if (it.length > 400) it.take(400) + "…" else it })
        return id
    }

    /** What the parser made of call [id] (e.g. "10 مقدار، انتظار 10" or "تعداد نمی‌خواند → نصف می‌شود"). */
    fun verdict(id: Int, verdict: String) {
        synchronized(lock) {
            val i = calls.indexOfFirst { it["id"] == id }
            if (i >= 0) calls[i] = calls[i] + ("verdict" to verdict)
        }
        log("PARSE", "#$id $verdict")
    }

    fun result(read: ReportRead) {
        val rows = read.rows.map { r ->
            linkedMapOf<String, Any?>("index" to r.index, "issue" to r.issue, "cells" to r.cells.map { c ->
                linkedMapOf<String, Any?>("field" to c.field.name, "header" to c.header, "raw" to c.raw, "value" to c.value,
                    "confidence" to c.confidence.toDouble(), "readable" to c.readable, "needsReview" to c.needsReview, "issue" to c.issue)
            })
        }
        synchronized(lock) {
            resultInfo = linkedMapOf<String, Any?>("headers" to read.headers, "fields" to read.fields.map { it.name },
                "templateNote" to read.templateNote, "elapsedMs" to read.elapsedMs, "uncertain" to read.uncertainCount,
                "totals" to read.totalChecks.map { t -> linkedMapOf<String, Any?>("column" to t.column + 1, "printed" to t.printed, "sum" to t.sum, "matches" to t.matches) },
                "rows" to rows)
        }
        log("DONE", "${read.rows.size} ردیف · ${read.uncertainCount} نامطمئن · ${read.elapsedMs / 1000} ثانیه · ${callCount} فراخوانی مدل")
        log("DONE", "عنوان‌ها (راست→چپ): " + read.headers.joinToString(" | ") { it.ifBlank { "—" } })
    }

    fun fail(message: String) {
        synchronized(lock) { failure = message }
        log("ERROR", message)
    }

    /** Human-readable log, one line per entry. */
    fun logText(): String = snapshot().joinToString("\n") { it.line() }

    /** Everything as one JSON document (report.json inside the export). */
    fun reportJson(): String = synchronized(lock) {
        Json.write(linkedMapOf<String, Any?>(
            "format" to "khodroyar-vision-diagnostics/1",
            "meta" to meta, "failure" to failure, "steps" to steps, "grid" to gridInfo,
            "calls" to calls, "result" to resultInfo, "images" to images,
            "log" to entries.map { it.line() },
        ))
    }

    private fun Any?.toLogString(): String = when (this) {
        null -> "-"
        is Double -> us("%.3f", this)
        is Float -> us("%.3f", this)
        is Collection<*> -> joinToString(",", "[", "]")
        else -> toString()
    }

    /** Minimal JSON writer (no Android dependency, so the export format is unit-tested on the JVM). */
    object Json {
        fun write(value: Any?): String = StringBuilder().also { write(it, value, 0) }.toString()

        private fun write(sb: StringBuilder, v: Any?, depth: Int) {
            when (v) {
                null -> sb.append("null")
                is String -> quote(sb, v)
                is Boolean -> sb.append(v)
                is Int, is Long, is Short, is Byte -> sb.append(v)
                is Double -> if (v.isFinite()) sb.append(v) else sb.append("null")
                is Float -> if (v.isFinite()) sb.append(v.toDouble()) else sb.append("null")
                is Number -> sb.append(v.toString())
                is IntRange -> quote(sb, "${v.first}..${v.last}")
                is FloatArray -> write(sb, v.map { it.toDouble() }, depth)
                is Map<*, *> -> {
                    sb.append('{')
                    var first = true
                    for ((k, value) in v) {
                        if (!first) sb.append(','); first = false
                        sb.append('\n').append("  ".repeat(depth + 1))
                        quote(sb, k.toString()); sb.append(": ")
                        write(sb, value, depth + 1)
                    }
                    if (!first) sb.append('\n').append("  ".repeat(depth))
                    sb.append('}')
                }
                is Iterable<*> -> {
                    sb.append('[')
                    var first = true
                    // Short scalar lists (token pairs, ranges) stay on one line; nested objects get their own lines.
                    val flat = v.all { it == null || it is String || it is Number || it is Boolean || (it is List<*> && it.all { x -> x !is Map<*, *> && x !is List<*> }) }
                    for (item in v) {
                        if (!first) sb.append(if (flat) ", " else ","); first = false
                        if (!flat) sb.append('\n').append("  ".repeat(depth + 1))
                        write(sb, item, depth + 1)
                    }
                    if (!first && !flat) sb.append('\n').append("  ".repeat(depth))
                    sb.append(']')
                }
                else -> quote(sb, v.toString())
            }
        }

        fun quote(sb: StringBuilder, s: String) {
            sb.append('"')
            for (c in s) when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append(us("\\u%04x", c.code))
                else -> sb.append(c)
            }
            sb.append('"')
        }
    }
}
