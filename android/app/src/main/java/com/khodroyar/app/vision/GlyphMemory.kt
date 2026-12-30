package com.khodroyar.app.vision

import java.io.File
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 7.0.6 «حافظهٔ خواندن»: what a printed header title or text cell (مبداء / مقصد) looked like and what it says, so the
 * next page of the same company form needs no model call for it (pure; unit-tested). The key is the ink signature of
 * [TextColumnClusters] (word cropped, 96×24, blurred, normalised); a cell is recognised when a remembered one is at
 * least [MIN_SIMILARITY] alike, has nearly the same width/height ratio, and no remembered cell saying something
 * else is almost as alike.
 *
 * Measured on the audited sheets (Aban photo + Aban 7.0.3 page, Ordibehesht, Shahrivar; truth from the audit):
 * - text cells of one month against the cells of another month: same word median 0.88, two DIFFERENT words at most
 *   0.67 (aspect gate or not). At 0.80, 492 of the 501 cells whose word the other month printed were found, 0 wrong.
 * - header titles: the same column across months mostly 0.79–0.98; two different columns never above 0.60.
 *
 * Entries come from the model's own answers (`user = false`, kept with the model's confidence, so a doubtful read
 * stays shown for review) and from tables the user confirmed (`user = true`, they win: a fixed spelling is never read
 * wrong again). Only words and titles are kept — never a date, km or amount — and only on the phone.
 */
class GlyphMemory(entries: List<Entry> = emptyList()) {
    enum class Kind(val code: Char) { HEADER('H'), TEXT('T') }

    /** [q] = the signature quantised to one signed byte per pixel ([quantise]). */
    class Entry(val kind: Kind, val slot: Int, val aspect: Double, val q: ByteArray, val text: String,
        val confidence: Float, val user: Boolean, var used: Long) {
        val v: DoubleArray by lazy { dequantise(q) }
    }

    data class Hit(val text: String, val confidence: Float, val user: Boolean, val similarity: Double)

    private val list = entries.toMutableList()
    /** Something was added, refreshed or removed since loading. */
    var changed = false; private set
    val size: Int get() = list.size
    val confirmedCount: Int get() = list.count { it.user }
    internal fun entries(): List<Entry> = list.toList()

    private fun alike(e: Entry, kind: Kind, slot: Int, s: TextColumnClusters.Signature): Double? {
        if (e.kind != kind || e.slot != slot || abs(ln(s.aspect / e.aspect)) >= TextColumnClusters.MAX_LOG_ASPECT) return null
        return GlyphOps.dot(e.v, s.v)
    }

    /**
     * The remembered text for [s], or null. A user-confirmed entry beats a model answer; when two remembered cells
     * that say different things are both alike (within [AMBIGUITY]), nothing is taken from memory.
     */
    fun lookup(kind: Kind, slot: Int, s: TextColumnClusters.Signature?, now: Long = System.currentTimeMillis()): Hit? {
        if (s == null) return null
        val near = list.mapNotNull { e -> alike(e, kind, slot, s)?.takeIf { it >= MIN_SIMILARITY }?.let { e to it } }
        if (near.isEmpty()) return null
        val pool = near.filter { it.first.user }.ifEmpty { near }
        val (best, sim) = pool.maxBy { it.second }
        if (pool.any { (e, x) -> e.text != best.text && x >= sim - AMBIGUITY }) return null
        if (best.used != now) { best.used = now; changed = true }
        return Hit(best.text, if (best.user) 1f else best.confidence, best.user, sim)
    }

    /**
     * Keeps [text] for [s]. A user entry replaces every alike entry that says something else; a model answer never
     * replaces (or joins) a user entry. A near copy (≥ [DUPLICATE]) of an entry with the same text only refreshes it,
     * otherwise the new rendering is added too (another month's print of the same word widens what is recognised).
     */
    fun remember(kind: Kind, slot: Int, s: TextColumnClusters.Signature?, text: String, confidence: Float, user: Boolean,
        now: Long = System.currentTimeMillis()) {
        val clean = text.replace(Regex("[\\t\\r\\n]+"), " ").trim()
        if (s == null || clean.isEmpty()) return
        val near = list.mapNotNull { e -> alike(e, kind, slot, s)?.takeIf { it >= MIN_SIMILARITY }?.let { e to it } }
        if (!user && near.any { it.first.user }) return
        val others = near.filter { it.first.text != clean }.map { it.first }
        if (others.isNotEmpty()) { list.removeAll(others.toSet()); changed = true }
        val twin = near.firstOrNull { (e, x) -> e.text == clean && x >= DUPLICATE && (e.user || !user) }
        if (twin != null) { twin.first.used = now; changed = true; return }
        if (user) list.removeAll { e -> e.text == clean && !e.user && near.any { it.first === e } }
        list += Entry(kind, slot, s.aspect, quantise(s.v), clean, confidence.coerceIn(0f, 1f), user, now)
        changed = true
        trim()
    }

    /** Keeps at most [MAX_ENTRIES]: the least recently used model answers go first, then old confirmed ones. */
    private fun trim() {
        if (list.size <= MAX_ENTRIES) return
        val drop = list.sortedWith(compareBy<Entry> { it.user }.thenBy { it.used }).take(list.size - MAX_ENTRIES).toSet()
        list.removeAll(drop)
    }

    fun clear() { if (list.isNotEmpty()) changed = true; list.clear() }

    /**
     * A table the user confirmed: every readable, non-empty text cell (its value as the user left it) is remembered
     * as confirmed, once per rendering — a cell already recognised as the same confirmed word adds nothing.
     */
    fun learn(rows: List<ReportRowRead>, now: Long = System.currentTimeMillis()) {
        for (row in rows) for (cell in row.cells) {
            val sig = cell.glyph ?: continue
            if (!cell.readable || cell.value.isBlank()) continue
            val known = lookup(Kind.TEXT, 0, sig, now)
            if (known != null && known.user && known.text == cell.value.trim()) continue
            remember(Kind.TEXT, 0, sig, cell.value, 1f, user = true, now = now)
        }
    }

    /** One line per entry: kind, slot, user, last use, confidence, aspect, base64 signature, text (last; no tabs). */
    fun encode(): String = list.joinToString("\n", postfix = if (list.isEmpty()) "" else "\n") { e ->
        listOf(e.kind.code, e.slot, if (e.user) 1 else 0, e.used, e.confidence, e.aspect, Base64.encode(e.q), e.text).joinToString("\t")
    }

    companion object {
        const val MIN_SIMILARITY = 0.80
        const val AMBIGUITY = 0.05
        const val DUPLICATE = 0.97
        const val MAX_ENTRIES = 400
        const val FORMAT = "khodroyar-glyph-memory 1"

        /** Header slots are per column AND per column count (one form's column 3 is not another form's). */
        fun headerSlot(column: Int, columns: Int) = columns * 100 + column

        fun quantise(v: DoubleArray): ByteArray {
            val m = v.maxOfOrNull { abs(it) }?.takeIf { it > 0 } ?: return ByteArray(v.size)
            return ByteArray(v.size) { (v[it] / m * 127).roundToInt().coerceIn(-127, 127).toByte() }
        }

        fun dequantise(q: ByteArray): DoubleArray {
            val v = DoubleArray(q.size) { q[it].toDouble() }
            val mean = v.average(); for (i in v.indices) v[i] -= mean
            val n = sqrt(v.sumOf { it * it }) + 1e-9
            for (i in v.indices) v[i] /= n
            return v
        }

        fun decode(s: String): GlyphMemory {
            val lines = s.lineSequence().filter { it.isNotBlank() }.toList()
            if (lines.firstOrNull() != FORMAT) return GlyphMemory()
            return GlyphMemory(lines.drop(1).mapNotNull { line ->
                runCatching {
                    val p = line.split('\t', limit = 8)
                    val kind = Kind.entries.first { it.code == p[0].single() }
                    Entry(kind, p[1].toInt(), p[5].toDouble(), Base64.decode(p[6]), p[7], p[4].toFloat(), p[2] == "1", p[3].toLong())
                }.getOrNull()?.takeIf { it.q.size == SIGNATURE_SIZE && it.text.isNotBlank() }
            })
        }

        /** 96 × 24, as [TextColumnClusters.signature]. */
        const val SIGNATURE_SIZE = 96 * 24
    }
}

/** The memory file in the app's private storage ([file] is `filesDir/vision/glyph-memory.txt` on the phone). */
class GlyphMemoryStore(private val file: File) {
    fun load(): GlyphMemory = runCatching { if (file.exists()) GlyphMemory.decode(file.readText()) else GlyphMemory() }.getOrElse { GlyphMemory() }

    fun save(memory: GlyphMemory) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(GlyphMemory.FORMAT + "\n" + memory.encode())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    fun clear() { file.delete() }
}
