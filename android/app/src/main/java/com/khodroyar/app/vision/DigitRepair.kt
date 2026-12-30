package com.khodroyar.app.vision

import com.khodroyar.app.core.jalali.Jalali

/**
 * 7.0.5: repairs of classically read values that use what the whole column says (pure; unit-tested).
 *
 * The 7.0.4 reader decides every cell alone. On the first phone photo (Aban, 1726×2429, Samsung S23 FE) that left
 * a year «1415», months «48» / «080» / «0/1» and a day «260» although the 39 other dates of the page agree. A report
 * sheet is written in date order and nearly every row repeats the same year and month, so:
 *
 * - **year/month** — a date whose year/month differs from a clear majority of its ±[WINDOW] neighbours takes theirs
 *   (a month change mid-page leaves a tie, so it is never "repaired");
 * - **day** — a day that is impossible or breaks the date order is replaced only when exactly one candidate one edit
 *   away (one glyph dropped, a lone digit zero-padded, one digit changed) fits between its ordered neighbours; the cell
 *   is still shown for review. Otherwise it is left as read and flagged;
 * - **row numbers** — a row-number cell that differs from the calibrated sequence takes the sequence value when the
 *   sequence matched most rows (the row numbers are what calibrated the reader in the first place);
 * - **zeros** — a cell of only zero dots («00») is 0.
 *
 * Nothing here knows a particular month: it only uses agreement inside the page.
 */
object DigitRepair {
    /** Neighbours on each side that vote on the year/month of a date. */
    const val WINDOW = 3
    /** Votes the year/month majority needs. */
    const val MIN_VOTES = 3
    /** Share of the rows the row-number sequence must have matched before it overrides a read number. */
    const val ROW_SEQUENCE_SHARE = 0.75
    /** Share of the valid dates that must already be in order before the order is used to judge a day. */
    const val ORDERED_SHARE = 0.7

    enum class How { KEPT, YEAR_MONTH, DAY, YEAR_MONTH_AND_DAY }

    /** One date cell after repair: [text] (normalised yyyy/mm/dd when valid), whether to show it for review and why. */
    data class DateFix(val text: String, val read: String, val how: How, val review: String?)

    private data class Parts(val y: String, val m: String, val d: String)

    /** Splits a read date into year/month/day; tolerates a broken slash (8 digits = yyyymmdd). */
    private fun parts(text: String): Parts? {
        val p = text.split('/')
        if (p.size == 3 && p.all { s -> s.isNotEmpty() && s.all { it.isDigit() } }) return Parts(p[0], p[1], p[2])
        val digits = text.filter { it.isDigit() }
        if (digits.length == 8) return Parts(digits.take(4), digits.substring(4, 6), digits.takeLast(2))
        return null
    }

    private fun ym(p: Parts): String? {
        val y = p.y.toIntOrNull() ?: return null
        val m = p.m.toIntOrNull() ?: return null
        if (p.y.length != 4 || y !in 1300..1600 || p.m.length !in 1..2 || m !in 1..12) return null
        return "%04d/%02d".format(y, m)
    }

    private fun valid(ym: String, d: String): String? {
        if (d.length !in 1..2 || !d.all { it.isDigit() }) return null
        val y = ym.take(4).toInt(); val m = ym.takeLast(2).toInt(); val day = d.toInt()
        return if (Jalali.isValid(y, m, day)) Jalali.format(y, m, day) else null
    }

    /** Day candidates one edit away from [d]: a glyph dropped, a lone digit zero-padded, one digit changed. */
    private fun dayCandidates(d: String): Set<String> {
        val out = linkedSetOf<String>()
        if (d.length == 1) out += "0$d"
        if (d.length == 3) for (i in d.indices) out += d.removeRange(i, i + 1)
        if (d.length == 2) for (i in 0..1) for (ch in '0'..'9') if (ch != d[i]) out += d.substring(0, i) + ch + d.substring(i + 1)
        return out
    }

    /**
     * Repairs the date column. [texts] are the read cells top to bottom (null / "" = blank, left alone).
     * Returns one entry per input (null for blanks).
     */
    fun dates(texts: List<String?>): List<DateFix?> {
        val parsed = texts.map { t -> t?.takeIf { it.isNotBlank() }?.let { parts(it) } }
        val readYm = parsed.map { p -> p?.let { ym(it) } }
        // 1. year/month by the neighbours' majority
        val fixedYm = texts.indices.map { i ->
            if (parsed[i] == null) return@map null
            val votes = ((i - WINDOW)..(i + WINDOW)).filter { it != i && it in texts.indices }.mapNotNull { readYm[it] }
            val counts = votes.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            val top = counts.firstOrNull()
            val second = counts.getOrNull(1)?.value ?: 0
            if (top != null && top.value >= MIN_VOTES && top.value > second && 2 * top.value > votes.size && readYm[i] != top.key) top.key
            else readYm[i]
        }
        // 2. dates as they stand after the year/month repair
        val first = texts.indices.map { i ->
            val p = parsed[i] ?: return@map null
            val y = fixedYm[i] ?: return@map null
            valid(y, p.d)
        }
        // 3. order: which valid dates form the longest non-decreasing run (the rest are suspects)
        val validIdx = first.indices.filter { first[it] != null }
        val inOrder = longestNonDecreasingMembers(validIdx.map { first[it]!! }).map { validIdx[it] }.toSet()
        val useOrder = validIdx.size >= 5 && inOrder.size >= ORDERED_SHARE * validIdx.size
        fun lo(i: Int): String? = (i - 1 downTo 0).firstOrNull { it in inOrder }?.let { first[it] }
        fun hi(i: Int): String? = (i + 1 until texts.size).firstOrNull { it in inOrder }?.let { first[it] }
        fun fits(i: Int, date: String): Boolean = (lo(i)?.let { it <= date } ?: true) && (hi(i)?.let { date <= it } ?: true)

        return texts.indices.map { i ->
            val raw = texts[i]?.takeIf { it.isNotBlank() } ?: return@map null
            val p = parsed[i]
            val y = fixedYm[i]
            if (p == null || y == null) return@map DateFix(raw, raw, How.KEPT, "تاریخ خوانده‌شده معتبر نیست؛ بازبینی کنید")
            val ymChanged = y != readYm[i]
            val date = first[i]
            val okOrder = date != null && (!useOrder || i in inOrder || fits(i, date))
            if (date != null && okOrder) return@map DateFix(date, raw, if (ymChanged) How.YEAR_MONTH else How.KEPT, null)
            // the day is impossible or out of order: try the candidates one edit away
            val cands = if (!useOrder) emptyList() else dayCandidates(p.d).mapNotNull { valid(y, it) }.filter { fits(i, it) }.distinct()
            if (cands.size == 1) {
                return@map DateFix(cands[0], raw, if (ymChanged) How.YEAR_MONTH_AND_DAY else How.DAY,
                    "روز با ترتیب تاریخ‌های ستون اصلاح شد (خوانده‌شده: $raw)؛ بازبینی کنید")
            }
            val shown = date ?: "$y/${p.d}"
            DateFix(shown, raw, if (ymChanged) How.YEAR_MONTH else How.KEPT,
                if (date == null) "تاریخ خوانده‌شده معتبر نیست؛ بازبینی کنید" else "تاریخ با ترتیب ردیف‌های کناری نمی‌خواند؛ بازبینی کنید")
        }
    }

    /** Indices (into [values]) of one longest non-decreasing subsequence. */
    internal fun longestNonDecreasingMembers(values: List<String>): List<Int> {
        if (values.isEmpty()) return emptyList()
        val tails = ArrayList<Int>(); val prev = IntArray(values.size) { -1 }
        for (i in values.indices) {
            var lo = 0; var hi = tails.size
            while (lo < hi) { val mid = (lo + hi) / 2; if (values[tails[mid]] <= values[i]) lo = mid + 1 else hi = mid }
            if (lo > 0) prev[i] = tails[lo - 1]
            if (lo == tails.size) tails += i else tails[lo] = i
        }
        val out = ArrayList<Int>(); var k = tails.last()
        while (k >= 0) { out += k; k = prev[k] }
        return out.reversed()
    }

    /**
     * Row-number column: the calibrated sequence value when the sequence matched at least [ROW_SEQUENCE_SHARE] of
     * the rows, else null (keep the read value).
     */
    fun rowNumber(read: String, expected: Int, rowsMatched: Int, rowsTotal: Int): String? =
        if (rowsTotal > 0 && rowsMatched >= ROW_SEQUENCE_SHARE * rowsTotal && read != expected.toString()) expected.toString() else null

    /** Values of at least this many digits are checked for repeats… */
    const val UNIQUE_MIN_DIGITS = 3
    /** …in a column where at least this share of them are distinct (serial / voucher numbers). */
    const val UNIQUE_SHARE = 0.8

    /**
     * Rows (indices into [texts]) whose number repeats in a column of otherwise distinct numbers — the «سری» column of
     * the phone photo read «4131» for 4131, 4132 and 4133 with good template margins. Only shown for review.
     * Measured (pages of the audit + phone photo): 2 more wrong cells flagged per page set for ≤ 1 correct one.
     */
    fun repeats(texts: List<String?>): Set<Int> {
        val long = texts.mapIndexedNotNull { i, t -> t?.takeIf { it.length >= UNIQUE_MIN_DIGITS && it.all(Char::isDigit) }?.let { i to it } }
        if (long.size < 10 || long.map { it.second }.distinct().size < UNIQUE_SHARE * long.size) return emptySet()
        val count = long.groupingBy { it.second }.eachCount()
        return long.filter { count.getValue(it.second) > 1 }.map { it.first }.toSet()
    }

    /** «00», «000»… (only zero dots) → «0»; anything else unchanged. */
    fun zeros(text: String): String = if (text.length > 1 && text.all { it == '0' }) "0" else text
}
