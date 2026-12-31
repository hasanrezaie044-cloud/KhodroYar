package com.khodroyar.app.vision

import com.khodroyar.app.scanner.core.Gray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * 7.0.4 hybrid reader: table lattice (per-row column rules), digits read WITHOUT the model from templates the page
 * teaches itself (its «ردیف» column), text-cell grouping, fuzzy header titles. Pure JVM on a SYNTHETIC sheet (seven-
 * segment digits, dot zeros, slashes, two "word" shapes, optionally bent column rules) — it proves the mechanics and
 * that nothing depends on one month's values or on a font. Accuracy on real sheets was measured separately (pre-7.0.4
 * audit) and is shown on a phone only by the exported diagnostic report; no real sheet is committed.
 */
class VisionHybridReaderTest {

    // ------------------------------------------------------------------ synthetic sheet

    private class Sheet(val page: Gray, val values: List<List<String>>) // values[r-1][c], RTL column index

    private object Draw {
        const val H = 18; const val W = 10; const val S = 2
        // Seven segments: a top, b upper right, c lower right, d bottom, e lower left, f upper left, g middle.
        val SEG = mapOf('1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc", '5' to "afgcd", '6' to "afgedc",
            '7' to "abc", '8' to "abcdefg", '9' to "abcdfg")

        fun rect(g: Gray, x0: Int, y0: Int, w: Int, h: Int) {
            for (y in y0 until y0 + h) for (x in x0 until x0 + w) if (x in 0 until g.w && y in 0 until g.h) g[x, y] = 0
        }

        /** One glyph with its left edge at [x], vertically centred on [cy]; returns its advance. */
        fun glyph(g: Gray, ch: Char, x: Int, cy: Int, latin: Boolean = false): Int {
            val top = cy - H / 2
            when {
                ch == '0' && latin -> { for (s in "abcdef") seg(g, s, x, top); return W + 4 } // Latin zero: full height
                ch == '0' -> { rect(g, x, cy - 2, 4, 4); return 4 + 4 }            // Persian zero: a dot
                ch == '/' -> { for (i in 0 until H) rect(g, x + (7 - i * 7 / (H - 1)), top + i, S, 1); return 9 + 4 }
                else -> {
                    for (s in SEG.getValue(ch)) seg(g, s, x, top)
                    return W + 4
                }
            }
        }

        private fun seg(g: Gray, s: Char, x: Int, top: Int) {
            val m = H / 2
            when (s) {
                'a' -> rect(g, x, top, W, S); 'd' -> rect(g, x, top + H - S, W, S); 'g' -> rect(g, x, top + m - 1, W, S)
                'b' -> rect(g, x + W - S, top, S, m + 1); 'c' -> rect(g, x + W - S, top + m - 1, S, H - m + 1)
                'f' -> rect(g, x, top, S, m + 1); 'e' -> rect(g, x, top + m - 1, S, H - m + 1)
            }
        }

        fun text(g: Gray, s: String, cx: Int, cy: Int, latin: Boolean = false) {
            val width = s.sumOf { when (it) { '0' -> if (latin) W + 4 else 8; '/' -> 13; else -> W + 4 } } - 4
            var x = cx - width / 2
            for (ch in s) x += glyph(g, ch, x, cy, latin)
        }

        /** Two different connected "words" (wider than any digit), as مبداء/مقصد print the same city again and again. */
        fun word(g: Gray, kind: Int, cx: Int, cy: Int) {
            if (kind == 0) { rect(g, cx - 30, cy + 2, 60, 4); rect(g, cx - 30, cy - 8, 4, 14); rect(g, cx + 10, cy - 8, 4, 14) }
            else { rect(g, cx - 20, cy + 2, 40, 4); rect(g, cx - 20, cy - 10, 4, 16); rect(g, cx - 2, cy - 4, 4, 10); rect(g, cx + 16, cy - 10, 4, 16) }
        }
    }

    /**
     * 41 rows (header + 40) × 11 columns, RTL: 0 row number (first = [firstRow]), 1 date, 2–3 words, 4–10 numbers
     * (7–9 mostly the «٠» dot). [bend] = how far (px) the column rules drift sideways from the top of the table to
     * the bottom, as on a scanned sheet; [seed] changes every value (a different month).
     */
    private fun sheet(firstRow: Int = 1, bend: Int = 0, seed: Int = 1, latinZero: Boolean = false,
        extra: (g: Gray, centre: (Int, Int) -> Pair<Int, Int>, values: List<List<String>>) -> Unit = { _, _, _ -> }): Sheet {
        val widths = listOf(70, 170, 150, 150, 110, 110, 100, 90, 90, 90, 110) // RTL
        val rowH = 40; val top = 120; val left = 40
        val w = left * 2 + widths.sum(); val h = top + rowH * 41 + 60
        val g = Gray(w, h, ByteArray(w * h) { 255.toByte() })
        val rng = java.util.Random(seed.toLong())
        // Preamble: a title box (only its outline, no column rules).
        Draw.rect(g, left, 30, w - 2 * left, 2); Draw.rect(g, left, 90, w - 2 * left, 2)
        Draw.rect(g, left, 30, 2, 62); Draw.rect(g, w - left - 2, 30, 2, 62)
        val bottom = top + rowH * 41
        for (i in 0..41) Draw.rect(g, left, top + i * rowH, w - 2 * left, 2)
        // Column rules (LTR x of the boundaries), each shifted by the bend at that height.
        val bounds = ArrayList<Int>(); var x = left; bounds += x
        for (cw in widths.reversed()) { x += cw; bounds += x }
        fun shift(y: Int) = (bend * (y - top).toDouble() / (bottom - top)).roundToInt()
        for (y in top..bottom + 1) for (b in bounds) Draw.rect(g, b + shift(y), y, 2, 1)
        fun centre(r: Int, c: Int): Pair<Int, Int> {
            val cy = top + r * rowH + rowH / 2 + 1
            val ltr = 10 - c
            return (bounds[ltr] + bounds[ltr + 1]) / 2 + shift(cy) to cy
        }
        val values = ArrayList<List<String>>()
        var km = 1000 + rng.nextInt(4000)
        for (r in 1..40) {
            val day = ((r + 1) / 2).coerceIn(1, 30)
            km += 20 + rng.nextInt(400)
            val row = listOf(
                (firstRow + r - 1).toString(),
                "1405/08/" + day.toString().padStart(2, '0'),
                if (rng.nextInt(3) == 0) "B" else "A",
                if (rng.nextInt(2) == 0) "B" else "A",
                km.toString(),
                (rng.nextInt(9) + 1).toString(),
                if (rng.nextInt(4) == 0) "0" else (rng.nextInt(90) + 10).toString(),
                if (rng.nextInt(5) == 0) (rng.nextInt(900) + 100).toString() else "0",
                if (rng.nextInt(6) == 0) (rng.nextInt(90) + 10).toString() else "0",
                if (r == 25) "" else if (rng.nextInt(7) == 0) (rng.nextInt(9000) + 1000).toString() else "0",
                (rng.nextInt(9000) + 100).toString(),
            )
            row.forEachIndexed { c, v ->
                val (cx, cy) = centre(r, c)
                when {
                    v.isEmpty() -> Unit
                    c == 2 || c == 3 -> Draw.word(g, if (v == "A") 0 else 1, cx, cy)
                    else -> Draw.text(g, v, cx, cy, latinZero)
                }
            }
            values += row
        }
        for (c in 0 until 11) { val (cx, cy) = centre(0, c); Draw.word(g, c % 2, cx, cy) } // header titles
        extra(g, ::centre, values)
        return Sheet(g, values)
    }

    // ------------------------------------------------------------------ lattice

    @Test fun latticeFollowsBentColumnRulesRowByRow() {
        val s = sheet(bend = 40)
        val lattice = TableLattice.detect(s.page)
        assertNotNull(lattice); lattice!!
        assertEquals(41, lattice.rows.size)
        assertEquals(11, lattice.columns)
        assertEquals(2, lattice.preamble.size) // title box (y 30–90) + the gap above the table (y 90–120)
        // The rules really bend ~40 px, and every row's cells follow them (a straight grid would cut into neighbours).
        assertTrue("drift ${lattice.maxDrift()}", lattice.maxDrift() in 30..50)
        val grid = lattice.toGrid()
        assertEquals(41, grid.rowColumns!!.size)
        assertTrue(grid.column(40, 4).first - grid.column(1, 4).first >= 30)
        assertEquals(grid.columns[4], grid.column(-1, 4)) // out of range → the straight column
    }

    @Test fun noLatticeOnAPageWithoutColumnRules() {
        val g = Gray(600, 600, ByteArray(600 * 600) { 255.toByte() })
        for (i in 0..10) for (x in 20 until 580) g[x, 40 + i * 50] = 0
        assertNull(TableLattice.detect(g))
    }

    // ------------------------------------------------------------------ digits without the model

    private fun assertReadsEveryDigitCell(s: Sheet, ct: ClassicTable) {
        val wrong = mutableListOf<String>()
        for (r in 1..40) for (c in listOf(0, 1, 4, 5, 6, 7, 8, 9, 10)) {
            val want = s.values[r - 1][c]
            val got = if (ct.reader.cell(r, c).count() == 0) "" else ct.reader.read(r, c, date = c == ct.dateColumn).text
            if (got != want) wrong += "r$r c$c: «$got» ≠ «$want»"
        }
        assertTrue(wrong.joinToString("; "), wrong.isEmpty())
    }

    @Test fun digitsAreLearnedFromTheRowColumnAndReadWithoutTheModel() {
        val s = sheet(bend = 40)
        val ct = ClassicTable.analyse(s.page)
        assertNotNull(ct); ct!!
        assertTrue(ct.summary().toString(), ct.ready)
        assertEquals(0, ct.reader.rowColumn)
        val cal = ct.reader.calibration!!
        assertEquals(0, cal.offset)
        assertEquals(40, cal.rowsMatched)
        assertTrue(cal.digitsMissing.isEmpty())
        assertFalse("a Persian page keeps the dot zero", cal.latinZero)
        assertEquals(1, ct.dateColumn)
        assertEquals(40, ct.datesValid)
        assertEquals(40, ct.datesOrdered)
        assertTrue(ct.confident)
        assertEquals(40 * 1000 + 40, ct.score)
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun aFormPrintingTheLatinZeroLearnsItFromTheRowNumbers() {
        // 7.1.2: the 1403 form (and maybe a 1406 one) prints 10, 20, 30, 40 and every zero as a full-height «0». 7.1.1
        // only knew the Persian dot, so the phone read 1403/02/01 as «1493/62/61» and 120 km as «126».
        val s = sheet(seed = 4, latinZero = true)
        val ct = ClassicTable.analyse(s.page)
        assertNotNull(ct); ct!!
        assertTrue(ct.summary().toString(), ct.ready)
        val cal = ct.reader.calibration!!
        assertTrue(ct.summary().toString(), cal.latinZero)
        assertEquals(0, cal.offset)
        assertEquals(40, cal.rowsMatched)
        assertEquals(4, cal.templates['0']) // from 10, 20, 30, 40
        assertEquals(true, ct.summary()["latinZero"])
        assertEquals(40, ct.datesValid)
        assertTrue(ct.confident)
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun anotherMonthWithOtherValuesReadsJustAsWell() {
        // Different km, dates, words and zeros (seed) and straight rules: nothing is tied to one month's values.
        val s = sheet(seed = 7)
        val ct = ClassicTable.analyse(s.page)!!
        assertTrue(ct.ready)
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun aSecondPageStartingAtRow41IsCalibratedWithAnOffset() {
        val s = sheet(firstRow = 41, seed = 3)
        val ct = ClassicTable.analyse(s.page)!!
        assertTrue(ct.summary().toString(), ct.ready)
        assertEquals(40, ct.reader.calibration!!.offset)
        assertEquals(41, ct.summary()["firstRowNumber"])
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun aZeroDotAloneReadsAsZeroAndAnEmptyCellStaysEmpty() {
        val s = sheet(seed = 5)
        val ct = ClassicTable.analyse(s.page)!!
        val zeroRow = (1..40).first { s.values[it - 1][8] == "0" }
        assertEquals("0", ct.reader.read(zeroRow, 8).text)
        assertNull(ct.reader.read(zeroRow, 8).margin) // no template needed for a zero
        assertEquals(0, ct.reader.cell(25, 9).count())
    }

    @Test fun digitAndTextColumnsAreToldApartByTheShapeOfTheInk() {
        val ct = ClassicTable.analyse(sheet(bend = 20).page)!!
        for (c in 0 until 11) {
            val (like, inked) = ct.reader.digitShape(c)
            val share = like.toDouble() / inked
            if (c == 2 || c == 3) assertTrue("col $c $like/$inked", share < ReportVisionPipeline.DIGIT_SHAPE_SHARE)
            else assertTrue("col $c $like/$inked", share >= ReportVisionPipeline.DIGIT_SHAPE_SHARE)
        }
    }

    // ------------------------------------------------------------------ text columns: one model call per group

    @Test fun textCellsPrintingTheSameWordFormOneGroup() {
        val s = sheet(bend = 30, seed = 11)
        val ct = ClassicTable.analyse(s.page)!!
        for (c in listOf(2, 3)) {
            val res = TextColumnClusters.group(ct.lattice.rows.size) { r -> ct.reader.cell(r, c) }
            assertTrue(res.blank.isEmpty())
            // Every group is pure (one word) and the two words give two groups → 2 model calls instead of 40.
            val byWord = res.groups.map { g -> g.rows.map { s.values[it - 1][c] }.toSet() }
            assertTrue("col $c $byWord", byWord.all { it.size == 1 })
            assertEquals("col $c", 2, res.groups.size + res.tiny.size)
            assertEquals(40, res.groups.sumOf { it.rows.size } + res.tiny.size)
        }
    }

    // ------------------------------------------------------------------ 7.0.5: stray marks, broken strokes, tails

    @Test fun aStrayMarkBesideTheNumberIsNotReadAsADigit() {
        // A «1»-like stroke near the left rule of a two-digit cell (on the phone photo: «25103» for 2573, «200» for 80).
        var row = -1
        val s = sheet(seed = 9) { g, centre, values ->
            row = (1..40).first { values[it - 1][6].length == 2 }
            val (cx, cy) = centre(row, 6)
            Draw.rect(g, cx - 44, cy - Draw.H / 2, 2, Draw.H)
        }
        val ct = ClassicTable.analyse(s.page)!!
        assertEquals(s.values[row - 1][6], ct.reader.read(row, 6).text)
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun aStrokeBrokenAtAFaintJointIsJoinedButTwoWholeGlyphsAreNot() {
        val ct = ClassicTable.analyse(sheet(seed = 2).page)!!
        val h = ct.reader.digitHeight.roundToInt()
        fun bar(x: Int, y: Int, w: Int, hh: Int): GlyphOps.Glyph {
            val m = GlyphOps.Mask(w, hh); m.px.fill(true); return GlyphOps.Glyph(x, y, x + w, y + hh, w * hh, m)
        }
        // A whole left half and a partial right half, 1 px apart (an «8» printed in two pieces) → one glyph.
        assertEquals(1, ct.reader.join(listOf(bar(0, 0, 4, h), bar(5, 0, 3, h / 2))).size)
        // Two whole glyphs 1 px apart (a «2» touching the slash) stay two.
        assertEquals(2, ct.reader.join(listOf(bar(0, 0, 6, h), bar(7, 0, 3, h))).size)
        // A zero dot next to a digit stays a separate dot.
        assertEquals(2, ct.reader.join(listOf(bar(0, 0, 4, h), bar(5, h / 2, 3, 3))).size)
        // Pieces farther apart are never joined.
        assertEquals(2, ct.reader.join(listOf(bar(0, 0, 4, h), bar(8, 0, 3, h / 2))).size)
    }

    @Test fun aTailCrossingFromTheRowAboveDoesNotSplitAWordGroup() {
        // Long strokes of the row above cross the rule into a few word cells (Aban phone photo: 4 singleton groups).
        val tailRows = listOf(4, 10, 17, 24)
        val s = sheet(seed = 11) { g, centre, _ ->
            for (r in tailRows) { val (cx, cy) = centre(r, 2); Draw.rect(g, cx - 55, cy - 26, 3, 16) }
        }
        val ct = ClassicTable.analyse(s.page)!!
        val res = TextColumnClusters.group(ct.lattice.rows.size) { r -> ct.reader.cell(r, 2) }
        val byWord = res.groups.map { g -> g.rows.map { s.values[it - 1][2] }.toSet() }
        assertTrue("$byWord", byWord.all { it.size == 1 })
        assertEquals("${res.groups.map { it.rows }} tiny ${res.tiny}", 2, res.groups.size + res.tiny.size)
    }

    // ------------------------------------------------------------------ 7.0.7: stray stroke, punch holes, repaired dates

    @Test fun aStrayStrokeAtTheFarEndOfAZeroCellDoesNotHideTheZeroDot() {
        // Aban phone photo row 29: a stroke high up at the far end of a «٠» cell moved the digit band, the real dot
        // was dropped as a speck and the stroke was read as «5».
        var row = -1
        val s = sheet(seed = 3) { g, centre, values ->
            row = (1..40).first { values[it - 1][8] == "0" }
            val (cx, cy) = centre(row, 8)
            Draw.rect(g, cx - 35, cy - 16, 3, 13)
        }
        val ct = ClassicTable.analyse(s.page)!!
        assertEquals("0", ct.reader.read(row, 8).text)
        assertReadsEveryDigitCell(s, ct)
    }

    @Test fun aPunchHoleTouchingANumberIsReportedButCleanCellsAreNot() {
        // Mordad CamScanner page: the shadow of a punch hole took the «1» of «1639» away with it.
        var row = -1
        val s = sheet(seed = 5) { g, centre, values ->
            row = (1..40).first { values[it - 1][10].length == 4 }
            val (cx, cy) = centre(row, 10)
            // a wide ring (the shadow of a hole), overlapping the first digit: wider than three digits are tall
            val ox = cx - 30
            for (y in cy - 14..cy + 14) for (x in ox - 34..ox + 34) {
                val d = kotlin.math.hypot((x - ox) / 31.0, (y - cy) / 12.0)
                if (kotlin.math.abs(d - 1.0) <= 0.12) Draw.rect(g, x, y, 1, 1)
            }
        }
        val ct = ClassicTable.analyse(s.page)!!
        assertTrue(ct.reader.blotted(row, 10))
        val clean = (1..40).flatMap { r -> listOf(0, 1, 4, 5, 6, 7, 8, 9, 10).map { c -> r to c } }.filter { it != row to 10 }
        assertEquals(emptyList<Pair<Int, Int>>(), clean.filter { (r, c) -> ct.reader.blotted(r, c) })
    }

    @Test fun aFlatPageWhoseFewOddDatesAreRepairedNeedsNoRectification() {
        // Six dates written with year 1425 (as the Mordad page's «1425/05/11» was read): only 34/40 in order as read,
        // all 40 after the column repair, row numbers 40/40 → confident (7.0.6 rectified for 4.4 s and found nothing).
        val odd = listOf(4, 10, 16, 22, 28, 34)
        val s = sheet(seed = 4) { g, centre, values ->
            for (r in odd) {
                val (cx, cy) = centre(r, 1)
                for (y in cy - 15..cy + 15) for (x in cx - 75..cx + 75) g[x, y] = 255
                Draw.text(g, values[r - 1][1].replaceFirst("1405", "1425"), cx, cy)
            }
        }
        val ct = ClassicTable.analyse(s.page)!!
        assertEquals(1, ct.dateColumn)
        assertTrue("ordered ${ct.datesOrdered}", ct.datesOrdered < 0.9 * ct.datesInked)
        assertEquals(40, ct.datesRepairedOrdered)
        assertTrue(ct.confident)
    }

    // ------------------------------------------------------------------ helpers

    @Test fun dateValidationAndOrder() {
        assertNotNull(ClassicTable.validDate("1405/08/02"))
        assertNull(ClassicTable.validDate("00405/08/03"))
        assertNull(ClassicTable.validDate("1405/080/12"))
        assertNull(ClassicTable.validDate("1405/13/01"))
        assertEquals(3, ClassicTable.longestNonDecreasing(listOf("1405/08/01", "1405/08/03", "1405/08/02", "1405/08/03")))
        assertEquals(0, ClassicTable.longestNonDecreasing(emptyList()))
    }

    @Test fun stitchedStripKeepsEachRowsOwnColumnSpan() {
        val g = Gray(100, 60, ByteArray(100 * 60) { 255.toByte() })
        for (y in 5..14) g[30, y] = 0      // row A ink at x=30
        for (y in 35..44) g[60, y] = 0     // row B ink at x=60 (the column has moved right)
        val (strip, rows) = VisionCrops.stitch(g, listOf(25..34, 55..64), listOf(5..14, 35..44))
        assertEquals(10, strip.w)
        assertEquals(2, rows.size)
        assertEquals(0, strip[5, rows[0].first + 2].toInt() and 0xFF)
        assertEquals(0, strip[5, rows[1].first + 2].toInt() and 0xFF)
        assertTrue(rows[1].first > rows[0].last)
    }

    // ------------------------------------------------------------------ fuzzy header titles

    @Test fun misspelledTitlesStillMapToTheirField() {
        // As the model wrote them on the real Sepahan page.
        assertEquals(ReportField.ROW, ReportField.fromHeader("ریف"))
        assertEquals(ReportField.ROW, ReportField.fromHeader("ردیف"))
        assertEquals(ReportField.DATE, ReportField.fromHeader("تاریخ"))
        assertEquals(ReportField.ORIGIN, ReportField.fromHeader("مبداء"))
        assertEquals(ReportField.DESTINATION, ReportField.fromHeader("مقصد"))
        assertEquals(ReportField.KM, ReportField.fromHeader("کیلومتر"))
        assertEquals(ReportField.HOURS, ReportField.fromHeader("ساعات در اختیار"))
        val tolls = ReportField.fromHeader("عوارض برزکرها")
        assertEquals(ReportField.OTHER, tolls)
        assertTrue(ReportField.expectsNumber(tolls, "عوارض برزکرها"))
        assertTrue(ReportField.expectsNumber(ReportField.OTHER, "هتل"))
        assertFalse(ReportField.expectsNumber(ReportField.ORIGIN, "مبداء"))
        // Short unrelated words are never stretched into a field.
        assertEquals(ReportField.OTHER, ReportField.fromHeader("سری"))
    }
}
