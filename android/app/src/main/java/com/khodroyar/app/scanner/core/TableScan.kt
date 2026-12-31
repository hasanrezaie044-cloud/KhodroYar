package com.khodroyar.app.scanner.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 7.0.8 «اسکنر گزارش»: photo of a printed report → the table cut out at its own outer frame, like CamScanner.
 *
 * Three geometric steps, all pure Kotlin (JVM-tested, no OpenCV, no network):
 *  1. [paperMap]: brightness minus colour. A wooden desk is as bright as the paper in grey (the owner's photo:
 *     paper 240, wood 170–230), but the paper is neutral and the wood is orange, so `luma − 2.5·chroma` turns the
 *     desk nearly black and the sheet stays white.
 *  2. [findPaper]: the largest bright region of that map, and each of its four sides fitted as a straight line with
 *     a robust (RANSAC) fit, so a glare spot or a reflection touching the sheet does not bend the outline.
 *  3. [findFrame]: on the page flattened with the paper quad, the outermost long printed rules — the table's frame —
 *     each fitted as a line; the frame quad is mapped back to the photo and the photo is warped ONCE to it, with a
 *     small white margin (the reader's lattice needs the outer rule inside the image).
 */
object TableScan {
    /** Long edge the paper search runs at. */
    const val PAPER_EDGE = 800
    /** Width the frame search runs at (rules ~1–2 px wide there). */
    const val FRAME_WIDTH = 1200
    /** White margin around the frame, as a fraction of the output's long edge. */
    const val MARGIN_FRACTION = 0.012
    /** Long edge of the output; the reader works at 2400, so 3200 keeps a safety factor without wasting memory. */
    const val OUTPUT_LONG_EDGE = 3200

    data class Line(val a: Double, val b: Double, val c: Double) {
        /** Intersection with [o]; null when (nearly) parallel. */
        fun cross(o: Line): DoubleArray? {
            val d = a * o.b - o.a * b
            if (abs(d) < 1e-9) return null
            return doubleArrayOf((b * o.c - o.b * c) / d, (o.a * c - a * o.c) / d)
        }
    }

    data class Result(
        /** The cut-out table (or page), grey, upright. */
        val page: Gray,
        /** Paper corners in source pixels (TL TR BR BL), or null when no sheet was found. */
        val paper: DocumentDetector.Quad?,
        /** Frame corners in source pixels (TL TR BR BL), or null when the frame was not found (then the paper is used). */
        val frame: DocumentDetector.Quad?,
        val notes: List<String>,
    )

    // ------------------------------------------------------------------ 1. paper map

    /**
     * `luma − 2.5 × chroma` (chroma = max(R,G,B) − min(R,G,B)), sampled down so the long edge is [longEdge].
     * [argb] is row-major `0xAARRGGBB`, [w]×[h].
     */
    fun paperMap(argb: IntArray, w: Int, h: Int, longEdge: Int = PAPER_EDGE): Gray =
        paperMap(w, h, longEdge) { y, buf -> System.arraycopy(argb, y * w, buf, 0, w) }

    /**
     * Streaming form of [paperMap]: [row] fills one source row (`0xAARRGGBB`) at a time, so a 12-MP bitmap is never
     * copied whole. Each output pixel is the mean over its source footprint (a point sample would alias the rules).
     */
    fun paperMap(w: Int, h: Int, longEdge: Int = PAPER_EDGE, row: (y: Int, buf: IntArray) -> Unit): Gray {
        val k = min(1.0, longEdge.toDouble() / max(w, h))
        val ow = max(1, (w * k).roundToInt()); val oh = max(1, (h * k).roundToInt())
        val out = ByteArray(ow * oh)
        val sums = LongArray(ow); val counts = IntArray(ow)
        val col = IntArray(w) { x -> min(ow - 1, (x * k).toInt()) }
        val buf = IntArray(w)
        var oy = 0
        fun flush() {
            for (x in 0 until ow) {
                out[oy * ow + x] = (if (counts[x] > 0) sums[x] / counts[x] else 0L).toInt().coerceIn(0, 255).toByte()
                sums[x] = 0L; counts[x] = 0
            }
        }
        for (y in 0 until h) {
            val ty = min(oh - 1, (y * k).toInt())
            if (ty != oy) { flush(); oy = ty }
            row(y, buf)
            for (x in 0 until w) { val c = col[x]; sums[c] += pixelPaper(buf[x]).toLong(); counts[c]++ }
        }
        flush()
        return Gray(ow, oh, out)
    }

    fun pixelPaper(p: Int): Int {
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        val l = (r * 299 + g * 587 + b * 114) / 1000
        val c = max(r, max(g, b)) - min(r, min(g, b))
        return (l - (5 * c) / 2).coerceIn(0, 255)
    }

    // ------------------------------------------------------------------ 2. the sheet

    /**
     * The sheet's corners in [pm] pixels (TL TR BR BL), or null when no bright, mostly-convex region of at least
     * 15 % of the frame stands out of a darker surround.
     */
    fun findPaper(pm: Gray): DocumentDetector.Quad? {
        val w = pm.w; val h = pm.h
        val sm = ImageOps.boxBlur(pm, 1)
        val t = ImageOps.otsu(sm)
        // The two classes must really differ: a sheet on a white sofa (or a flat scan) has no step here.
        var hi = 0L; var nh = 0; var lo = 0L; var nl = 0
        for (b in sm.data) { val v = b.toInt() and 0xFF; if (v > t) { hi += v; nh++ } else { lo += v; nl++ } }
        if (nh == 0 || nl == 0) return null
        if (hi / nh - lo / nl < MIN_PAPER_STEP) return null
        val bright = BooleanArray(w * h) { (sm.data[it].toInt() and 0xFF) > t }
        // Close small dark gaps (printed rules cross the sheet) so the sheet is one region.
        val closed = erode(dilate(bright, w, h, 2), w, h, 2)
        val label = largest(closed, w, h) ?: return null
        var count = 0
        for (v in label) if (v) count++
        if (count < w * h * MIN_PAPER_AREA) return null

        // Outline samples per side: first/last region pixel of every row (left/right) and column (top/bottom).
        val left = ArrayList<DoubleArray>(); val right = ArrayList<DoubleArray>()
        val top = ArrayList<DoubleArray>(); val bottom = ArrayList<DoubleArray>()
        for (y in 0 until h) {
            var a = -1; var b = -1
            for (x in 0 until w) if (label[y * w + x]) { if (a < 0) a = x; b = x }
            if (a >= 0) { left += doubleArrayOf(a.toDouble(), y.toDouble()); right += doubleArrayOf(b + 1.0, y.toDouble()) }
        }
        for (x in 0 until w) {
            var a = -1; var b = -1
            for (y in 0 until h) if (label[y * w + x]) { if (a < 0) a = y; b = y }
            if (a >= 0) { top += doubleArrayOf(x.toDouble(), a.toDouble()); bottom += doubleArrayOf(x.toDouble(), b + 1.0) }
        }
        val tol = max(1.5, max(w, h) / 400.0)
        val lines = listOf(top, right, bottom, left).map { pts -> fit(middle(pts, 0.12), tol) ?: return null }
        val quad = corners(lines[0], lines[1], lines[2], lines[3]) ?: return null
        if (!plausible(quad, w, h, MIN_PAPER_AREA)) return null
        // The region must fill its quad (a non-sheet blob of the same area is ragged).
        var inside = 0
        val area = ImageOps.quadArea(quad.x, quad.y)
        for (y in 0 until h step 2) for (x in 0 until w step 2) if (label[y * w + x] && inQuad(quad, x + 0.5, y + 0.5)) inside++
        if (inside * 4.0 / area < MIN_PAPER_FILL) return null
        return quad
    }

    // ------------------------------------------------------------------ 3. the table frame

    /** Why the last [findFrame] gave up (for the diagnostic log). */
    @Volatile var lastFrameMiss: String = ""
        private set

    /** Test hook: intermediate masks of [findFrame]. */
    internal var debug: ((String, BooleanArray, Int, Int) -> Unit)? = null

    private fun miss(why: String): DocumentDetector.Quad? { lastFrameMiss = why; return null }

    /**
     * The table's outer frame on an (approximately) flattened [page], TL TR BR BL in [page] pixels, or null when no
     * frame of at least 40 % of the page is found.
     */
    fun findFrame(page: Gray): DocumentDetector.Quad? {
        val k = min(1.0, FRAME_WIDTH.toDouble() / page.w)
        val g = if (k < 1.0) ImageOps.resizeToWidth(page, FRAME_WIDTH) else page
        val w = g.w; val h = g.h
        val ink = inkMask(g)
        // Long runs only, on a mask thickened by ±2 px across the run, so a rule tilted or bowed by a few pixels over
        // a quarter of the page still forms one run.
        val hMask = longRuns(dilateV(ink, w, h, 2), w, h, (w * 0.22).toInt(), horizontal = true)
        val vMask = longRuns(dilateH(ink, w, h, 2), w, h, (h * 0.18).toInt(), horizontal = false)
        debug?.invoke("ink", ink, w, h); debug?.invoke("hmask", hMask, w, h); debug?.invoke("vmask", vMask, w, h)
        val rowCover = IntArray(h); val colCover = IntArray(w)
        for (y in 0 until h) for (x in 0 until w) { if (hMask[y * w + x]) rowCover[y]++; if (vMask[y * w + x]) colCover[x]++ }
        // The flattened page's own border is skipped: a paper quad a pixel too wide leaves a dark sliver of desk
        // along it, which is long and straight and would be taken for the frame.
        val iy = max(4, (h * 0.012).toInt()); val ix = max(4, (w * 0.012).toInt())
        val topY = (iy until h - iy).firstOrNull { rowCover[it] >= w * 0.35 } ?: return miss("no top rule")
        val botY = (h - 1 - iy downTo iy).firstOrNull { rowCover[it] >= w * 0.35 } ?: return miss("no bottom rule")
        if (botY - topY < h * 0.40) return miss("rules too close")
        val span = botY - topY
        val leftX = (ix until w - ix).firstOrNull { colCover[it] >= span * 0.30 } ?: return miss("no left rule")
        val rightX = (w - 1 - ix downTo ix).firstOrNull { colCover[it] >= span * 0.30 } ?: return miss("no right rule")
        if (rightX - leftX < w * 0.40) return miss("sides too close")

        // Each frame side: the outermost rule pixel per column (top/bottom) or row (left/right) in a band around the
        // coarse position, then a robust line fit — a bowed sheet bends the rule by up to ~1 % of the page.
        val band = max(6, (min(w, h) * 0.025).toInt())
        fun samples(horizontal: Boolean, at: Int, fromStart: Boolean, mask: BooleanArray): List<DoubleArray> {
            val out = ArrayList<DoubleArray>()
            if (horizontal) {
                for (x in leftX..rightX) {
                    val ys = if (fromStart) (at - band).coerceAtLeast(0)..(at + band).coerceAtMost(h - 1)
                    else (at + band).coerceAtMost(h - 1) downTo (at - band).coerceAtLeast(0)
                    for (y in ys) if (mask[y * w + x]) { out += doubleArrayOf(x.toDouble(), y.toDouble()); break }
                }
            } else {
                for (y in topY..botY) {
                    val xs = if (fromStart) (at - band).coerceAtLeast(0)..(at + band).coerceAtMost(w - 1)
                    else (at + band).coerceAtMost(w - 1) downTo (at - band).coerceAtLeast(0)
                    for (x in xs) if (mask[y * w + x]) { out += doubleArrayOf(x.toDouble(), y.toDouble()); break }
                }
            }
            return out
        }
        val tol = 1.5
        val topL = fit(middle(samples(true, topY, true, hMask), 0.05), tol) ?: return miss("top fit")
        val botL = fit(middle(samples(true, botY, false, hMask), 0.05), tol) ?: return miss("bottom fit")
        val leftL = fit(middle(samples(false, leftX, true, vMask), 0.05), tol) ?: return miss("left fit")
        val rightL = fit(middle(samples(false, rightX, false, vMask), 0.05), tol) ?: return miss("right fit")
        val q = corners(topL, rightL, botL, leftL) ?: return miss("parallel sides")
        if (!plausible(q, w, h, 0.30)) return miss("implausible frame")
        return if (k < 1.0) q.scaled((1.0 / k).toFloat()) else q
    }

    // ------------------------------------------------------------------ the whole cut

    /**
     * [paper] (source pixels; null = the whole photo) → the table frame → ONE warp of [source] (the grey photo at
     * full resolution) to the frame, with a white margin. Without a frame, the paper itself is the crop; without
     * either, null.
     */
    fun cut(source: Gray, paper: DocumentDetector.Quad?, longEdge: Int = OUTPUT_LONG_EDGE): Result? {
        val notes = ArrayList<String>()
        val sheet = paper ?: DocumentDetector.Quad(floatArrayOf(0f, source.w.toFloat(), source.w.toFloat(), 0f),
            floatArrayOf(0f, 0f, source.h.toFloat(), source.h.toFloat()))
        // Flatten with the paper quad at the frame-search scale; its homography maps the frame back to the photo.
        val aspect = if (paper != null) Perspective.measureAspect(sheet, source.w, source.h).ratio
        else min(source.w, source.h).toDouble() / max(source.w, source.h)
        val pw0 = (dist(sheet, 0, 1) + dist(sheet, 3, 2)) / 2; val ph0 = (dist(sheet, 0, 3) + dist(sheet, 1, 2)) / 2
        val flatW = FRAME_WIDTH
        val flatH = (if (ph0 >= pw0) FRAME_WIDTH / aspect else FRAME_WIDTH * aspect).roundToInt()
        val hPaper = homography(sheet, flatW.toDouble(), flatH.toDouble()) ?: return null
        val flat = warp(source, hPaper, flatW, flatH)
        val frameFlat = findFrame(flat)
        if (frameFlat == null && paper == null) return null
        val target: DocumentDetector.Quad
        val outW: Int; val outH: Int
        if (frameFlat != null) {
            val fw = (dist(frameFlat, 0, 1) + dist(frameFlat, 3, 2)) / 2; val fh = (dist(frameFlat, 0, 3) + dist(frameFlat, 1, 2)) / 2
            // Output resolution: what the photo really holds across the frame, capped at [longEdge].
            val frameSrc = mapQuad(hPaper, frameFlat)
            val srcLong = max((dist(frameSrc, 0, 1) + dist(frameSrc, 3, 2)) / 2, (dist(frameSrc, 0, 3) + dist(frameSrc, 1, 2)) / 2)
            val long = min(longEdge.toDouble(), srcLong.toDouble()).coerceAtLeast(800.0)
            val kk = long / max(fw, fh)
            outW = (fw * kk).roundToInt(); outH = (fh * kk).roundToInt()
            target = frameSrc
            notes += "جدول از کنار قاب بیرونی‌اش بریده شد"
        } else {
            val long = min(longEdge.toDouble(), max(pw0, ph0).toDouble()).coerceAtLeast(800.0)
            val kk = long / max(flatW, flatH)
            outW = (flatW * kk).roundToInt(); outH = (flatH * kk).roundToInt()
            target = sheet
            notes += "قاب جدول پیدا نشد؛ برگه از لبهٔ کاغذ بریده شد"
        }
        return Result(warpTo(source, target, outW, outH), paper, if (frameFlat != null) target else null, notes)
    }

    /** [source] warped to [q] (TL TR BR BL) as an [outW]×[outH] page plus a white margin of [MARGIN_FRACTION]. */
    fun warpTo(source: Gray, q: DocumentDetector.Quad, outW: Int, outH: Int): Gray {
        val margin = (max(outW, outH) * MARGIN_FRACTION).roundToInt().coerceAtLeast(4)
        val hOut = homography(q, outW.toDouble(), outH.toDouble()) ?: return source
        // Output (x, y) samples the target-frame point (x − m, y − m), so the quad lands inset by the margin.
        return warp(source, hOut, outW + 2 * margin, outH + 2 * margin, offset = margin.toDouble())
    }

    /** [source] warped to corners the user placed: size from the mean side lengths, capped at [longEdge]. */
    fun cutTo(source: Gray, q: DocumentDetector.Quad, longEdge: Int = OUTPUT_LONG_EDGE): Gray {
        val fw = (dist(q, 0, 1) + dist(q, 3, 2)) / 2.0; val fh = (dist(q, 0, 3) + dist(q, 1, 2)) / 2.0
        val kk = min(1.0, longEdge / max(fw, fh))
        return warpTo(source, q, (fw * kk).roundToInt().coerceAtLeast(64), (fh * kk).roundToInt().coerceAtLeast(64))
    }

    // ------------------------------------------------------------------ methods

    /**
     * How a picture is turned into the page the reader gets (the scanner's «روش اسکن» menu):
     * AUTO decides by itself; READY = an existing scan, unchanged; PHOTO «الف» = cut at the frame + clean;
     * CURVED = PHOTO plus straightening the printed rules of a bent sheet ([flatten]).
     */
    enum class Method(val labelFa: String) { AUTO("خودکار"), READY("اسکن آماده"), PHOTO("عکس معمولی"), CURVED("برگهٔ خم‌شده") }

    /**
     * The scanner's answer. [page] null = keep the picture exactly as it is (an existing scan). [paper]/[frame] are in
     * source pixels, for the corner-adjust screen.
     */
    data class Outcome(
        val page: Gray?,
        val method: Method,
        val paper: DocumentDetector.Quad?,
        val frame: DocumentDetector.Quad?,
        val flattened: Flattened?,
        val notes: List<String>,
        val elapsedMs: Long,
        /** 7.1.0: the page came from the UVDoc «صاف‌کن هوشمند» path. */
        val dewarped: Boolean = false,
    )

    /** 7.1.0: the reader's verdict on a candidate page ([TableCheck]); a higher [score] is a better reading. */
    data class Check(val score: Int, val confident: Boolean)

    /**
     * 7.1.0: what the UVDoc path needs — only present when the model is installed. [color] is the colour picture at
     * any scale (same orientation and aspect as the grey source); [check] judges a finished page.
     */
    class Smart(val color: ArgbImage, val model: Dewarp.GridModel, val check: (Gray) -> Check)

    /**
     * A finished scan (CamScanner, a flatbed, a PDF page) rather than a photo: near-binary, the paper already white.
     * Measured: the owner's four scans have a median ≥ 252 and ≤ 9 % of pixels in 61–199; the phone photo of the same
     * page has a median of 200 and 44 % mid-greys.
     */
    fun scanLike(g: Gray): Boolean {
        val hist = IntArray(256)
        val stride = max(1, (g.w.toLong() * g.h / 400_000L).toInt())
        var n = 0
        var i = 0
        while (i < g.data.size) { hist[g.data[i].toInt() and 0xFF]++; n++; i += stride }
        var acc = 0; var median = 255
        for (v in 0 until 256) { acc += hist[v]; if (acc >= n / 2) { median = v; break } }
        var mid = 0
        for (v in 61..199) mid += hist[v]
        return median >= SCAN_MEDIAN && mid <= n * SCAN_MID_FRACTION
    }

    /**
     * [source] = the grey picture at full resolution, [pm] = its [paperMap]. AUTO keeps a finished scan as it is and
     * treats everything else as a (possibly bent) photo: sheet → frame → flatten → clean. Measured on the owner's
     * phone photo of آبان: frame cut alone 305/360 cells, + clean 320, + flatten 345; his four scans read best
     * untouched (flatten found bogus bends of up to 37 px on a binary scan).
     */
    fun process(source: Gray, pm: Gray?, method: Method, smart: Smart? = null): Outcome {
        val t0 = System.currentTimeMillis()
        val effective = if (method == Method.AUTO) (if (scanLike(source)) Method.READY else Method.CURVED) else method
        if (effective == Method.READY) {
            val note = if (method == Method.AUTO) "تصویر از قبل اسکن تمیز است؛ بدون تغییر خوانده می‌شود" else "بدون تغییر (اسکن آماده)"
            return Outcome(null, Method.READY, null, null, null, listOf(note), System.currentTimeMillis() - t0)
        }
        val notes = ArrayList<String>()
        val paperSmall = pm?.let { findPaper(it) }
        val paper = paperSmall?.scaled(source.w.toFloat() / pm.w)
        if (paper == null) notes += "لبهٔ برگه پیدا نشد (برگه کل کادر را گرفته یا زمینه هم‌رنگ است)"
        val cut = cut(source, paper)
        notes += cut?.notes.orEmpty()
        val page = cut?.page ?: ScanPipeline.downscaleTo(source, OUTPUT_LONG_EDGE)
        return finishPhoto(page, effective, paper, cut?.frame, notes, t0, source, smart, auto = method == Method.AUTO)
    }

    /** PHOTO / CURVED with corners the user placed on the corner-adjust screen (AUTO and READY act as CURVED). */
    fun processQuad(source: Gray, q: DocumentDetector.Quad, method: Method, smart: Smart? = null): Outcome {
        val t0 = System.currentTimeMillis()
        val effective = if (method == Method.PHOTO) Method.PHOTO else Method.CURVED
        return finishPhoto(cutTo(source, q), effective, null, q, mutableListOf("برش با گوشه‌های تنظیم‌شدهٔ شما"), t0,
            source, smart, auto = false)
    }

    /** Rule flatten (CURVED only) + clean of a cut [page]. */
    private fun flattenAndClean(page: Gray, method: Method, notes: MutableList<String>): Pair<Gray, Flattened?> {
        val flat = if (method != Method.CURVED) null else runCatching { flatten(page) }.getOrNull()
            // Too few rules to trust a bend model: a scan with two vertical rules once gave a bogus 37 px shift.
            ?.takeIf { it.vertical >= MIN_FLATTEN_RULES && it.horizontal >= MIN_FLATTEN_RULES }
        if (flat != null && flat.maxShift >= 2.0) notes += "خطوط جدول صاف شدند (بیشترین جابه‌جایی ${flat.maxShift.roundToInt()} پیکسل)"
        else if (method == Method.CURVED && flat == null) notes += "خمیدگی قابل‌اعتمادی پیدا نشد؛ صاف‌سازی با خطوط لازم نبود"
        val cleaned = clean(flat?.page ?: page)
        // 7.1.1: the dark paper / desk edge left between the page border and the table frame is whitened (when sure).
        val trimmed = runCatching { whitenOutside(cleaned) }.getOrNull()
        if (trimmed != null) notes += TRIM_NOTE
        return (trimmed?.first ?: cleaned) to flat
    }

    // ------------------------------------------------------------------ 3c. whiten outside the frame (7.1.1)

    /** Where [findTrim] would whiten, in page pixels: everything left of [left], above [top], right of [right], below [bottom]. */
    data class Trim(val left: Int, val top: Int, val right: Int, val bottom: Int, val darkShare: Double)

    /** Why the last [findTrim] did nothing (for tests and the diagnostic log). */
    @Volatile var lastTrimMiss: String = ""
        private set

    private fun trimMiss(why: String): Trim? { lastTrimMiss = why; return null }
    private fun <T> trimMissNull(why: String): T? { lastGlueMiss = why; return null }
    /** Why the last gallery-mode [findTrim] did not take a band for one glued to the frame (diagnostics). */
    @Volatile var lastGlueMiss: String = ""
        private set

    /**
     * 7.1.1: on a finished (cleaned) page, the table's four outer rules and anything dark OUTSIDE them — a strip of
     * desk, the shadowed paper edge or a fold that the frame cut kept (the owner's آبان scan of 31 Dec: a 60-px grey
     * band left of the frame became a spurious 12th column, cost 5 model calls and made the saved header titles
     * miss, because their memory slot depends on the column count). Null — the page stays exactly as it is — unless
     * ALL of these hold:
     *  - each side has a thin printed rule (a dark band wider than [TRIM_BAND] of the width is skipped as not-a-rule);
     *  - each side lies in the outer 10 % of the page and the frame spans at least half of it;
     *  - every other long rule of the table ends at those four sides (so an inner column rule is never taken for the
     *    frame: the header and row rules would then run past it);
     *  - something dark really lies outside (at least [TRIM_MIN_DARK] of the page), so a clean page is never touched;
 *  - the page is at least [FRAME_WIDTH] px wide and tall (the scanner's own full-resolution output).
     */
    fun findTrim(page: Gray, gallery: Boolean = false): Trim? {
        // Only at the scanner's full resolution: on a small page (a screenshot, a compressed chat photo) digits are a
        // few pixels tall and any change of the page flips some of them; such a page is left exactly as it was.
        if (gallery) lastGlueMiss = ""
        if (page.w < FRAME_WIDTH || page.h < FRAME_WIDTH) return trimMiss("page under ${FRAME_WIDTH}px")
        val g = ImageOps.resizeToWidth(page, FRAME_WIDTH)
        val k = FRAME_WIDTH.toDouble() / page.w
        val w = g.w; val h = g.h
        val dark = BooleanArray(w * h) { (g.data[it].toInt() and 0xFF) < TRIM_DARK }
        val vMask = longRuns(dilateH(dark, w, h, 2), w, h, (h * 0.30).toInt(), horizontal = false)
        val hMask = longRuns(dilateV(dark, w, h, 2), w, h, (w * 0.30).toInt(), horizontal = true)
        val colCover = IntArray(w); val rowCover = IntArray(h)
        for (y in 0 until h) for (x in 0 until w) { val i = y * w + x; if (vMask[i]) colCover[x]++; if (hMask[i]) rowCover[y]++ }
        val vRuns = coverRuns(colCover, h * 0.30); val hRuns = coverRuns(rowCover, w * 0.30)
        val band = max(16.0, w * TRIM_BAND)
        fun thin(r: IntRange) = r.last - r.first + 1 <= band
        // 7.1.2 [gallery] only: a dark band GLUED to the frame (the owner's 1405 scan of 31 Dec: a grey paper edge
        // touching the left and bottom rules) is one wide run; its inner edge is the frame rule.
        // Printed rule width: the median thin run, less the 2 px the masks were widened by on each side.
        val rule = (vRuns + hRuns).filter(::thin).map { it.last - it.first + 1 }.sorted()
            .let { if (it.isEmpty()) 3 else it[it.size / 2] - 4 }.coerceIn(2, 8)
        fun glued(runs: List<IntRange>, first: Boolean, size: Int): Pair<IntRange, IntRange>? {
            if (!gallery) return null
            val outer = (if (first) runs.firstOrNull() else runs.lastOrNull()) ?: return null
            if (thin(outer)) return null
            if (first && outer.last >= size * 0.10 || !first && outer.first <= size * 0.90) return null
            // The run is widened by the dilation of the rule mask: the rule is the darkest rule-wide window among the
            // innermost columns of the run.
            val vertical = runs === vRuns
            val across = if (vertical) h else w
            fun at(a: Int, c: Int) = g.data[if (vertical) a * w + c else c * w + a].toInt() and 0xFF
            val lineRange = (across * 0.05).toInt() until (across * 0.95).toInt()
            fun mean(cols: IntRange) = lineRange.sumOf { a -> cols.sumOf { at(a, it) } }.toDouble() / (lineRange.count() * cols.count())
            val inner = (0..6).map { o -> if (first) (outer.last - o - rule + 1)..(outer.last - o) else (outer.first + o)..(outer.first + o + rule - 1) }
                .filter { it.first >= outer.first && it.last <= outer.last }.minByOrNull { mean(it) } ?: return null
            val body = if (first) outer.first until inner.first else (inner.last + 1)..outer.last
            if (body.count() < rule) return null
            // The inner edge must really be a printed rule: clearly darker than the band beside it, on most lines
            // where the band is there. A band that buries the rule (or a black desk) is not guessed at.
            var lines = 0; var ruled = 0
            for (a in lineRange) {
                val bm = body.sumOf { at(a, it) }.toDouble() / body.count()
                if (bm >= TRIM_DARK) continue
                lines++
                val rm = inner.sumOf { at(a, it) }.toDouble() / inner.count()
                if (rm <= TRIM_DARK / 2 && rm <= bm * 0.75) ruled++
            }
            if (lines == 0 || ruled < lines * 0.7) return trimMissNull("glued band without a rule ($ruled/$lines lines)")
            return inner to outer
        }
        val gl = glued(vRuns, true, w); val gr = glued(vRuns, false, w); val gt = glued(hRuns, true, h); val gb = glued(hRuns, false, h)
        val left = gl?.first ?: vRuns.firstOrNull(::thin) ?: return trimMiss("no left rule")
        val right = gr?.first ?: vRuns.lastOrNull(::thin) ?: return trimMiss("no right rule")
        val top = gt?.first ?: hRuns.firstOrNull(::thin) ?: return trimMiss("no top rule")
        val bottom = gb?.first ?: hRuns.lastOrNull(::thin) ?: return trimMiss("no bottom rule")
        // Rules of the table run on through a glued band, so they are checked against the band's outer edge.
        val leftEnd = gl?.second?.first ?: left.first; val rightEnd = gr?.second?.last ?: right.last
        val topEnd = gt?.second?.first ?: top.first; val bottomEnd = gb?.second?.last ?: bottom.last
        val edge = if (gallery) GALLERY_EDGE else 0.10
        if (left.first > w * edge || right.last < w * (1 - edge) || top.first > h * edge || bottom.last < h * (1 - edge)) return trimMiss("frame not at the page edge")
        if (right.first - left.last < w * 0.5 || bottom.first - top.last < h * 0.5) return trimMiss("frame too small")
        // Every rule of the table must end at the four sides (a few px of tolerance).
        val tol = max(4, w / 150)
        var rows = 0; var badRows = 0
        for (r in hRuns) if (thin(r) && r.first >= top.first && r.last <= bottom.last) for (y in r) {
            var a = -1; var b = -1
            for (x in 0 until w) if (hMask[y * w + x]) { if (a < 0) a = x; b = x }
            if (a < 0) continue
            rows++
            if (a < leftEnd - tol || b > rightEnd + tol) badRows++
        }
        var cols = 0; var badCols = 0
        for (r in vRuns) if (thin(r) && r.first >= left.first && r.last <= right.last) for (x in r) {
            var a = -1; var b = -1
            for (y in 0 until h) if (vMask[y * w + x]) { if (a < 0) a = y; b = y }
            if (a < 0) continue
            cols++
            if (a < topEnd - tol || b > bottomEnd + tol) badCols++
        }
        if (rows == 0 || cols == 0 || badRows > rows * 0.10 || badCols > cols * 0.10) return trimMiss("rules run past the frame ($badRows/$rows rows, $badCols/$cols columns)")
        val gap = max(3, w / 250)
        val x0 = left.first - gap; val x1 = right.last + gap; val y0 = top.first - gap; val y1 = bottom.last + gap
        var darkOut = 0
        for (y in 0 until h) for (x in 0 until w) if ((x < x0 || x > x1 || y < y0 || y > y1) && dark[y * w + x]) darkOut++
        val share = darkOut.toDouble() / (w.toDouble() * h)
        if (share < TRIM_MIN_DARK) return trimMiss("nothing dark outside the frame")
        val s = 1.0 / k
        return Trim((x0 * s).toInt().coerceAtLeast(0), (y0 * s).toInt().coerceAtLeast(0),
            ((x1 + 1) * s).toInt().coerceAtMost(page.w - 1), ((y1 + 1) * s).toInt().coerceAtMost(page.h - 1), share)
    }

    /** [page] with everything outside the frame found by [findTrim] set to white; null when [findTrim] is unsure. */
    fun whitenOutside(page: Gray): Pair<Gray, Trim>? {
        val t = findTrim(page) ?: return null
        val out = page.data.copyOf()
        val white = 255.toByte()
        for (y in 0 until page.h) {
            val row = y * page.w
            if (y < t.top || y > t.bottom) { java.util.Arrays.fill(out, row, row + page.w, white); continue }
            if (t.left > 0) java.util.Arrays.fill(out, row, row + t.left, white)
            if (t.right < page.w - 1) java.util.Arrays.fill(out, row + t.right + 1, row + page.w, white)
        }
        return Gray(page.w, page.h, out) to t
    }

    /**
     * 7.1.2 «ذخیره در گالری»: a copy of the finished [page] without the dark paper / desk edge around the table, or
     * null when nothing is sure enough to remove (the page is then saved exactly as shown). Only for the saved picture
     * — the reader never sees it. The frame comes from [findTrim] (gallery mode: also a band glued to the frame, frame
     * up to [GALLERY_EDGE] from the edge); outside it only BANDS are whitened: connected non-white areas at least 30 %
     * of the side long and on average thicker than a printed rule (a title, a signature, a stamp or an underline
     * outside the table stays). The table itself is never changed.
     */
    fun forGallery(page: Gray): Gray? {
        val t = runCatching { findTrim(page, gallery = true) }.getOrNull() ?: return null
        val w = page.w; val h = page.h
        // The table rectangle up to the outer edge of the frame rules ([findTrim] keeps a small gap; 1 px of it stays).
        val gap = (max(3, FRAME_WIDTH / 250) * w.toDouble() / FRAME_WIDTH).toInt() - 1
        val x0 = (t.left + gap).coerceAtMost(w - 1); val x1 = (t.right - gap).coerceAtLeast(x0)
        val y0 = (t.top + gap).coerceAtMost(h - 1); val y1 = (t.bottom - gap).coerceAtLeast(y0)
        fun outside(x: Int, y: Int) = x < x0 || x > x1 || y < y0 || y > y1
        val px = page.data.copyOf()
        val minThick = max(16.0, FRAME_WIDTH * TRIM_BAND) * w / FRAME_WIDTH * 0.6
        fun band(i: Int) = (px[i].toInt() and 0xFF) < GALLERY_SHADOW && outside(i % w, i / w)
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var cleared = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (!outside(x, y)) continue
            val start = y * w + x
            if (seen[start] || !band(start)) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var bx0 = x; var bx1 = x; var by0 = y; var by1 = y
            while (head < tail) {
                val i = queue[head++]; val cx = i % w; val cy = i / w
                if (cx < bx0) bx0 = cx; if (cx > bx1) bx1 = cx; if (cy < by0) by0 = cy; if (cy > by1) by1 = cy
                if (cx > 0 && !seen[i - 1] && band(i - 1)) { seen[i - 1] = true; queue[tail++] = i - 1 }
                if (cx < w - 1 && !seen[i + 1] && band(i + 1)) { seen[i + 1] = true; queue[tail++] = i + 1 }
                if (cy > 0 && !seen[i - w] && band(i - w)) { seen[i - w] = true; queue[tail++] = i - w }
                if (cy < h - 1 && !seen[i + w] && band(i + w)) { seen[i + w] = true; queue[tail++] = i + w }
            }
            // A band: at least 30 % of the page long and on average thicker than a printed rule.
            val longest = max(bx1 - bx0 + 1, by1 - by0 + 1)
            val long = (bx1 - bx0 + 1) >= w * GALLERY_LONG || (by1 - by0 + 1) >= h * GALLERY_LONG
            if (!long || tail.toDouble() / longest < minThick) continue
            for (k in 0 until tail) px[queue[k]] = 255.toByte()
            cleared += tail
        }
        return if (cleared == 0) null else Gray(w, h, px)
    }

    /** Maximal runs of indices whose [cover] is at least [min]. */
    private fun coverRuns(cover: IntArray, min: Double): List<IntRange> {
        val out = ArrayList<IntRange>()
        var a = -1
        for (i in 0..cover.size) {
            val on = i < cover.size && cover[i] >= min
            if (on && a < 0) a = i
            if (!on && a >= 0) { out += a until i; a = -1 }
        }
        return out
    }

    /**
     * 7.1.0: CURVED tries the UVDoc «صاف‌کن هوشمند» when the model is installed — always when the user picked
     * «برگهٔ خم‌شده», and in AUTO only when the rule flatten is unsure (no trustworthy bend found, or the reader is not
     * confident in the result). Both pages are judged by [Smart.check] and the UVDoc page is kept only when it reads
     * better (on a tie: kept for an explicit «برگهٔ خم‌شده», dropped in AUTO).
     */
    private fun finishPhoto(page: Gray, method: Method, paper: DocumentDetector.Quad?, frame: DocumentDetector.Quad?,
        notes: MutableList<String>, t0: Long, source: Gray? = null, smart: Smart? = null, auto: Boolean = false): Outcome {
        val (cleaned, flat) = flattenAndClean(page, method, notes)
        notes += "پاک‌سازی: سایه و زمینه یکدست، نوشته پررنگ"
        if (method != Method.CURVED || smart == null || source == null) {
            return Outcome(cleaned, method, paper, frame, flat, notes, System.currentTimeMillis() - t0)
        }
        val ruleCheck = runCatching { smart.check(cleaned) }.getOrDefault(Check(-1, false))
        if (auto && flat != null && ruleCheck.confident) {
            notes += "صاف‌سازی با خطوط مطمئن بود؛ صاف‌کن هوشمند لازم نشد"
            return Outcome(cleaned, method, paper, frame, flat, notes, System.currentTimeMillis() - t0)
        }
        val t1 = System.currentTimeMillis()
        val uvNotes = ArrayList<String>()
        val uv = try { smartPage(source, paper, frame, smart, uvNotes) } catch (_: OutOfMemoryError) { null } catch (_: Exception) { null }
        if (uv == null) {
            notes += "صاف‌کن هوشمند نتیجهٔ قابل‌اعتمادی نداد؛ همان صاف‌سازی با خطوط ماند"
            return Outcome(cleaned, method, paper, frame, flat, notes, System.currentTimeMillis() - t0)
        }
        val uvCheck = runCatching { smart.check(uv.first) }.getOrDefault(Check(-1, false))
        val secs = "%.1f".format(java.util.Locale.US, (System.currentTimeMillis() - t1) / 1000.0)
        val better = uvCheck.score > ruleCheck.score || (!auto && uvCheck.score == ruleCheck.score)
        if (!better) {
            notes += "صاف‌کن هوشمند امتحان شد ($secs ثانیه) ولی جدولش بهتر خوانده نشد؛ نتیجهٔ صاف‌سازی با خطوط ماند"
            return Outcome(cleaned, method, paper, frame, flat, notes, System.currentTimeMillis() - t0)
        }
        val kept = notes.filterNot { it.startsWith("خطوط جدول صاف شدند") || it.startsWith("خمیدگی قابل‌اعتمادی") || it.startsWith("پاک‌سازی") || it == TRIM_NOTE }
        val out = ArrayList(kept)
        out += "صاف‌کن هوشمند (UVDoc) برگه را صاف کرد ($secs ثانیه)"
        out += uvNotes
        out += "پاک‌سازی: سایه و زمینه یکدست، نوشته پررنگ"
        return Outcome(uv.first, method, paper, frame, uv.second, out, System.currentTimeMillis() - t0, dewarped = true)
    }

    /**
     * The UVDoc path: the sheet region ([Dewarp.region]) of the colour picture → grid → the full-resolution grey
     * picture resampled flat → the table frame cut on that flat page → rule flatten of what is left → clean.
     * Null when the model fails or predicts an implausible grid.
     */
    internal fun smartPage(source: Gray, paper: DocumentDetector.Quad?, frame: DocumentDetector.Quad?, smart: Smart,
        notes: MutableList<String>): Pair<Gray, Flattened?>? {
        val box = Dewarp.region(source.w, source.h, paper, frame)
        val f = smart.color.w.toDouble() / source.w
        val colorBox = box.scaled(f, smart.color.w, smart.color.h)
        val grid = smart.model.predict(Dewarp.input(smart.color, colorBox))
        if (!Dewarp.gridSane(grid)) return null
        val flatPage = Dewarp.unwarp(source, box, grid!!)
        val cut = cut(flatPage, null)
        if (cut?.frame != null) notes += "جدول روی برگهٔ صاف‌شده از کنار قاب بیرونی‌اش بریده شد"
        val page = cut?.page ?: ScanPipeline.downscaleTo(flatPage, OUTPUT_LONG_EDGE)
        val inner = ArrayList<String>()
        val (cleaned, flat) = flattenAndClean(page, Method.CURVED, inner)
        if (flat != null && flat.maxShift >= 2.0) notes += "خمیدگی باقی‌مانده با خطوط جدول صاف شد (${flat.maxShift.roundToInt()} پیکسل)"
        if (TRIM_NOTE in inner) notes += TRIM_NOTE
        return cleaned to flat
    }

    // ------------------------------------------------------------------ 3b. flatten the ruling

    /** A traced printed rule: the curve `along → across` as a quadratic, and its span along the page. */
    class Rule(val c0: Double, val c1: Double, val c2: Double, val from: Double, val to: Double) {
        /** Position across at [t] along; beyond the traced span the end value is kept (no quadratic run-away). */
        fun at(t: Double): Double { val u = t.coerceIn(from, to); return c0 + c1 * u + c2 * u * u }
        /** Shift relative to the position at [mid]. */
        fun bend(t: Double, mid: Double): Double = at(t) - at(mid)
    }

    data class Flattened(val page: Gray, val horizontal: Int, val vertical: Int, val maxShift: Double)

    /**
     * Straightens a bowed sheet using its own printed ruling (the domain-specific cousin of UVDoc): every long
     * horizontal rule is traced across the page and fitted as a quadratic, likewise every vertical rule, and the page
     * is resampled so each traced rule becomes straight at its position in the middle of the page. Between rules
     * the shift is interpolated linearly. The reader's rows are straight bands, so a rule bowed by 15 px at the edge
     * of a 2400-px page used to slice through the first and last columns' digits. Returns null when fewer than three
     * horizontal rules were found, or when the needed shift is implausibly large (then nothing is changed).
     */
    fun flatten(page: Gray): Flattened? {
        val k = min(1.0, FRAME_WIDTH.toDouble() / page.w)
        val g = if (k < 1.0) ImageOps.resizeToWidth(page, FRAME_WIDTH) else page
        val w = g.w; val h = g.h
        val ink = inkMask(g)
        val hm = longRuns(dilateV(ink, w, h, 1), w, h, (w * 0.06).toInt(), horizontal = true)
        val vm = longRuns(dilateH(ink, w, h, 1), w, h, (h * 0.04).toInt(), horizontal = false)
        val hRules = trace(hm, w, h, horizontal = true)
        val vRules = trace(vm, w, h, horizontal = false)
        if (hRules.size < 3) return null
        val s = 1.0 / k
        // Targets: each rule's own position at the page centre, in full-resolution pixels.
        val xc = w / 2.0; val yc = h / 2.0
        val hT = hRules.map { it.at(xc) }; val vT = vRules.map { it.at(yc) }
        var maxShift = 0.0
        for (r in hRules) for (x in listOf(r.from, r.to)) maxShift = max(maxShift, abs(r.at(x) - r.at(xc)))
        for (r in vRules) for (y in listOf(r.from, r.to)) maxShift = max(maxShift, abs(r.at(y) - r.at(yc)))
        if (maxShift > min(w, h) * 0.04) return null
        // Backward map on a coarse grid (every [step] output pixels), bilinear in between.
        val W = page.w; val H = page.h
        val step = 8
        val gw = W / step + 2; val gh = H / step + 2
        val mapX = FloatArray(gw * gh); val mapY = FloatArray(gw * gh)
        for (j in 0 until gh) for (i in 0 until gw) {
            val X = i * step * k; val Y = j * step * k   // work-scale output position
            val sx = if (vRules.size >= 2) between(vRules, vT, X, Y) else X
            val sy = between(hRules, hT, Y, sx)
            mapX[j * gw + i] = (sx * s).toFloat(); mapY[j * gw + i] = (sy * s).toFloat()
        }
        val out = ByteArray(W * H)
        for (y in 0 until H) {
            val j = y / step; val ty = (y - j * step).toFloat() / step
            for (x in 0 until W) {
                val i = x / step; val tx = (x - i * step).toFloat() / step
                val a = j * gw + i
                val sx = (mapX[a] * (1 - tx) + mapX[a + 1] * tx) * (1 - ty) + (mapX[a + gw] * (1 - tx) + mapX[a + gw + 1] * tx) * ty
                val sy = (mapY[a] * (1 - tx) + mapY[a + 1] * tx) * (1 - ty) + (mapY[a + gw] * (1 - tx) + mapY[a + gw + 1] * tx) * ty
                out[y * W + x] = if (sx < 0f || sy < 0f || sx > W - 1f || sy > H - 1f) 255.toByte()
                else ImageOps.bilinear(page, sx.toDouble(), sy.toDouble()).toByte()
            }
        }
        return Flattened(Gray(W, H, out), hRules.size, vRules.size, maxShift * s)
    }

    /**
     * Source coordinate across the rules for target coordinate [t] (across) at position [along]: between the two
     * rules whose targets bracket [t], linearly; beyond the first/last rule, that rule's shift.
     */
    private fun between(rules: List<Rule>, targets: List<Double>, t: Double, along: Double): Double {
        val n = rules.size
        if (t <= targets[0]) return t + (rules[0].at(along) - targets[0])
        if (t >= targets[n - 1]) return t + (rules[n - 1].at(along) - targets[n - 1])
        var lo = 0; var hi = n - 1
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (targets[m] <= t) lo = m else hi = m }
        val f = (t - targets[lo]) / (targets[hi] - targets[lo])
        val a = rules[lo].at(along); val b = rules[hi].at(along)
        return a + f * (b - a)
    }

    /**
     * Traces the printed rules of [m] (long-run pixels): seeds where the middle 20 % strip is crossed, then a walk
     * outward in 6-px steps following the mean position within ±3 px, bridging gaps up to 90 px. Rules spanning at
     * least 55 % of the page are fitted as quadratics (one round of outlier rejection); near-duplicates are merged.
     */
    private fun trace(m: BooleanArray, w: Int, h: Int, horizontal: Boolean): List<Rule> {
        val along = if (horizontal) w else h
        val across = if (horizontal) h else w
        fun on(a: Int, c: Int): Boolean = if (horizontal) m[c * w + a] else m[a * w + c]
        val a0 = (along * 0.4).toInt(); val a1 = (along * 0.6).toInt()
        val profile = IntArray(across)
        for (c in 0 until across) { var n = 0; for (a in a0 until a1) if (on(a, c)) n++; profile[c] = n }
        val need = (a1 - a0) * 0.5
        val seeds = ArrayList<Double>()
        var c = 0
        while (c < across) {
            if (profile[c] >= need) {
                var e = c; var sum = 0.0; var wt = 0.0
                while (e < across && profile[e] >= need) { sum += e * profile[e].toDouble(); wt += profile[e]; e++ }
                seeds += sum / wt; c = e
            } else c++
        }
        val stepA = 6; val win = 3; val maxMiss = 15
        val rules = ArrayList<Rule>()
        for (seed in seeds) {
            val pts = ArrayList<DoubleArray>()
            for (dir in intArrayOf(1, -1)) {
                var pos = seed; var miss = 0
                var a = (along / 2) - (if (dir > 0) 0 else stepA)
                while (a in 0 until along - stepA + 1 && miss <= maxMiss) {
                    var sum = 0.0; var n = 0
                    val lo = (pos - win).roundToInt().coerceAtLeast(0); val hi = (pos + win).roundToInt().coerceAtMost(across - 1)
                    for (aa in a until a + stepA) for (cc in lo..hi) if (on(aa, cc)) { sum += cc; n++ }
                    if (n >= stepA) { pos = sum / n; miss = 0; pts += doubleArrayOf(a + stepA / 2.0, pos) } else miss++
                    a += dir * stepA
                }
            }
            if (pts.size < 6) continue
            val from = pts.minOf { it[0] }; val to = pts.maxOf { it[0] }
            if (to - from < along * 0.55) continue
            val q = quadratic(pts) ?: continue
            val kept = pts.filter { abs(it[1] - (q[0] + q[1] * it[0] + q[2] * it[0] * it[0])) <= 2.0 }
            val q2 = if (kept.size >= pts.size * 0.6) quadratic(kept) ?: q else q
            val rule = Rule(q2[0], q2[1], q2[2], from, to)
            if (rules.none { abs(it.at(along / 2.0) - rule.at(along / 2.0)) < 4.0 }) rules += rule
        }
        return consistent(rules.sortedBy { it.at(along / 2.0) }, along)
    }

    /**
     * Drops rules whose bend disagrees with their neighbours'. A sheet bends smoothly, so the bend profile of a rule
     * (its shift relative to the page middle, sampled along it) must match the median profile of the ±3 rules next
     * to it within 4 px (work scale); a trace that slid onto a word or a neighbouring rule does not.
     */
    private fun consistent(rules: List<Rule>, along: Int): List<Rule> {
        if (rules.size < 4) return rules
        val mid = along / 2.0
        val samples = (0..10).map { along * it / 10.0 }
        val keep = rules.filterIndexed { i, r ->
            val nb = (maxOf(0, i - 3)..minOf(rules.size - 1, i + 3)).filter { it != i }.map { rules[it] }
            samples.all { t ->
                if (t < r.from || t > r.to) return@all true
                val others = nb.filter { t >= it.from && t <= it.to }.map { it.bend(t, mid) }.sorted()
                if (others.size < 2) return@all true
                abs(r.bend(t, mid) - others[others.size / 2]) <= 4.0
            }
        }
        return keep
    }

    /** Least-squares quadratic c0 + c1·t + c2·t² through (t, v) points (t centred for conditioning). */
    private fun quadratic(pts: List<DoubleArray>): DoubleArray? {
        if (pts.size < 3) return null
        val mt = pts.sumOf { it[0] } / pts.size
        var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0; var v0 = 0.0; var v1 = 0.0; var v2 = 0.0
        for (p in pts) {
            val t = p[0] - mt; val t2 = t * t
            s0 += 1; s1 += t; s2 += t2; s3 += t2 * t; s4 += t2 * t2
            v0 += p[1]; v1 += p[1] * t; v2 += p[1] * t2
        }
        // Solve [[s0 s1 s2][s1 s2 s3][s2 s3 s4]] · [a b c] = [v0 v1 v2] (Cramer).
        fun det(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double, g: Double, h: Double, i: Double) =
            a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val d = det(s0, s1, s2, s1, s2, s3, s2, s3, s4)
        if (abs(d) < 1e-9) return null
        val a = det(v0, s1, s2, v1, s2, s3, v2, s3, s4) / d
        val b = det(s0, v0, s2, s1, v1, s3, s2, v2, s4) / d
        val cc = det(s0, s1, v0, s1, s2, v1, s2, s3, v2) / d
        // Un-centre: v = a + b(t−mt) + c(t−mt)².
        return doubleArrayOf(a - b * mt + cc * mt * mt, b - 2 * cc * mt, cc)
    }

    // ------------------------------------------------------------------ 4. clean («اسکن تمیز»)

    /**
     * CamScanner-«Magic Pro»-like cleaning of a cut page: the paper's own brightness is estimated per block (a high
     * percentile, so ink does not count) and divided out — shadows, a lamp on one side and the grey cast of a phone
     * photo all go — then a steep tone curve turns the paper white and the print black. [lo]/[hi] are the
     * normalised levels (0–255, paper = 255) that become pure black / pure white.
     */
    fun clean(g: Gray, lo: Int = CLEAN_LO, hi: Int = CLEAN_HI, gamma: Double = CLEAN_GAMMA): Gray {
        val w = g.w; val h = g.h
        val bs = max(8, max(w, h) / 150)
        val gw = (w + bs - 1) / bs; val gh = (h + bs - 1) / bs
        val small = IntArray(gw * gh)
        val hist = IntArray(256)
        for (by in 0 until gh) for (bx in 0 until gw) {
            java.util.Arrays.fill(hist, 0)
            val x0 = bx * bs; val y0 = by * bs; val x1 = min(w, x0 + bs); val y1 = min(h, y0 + bs)
            var n = 0
            for (y in y0 until y1) { val row = y * w; for (x in x0 until x1) { hist[g.data[row + x].toInt() and 0xFF]++; n++ } }
            // 90th percentile: the paper between the strokes.
            var acc = 0; var v = 255; val target = n * 0.90
            for (i in 0 until 256) { acc += hist[i]; if (acc >= target) { v = i; break } }
            small[by * gw + bx] = v
        }
        // A block full of print (a thick title, a stamp) has no paper in it: take the brightest neighbour, twice.
        var bg = small
        repeat(2) {
            val nb = IntArray(gw * gh)
            for (y in 0 until gh) for (x in 0 until gw) {
                var m = 0
                for (dy in -1..1) for (dx in -1..1) {
                    val yy = y + dy; val xx = x + dx
                    if (yy in 0 until gh && xx in 0 until gw) m = max(m, bg[yy * gw + xx])
                }
                nb[y * gw + x] = m
            }
            bg = nb
        }
        // Smooth (box 3×3) so block borders never show.
        val sm = IntArray(gw * gh)
        for (y in 0 until gh) for (x in 0 until gw) {
            var s = 0; var c = 0
            for (dy in -1..1) for (dx in -1..1) {
                val yy = y + dy; val xx = x + dx
                if (yy in 0 until gh && xx in 0 until gw) { s += bg[yy * gw + xx]; c++ }
            }
            sm[y * gw + x] = s / c
        }
        val lut = IntArray(256 * 2) { n ->
            when {
                n <= lo -> 0
                n >= hi -> 255
                else -> (Math.pow((n - lo).toDouble() / (hi - lo), gamma) * 255).roundToInt().coerceIn(0, 255)
            }
        }
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5) / bs - 0.5).coerceIn(0.0, gh - 1.0)
            val y0 = fy.toInt(); val y1 = min(gh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5) / bs - 0.5).coerceIn(0.0, gw - 1.0)
                val x0 = fx.toInt(); val x1 = min(gw - 1, x0 + 1); val tx = fx - x0
                val b = (sm[y0 * gw + x0] * (1 - tx) + sm[y0 * gw + x1] * tx) * (1 - ty) +
                    (sm[y1 * gw + x0] * (1 - tx) + sm[y1 * gw + x1] * tx) * ty
                val v = g.data[y * w + x].toInt() and 0xFF
                val n = (v * 255.0 / max(24.0, b)).roundToInt().coerceIn(0, 511)
                out[y * w + x] = lut[n].toByte()
            }
        }
        return Gray(w, h, out)
    }

    // ------------------------------------------------------------------ geometry helpers

    /** Homography (8 coefficients, h8 = 1) mapping the rectangle (0,0)–(w,h) onto [q] (TL TR BR BL). */
    fun homography(q: DocumentDetector.Quad, w: Double, h: Double): DoubleArray? {
        val dst = doubleArrayOf(0.0, 0.0, w, 0.0, w, h, 0.0, h)
        val src = DoubleArray(8) { i -> if (i % 2 == 0) q.x[i / 2].toDouble() else q.y[i / 2].toDouble() }
        val hm = runCatching { ImageOps.solveHomography(dst, src) }.getOrNull() ?: return null
        if (hm.size != 8 || hm.any { !it.isFinite() }) return null
        return hm
    }

    fun map(hm: DoubleArray, x: Double, y: Double): DoubleArray {
        val d = hm[6] * x + hm[7] * y + 1.0
        return doubleArrayOf((hm[0] * x + hm[1] * y + hm[2]) / d, (hm[3] * x + hm[4] * y + hm[5]) / d)
    }

    fun mapQuad(hm: DoubleArray, q: DocumentDetector.Quad): DocumentDetector.Quad {
        val x = FloatArray(4); val y = FloatArray(4)
        for (i in 0 until 4) { val p = map(hm, q.x[i].toDouble(), q.y[i].toDouble()); x[i] = p[0].toFloat(); y[i] = p[1].toFloat() }
        return DocumentDetector.Quad(x, y)
    }

    /** Backward bilinear warp; pixels sampled outside [src] become paper white. */
    fun warp(src: Gray, hm: DoubleArray, outW: Int, outH: Int, offset: Double = 0.0): Gray {
        val out = Gray.of(outW, outH, 255)
        for (y in 0 until outH) {
            val v = y - offset
            for (x in 0 until outW) {
                val u = x - offset
                val d = hm[6] * u + hm[7] * v + 1.0
                if (abs(d) < 1e-9) continue
                val sx = (hm[0] * u + hm[1] * v + hm[2]) / d
                val sy = (hm[3] * u + hm[4] * v + hm[5]) / d
                if (sx < -0.5 || sy < -0.5 || sx > src.w - 0.5 || sy > src.h - 0.5) continue
                out.data[y * outW + x] = ImageOps.bilinear(src, sx, sy).toByte()
            }
        }
        return out
    }

    private fun dist(q: DocumentDetector.Quad, i: Int, j: Int): Float = hypot(q.x[i] - q.x[j], q.y[i] - q.y[j])

    private fun corners(top: Line, right: Line, bottom: Line, left: Line): DocumentDetector.Quad? {
        val tl = top.cross(left) ?: return null; val tr = top.cross(right) ?: return null
        val br = bottom.cross(right) ?: return null; val bl = bottom.cross(left) ?: return null
        return DocumentDetector.Quad(
            floatArrayOf(tl[0].toFloat(), tr[0].toFloat(), br[0].toFloat(), bl[0].toFloat()),
            floatArrayOf(tl[1].toFloat(), tr[1].toFloat(), br[1].toFloat(), bl[1].toFloat()),
        )
    }

    private fun plausible(q: DocumentDetector.Quad, w: Int, h: Int, minArea: Double): Boolean {
        if (q.x.any { !it.isFinite() } || q.y.any { !it.isFinite() }) return false
        val mx = w * 0.08f; val my = h * 0.08f
        for (i in 0 until 4) if (q.x[i] < -mx || q.x[i] > w + mx || q.y[i] < -my || q.y[i] > h + my) return false
        if (!ImageOps.isConvexQuad(q.x, q.y, min(w, h) * 0.15)) return false
        // TL must be top-left etc. (no twisted correspondence).
        if (q.x[1] <= q.x[0] || q.x[2] <= q.x[3] || q.y[3] <= q.y[0] || q.y[2] <= q.y[1]) return false
        return ImageOps.quadArea(q.x, q.y) >= w.toDouble() * h * minArea
    }

    private fun inQuad(q: DocumentDetector.Quad, x: Double, y: Double): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val c = (q.x[j] - q.x[i]) * (y - q.y[i]) - (q.y[j] - q.y[i]) * (x - q.x[i])
            val s = if (c > 0) 1 else if (c < 0) -1 else 0
            if (s != 0) { if (sign == 0) sign = s else if (s != sign) return false }
        }
        return true
    }

    /** The central part of a side (drops [cut] of the samples at each end, where the corners round off). */
    private fun middle(pts: List<DoubleArray>, cut: Double): List<DoubleArray> {
        val n = pts.size
        val a = (n * cut).toInt(); val b = n - a
        return if (b - a < 8) pts else pts.subList(a, b)
    }

    /**
     * Robust line through [pts]: deterministic RANSAC over point pairs (inlier distance [tol]), then a total-least-
     * squares refit on the inliers. Null when fewer than 8 points or under 35 % of them agree.
     */
    fun fit(pts: List<DoubleArray>, tol: Double): Line? {
        val n = pts.size
        if (n < 8) return null
        var best: Line? = null; var bestCount = 0
        var seed = 0x2545F491L
        fun next(bound: Int): Int { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 33) % bound).toInt() }
        val iterations = 300
        for (it in 0 until iterations) {
            val i = next(n); var j = next(n)
            if (i == j) j = (j + n / 2) % n
            val p = pts[i]; val q = pts[j]
            val dx = q[0] - p[0]; val dy = q[1] - p[1]
            val len = hypot(dx, dy)
            if (len < n * 0.2) continue
            val a = -dy / len; val b = dx / len; val c = -(a * p[0] + b * p[1])
            var count = 0
            for (r in pts) if (abs(a * r[0] + b * r[1] + c) <= tol) count++
            if (count > bestCount) { bestCount = count; best = Line(a, b, c) }
        }
        val line = best ?: return null
        if (bestCount < n * 0.35) return null
        // Total least squares on the inliers.
        var sx = 0.0; var sy = 0.0; var m = 0
        val inl = pts.filter { abs(line.a * it[0] + line.b * it[1] + line.c) <= tol * 1.5 }
        for (r in inl) { sx += r[0]; sy += r[1]; m++ }
        val cx = sx / m; val cy = sy / m
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (r in inl) { val dx = r[0] - cx; val dy = r[1] - cy; xx += dx * dx; yy += dy * dy; xy += dx * dy }
        val theta = 0.5 * kotlin.math.atan2(2 * xy, xx - yy)
        val dx = kotlin.math.cos(theta); val dy = kotlin.math.sin(theta)
        val a = -dy; val b = dx
        return Line(a, b, -(a * cx + b * cy))
    }

    // ------------------------------------------------------------------ masks

    /** Ink = clearly darker than the local background (box mean, radius ~1.5 % of the width). */
    private fun inkMask(g: Gray): BooleanArray {
        val r = max(6, g.w / 70)
        val bg = ImageOps.boxBlurInts(g, r)
        return BooleanArray(g.w * g.h) { i -> val v = g.data[i].toInt() and 0xFF; bg[i] - v > INK_CONTRAST && v < 215 }
    }

    /** Pixels of runs of at least [minLen] along rows ([horizontal]) or columns, bridging gaps of ≤ 3 px. */
    private fun longRuns(m: BooleanArray, w: Int, h: Int, minLen: Int, horizontal: Boolean): BooleanArray {
        val out = BooleanArray(w * h)
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        for (l in 0 until lines) {
            var start = -1; var lastOn = -10
            for (i in 0..len) {
                val on = i < len && m[if (horizontal) l * w + i else i * w + l]
                if (on) {
                    if (start < 0 || i - lastOn > 4) {
                        if (start >= 0 && lastOn - start + 1 >= minLen) mark(out, w, l, start, lastOn, horizontal)
                        start = i
                    }
                    lastOn = i
                } else if (i == len && start >= 0 && lastOn - start + 1 >= minLen) mark(out, w, l, start, lastOn, horizontal)
            }
        }
        return out
    }

    private fun mark(out: BooleanArray, w: Int, l: Int, a: Int, b: Int, horizontal: Boolean) {
        for (i in a..b) out[if (horizontal) l * w + i else i * w + l] = true
    }

    private fun dilateV(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) if (m[y * w + x]) for (d in -r..r) { val yy = y + d; if (yy in 0 until h) out[yy * w + x] = true }
        return out
    }

    private fun dilateH(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) if (m[y * w + x]) for (d in -r..r) { val xx = x + d; if (xx in 0 until w) out[y * w + xx] = true }
        return out
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int) = dilateV(dilateH(m, w, h, r), w, h, r)

    private fun erode(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val inv = BooleanArray(w * h) { !m[it] }
        val d = dilate(inv, w, h, r)
        return BooleanArray(w * h) { !d[it] }
    }

    /** Largest 4-connected true region (iterative fill). */
    private fun largest(m: BooleanArray, w: Int, h: Int): BooleanArray? {
        val lab = IntArray(w * h)
        val stack = IntArray(w * h)
        var next = 0; var bestLab = 0; var bestSize = 0
        for (s in 0 until w * h) {
            if (!m[s] || lab[s] != 0) continue
            next++
            var sp = 0; stack[sp++] = s; lab[s] = next; var size = 0
            while (sp > 0) {
                val i = stack[--sp]; size++
                val x = i % w; val y = i / w
                if (x > 0 && m[i - 1] && lab[i - 1] == 0) { lab[i - 1] = next; stack[sp++] = i - 1 }
                if (x < w - 1 && m[i + 1] && lab[i + 1] == 0) { lab[i + 1] = next; stack[sp++] = i + 1 }
                if (y > 0 && m[i - w] && lab[i - w] == 0) { lab[i - w] = next; stack[sp++] = i - w }
                if (y < h - 1 && m[i + w] && lab[i + w] == 0) { lab[i + w] = next; stack[sp++] = i + w }
            }
            if (size > bestSize) { bestSize = size; bestLab = next }
        }
        if (bestLab == 0) return null
        return BooleanArray(w * h) { lab[it] == bestLab }
    }

    const val CLEAN_LO = 150
    const val CLEAN_HI = 230
    const val CLEAN_GAMMA = 1.6
    const val SCAN_MEDIAN = 238
    const val SCAN_MID_FRACTION = 0.15
    const val MIN_FLATTEN_RULES = 4
    /** 7.1.1 [findTrim]: grey level below which a pixel of a cleaned page counts as dark. */
    const val TRIM_DARK = 128
    /** A long dark structure wider than this share of the page width is a band (paper edge, desk), not a rule. */
    const val TRIM_BAND = 0.014
    /** Dark share of the page that must lie outside the frame before anything is whitened. */
    const val TRIM_MIN_DARK = 0.002
    const val TRIM_NOTE = "لبهٔ تیرهٔ کاغذ/میز بیرون قاب جدول سفید شد"
    /** 7.1.2 [forGallery]: the frame may lie this share of the page from the edge (the title above the table). */
    const val GALLERY_EDGE = 0.20
    /** 7.1.2 [forGallery]: grey level below which a pixel outside the frame belongs to a band (its soft fringe too). */
    const val GALLERY_SHADOW = 215
    /** 7.1.2 [forGallery]: a band is at least this share of the page long (a stamp or a word never is). */
    const val GALLERY_LONG = 0.30
    private const val MIN_PAPER_STEP = 40
    private const val MIN_PAPER_AREA = 0.15
    private const val MIN_PAPER_FILL = 0.88
    private const val INK_CONTRAST = 28
}
