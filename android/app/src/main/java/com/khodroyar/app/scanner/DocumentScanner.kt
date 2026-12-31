package com.khodroyar.app.scanner

import com.khodroyar.app.scanner.core.DocumentDetector
import com.khodroyar.app.scanner.core.Enhancer
import com.khodroyar.app.scanner.core.Gray
import com.khodroyar.app.scanner.core.ImageOps
import com.khodroyar.app.scanner.core.PageLocator
import com.khodroyar.app.scanner.core.ScanLog
import com.khodroyar.app.scanner.core.ScanMode
import com.khodroyar.app.scanner.core.ScanPipeline
import kotlin.math.abs

/**
 * Host-side facade over the ported scanner core (pure Kotlin, no Android types, so the
 * whole flow is JVM-testable). The core runs on-device only: no network, files or ML.
 *
 * Contract with the work-report flow:
 *  - [detect] proposes four corners; the user can always move them.
 *  - [rectify] warps exactly the corners the user confirmed (never re-detects).
 *  - [variant] produces the page that will be uploaded. [Output.RECTIFIED] is the
 *    perspective-corrected capture with no tonal change; [Output.GENTLE] is the
 *    source's SMART mode (shadow removal and a small contrast lift), and it is only
 *    offered when [Enhancer.checkForOcr] confirms that stroke energy was preserved.
 */
object DocumentScanner {
    /** Long edge of the rectified page. ≥ 2000 px on the short side keeps small digits legible for text recognition. */
    const val OUTPUT_LONG_EDGE = 3200

    /** Corner support below which the crop screen marks a handle as a guess. */
    const val WEAK_CORNER = 0.55f

    enum class Output(val labelFa: String, val mode: ScanMode) {
        RECTIFIED("فقط صاف‌شده", ScanMode.ORIGINAL),
        GENTLE("روشن‌سازی ملایم", ScanMode.SMART),
    }

    data class Detection(
        /** TL, TR, BR, BL in source pixels; the full frame minus 3 % when nothing was found. */
        val quad: DocumentDetector.Quad,
        val found: Boolean,
        val confidence: List<Float>,
        val clipped: Boolean,
        val reasonFa: String,
        val elapsedMs: Long,
    )

    data class Rectified(
        val page: Gray,
        val notesFa: List<String>,
        val elapsedMs: Long,
    )

    data class Variant(val image: Gray, val output: Output, val safe: Boolean, val reasonFa: String)

    fun detect(source: Gray): Detection {
        val t0 = System.currentTimeMillis()
        ScanLog.drain()
        val page = runCatching { PageLocator.locate(source) }.getOrNull()
        val quad = page?.quad?.takeIf { usable(it, source.w, source.h) }
        ScanLog.drain()
        if (page == null || quad == null) {
            return Detection(fullFrame(source.w, source.h), false, List(4) { 0f }, false,
                "کادر برگه خودکار پیدا نشد؛ گوشه‌ها را روی لبهٔ برگه بکشید.", System.currentTimeMillis() - t0)
        }
        val confidence = when (page.source) {
            PageLocator.Source.HINT, PageLocator.Source.OUTLINE ->
                runCatching { DocumentDetector.cornerConfidence(source, quad) }.getOrNull()?.takeIf { it.size == 4 }
            else -> null
        } ?: frameEdgeConfidence(source, quad)
        val reason = when {
            page.clipped -> "برگه از کادر عکس بیرون زده؛ گوشه‌های کنار عکس را بررسی کنید."
            confidence.any { it < WEAK_CORNER } -> "کادر پیدا شد؛ گوشه‌های زرد را بررسی کنید."
            else -> "کادر برگه پیدا شد؛ در صورت نیاز گوشه‌ها را جابه‌جا کنید."
        }
        return Detection(quad, true, confidence, page.clipped, reason, System.currentTimeMillis() - t0)
    }

    /** Warps exactly [quad]; returns null when the quad is unusable. */
    fun rectify(source: Gray, quad: DocumentDetector.Quad): Rectified? {
        if (!usable(quad, source.w, source.h)) return null
        ScanLog.drain()
        val result = ScanPipeline.run(
            source, hint = quad, allowExtent = false, requestedLongEdge = OUTPUT_LONG_EDGE,
            presentMode = ScanMode.ORIGINAL, confirmedHint = true, chooseOcrInput = false,
        )
        ScanLog.drain()
        val page = result.rectified
        if (page.w < 300 || page.h < 300) return null
        val notes = result.notes.filterNot { it.startsWith("نمایش/PDF") || it.startsWith("ورودی OCR") }
        return Rectified(page, notes, result.elapsedMs)
    }

    /** The page for [output], turned [quarterTurns] clockwise. */
    fun variant(rectified: Gray, output: Output, quarterTurns: Int = 0): Variant {
        val base = when (output) {
            Output.RECTIFIED -> Variant(rectified, output, true, "بدون تغییر روشنایی یا کنتراست")
            Output.GENTLE -> {
                val enhanced = runCatching { Enhancer.present(rectified, ScanMode.SMART) }.getOrNull()
                if (enhanced == null) {
                    Variant(rectified, Output.RECTIFIED, false, "روشن‌سازی انجام نشد؛ نسخهٔ صاف‌شده استفاده می‌شود")
                } else {
                    val verdict = Enhancer.checkForOcr(rectified, enhanced)
                    if (verdict.safe) Variant(enhanced, output, true, "سایه و زمینه یکنواخت شد؛ خطوط حفظ شدند")
                    else Variant(rectified, Output.RECTIFIED, false, "روشن‌سازی خطوط را تغییر می‌داد (${verdict.reason})؛ نسخهٔ صاف‌شده استفاده می‌شود")
                }
            }
        }
        val turns = Math.floorMod(quarterTurns, 4)
        return if (turns == 0) base else base.copy(image = ImageOps.rotateRightAngle(base.image, turns * 90))
    }

    fun fullFrame(w: Int, h: Int): DocumentDetector.Quad {
        val mx = w * 0.03f
        val my = h * 0.03f
        return DocumentDetector.Quad(floatArrayOf(mx, w - mx, w - mx, mx), floatArrayOf(my, my, h - my, h - my))
    }

    /** Convex, non-degenerate, inside the frame and at least 5 % of it. */
    fun usable(q: DocumentDetector.Quad, w: Int, h: Int): Boolean {
        if (q.x.size != 4 || q.y.size != 4) return false
        for (i in 0 until 4) {
            if (!q.x[i].isFinite() || !q.y[i].isFinite()) return false
            if (q.x[i] < -1f || q.y[i] < -1f || q.x[i] > w + 1f || q.y[i] > h + 1f) return false
        }
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val k = (i + 2) % 4
            val cross = (q.x[j] - q.x[i]) * (q.y[k] - q.y[j]) - (q.y[j] - q.y[i]) * (q.x[k] - q.x[j])
            if (abs(cross) < 1e-3f) return false
            val s = if (cross > 0f) 1 else -1
            if (sign == 0) sign = s else if (sign != s) return false
        }
        return ImageOps.quadArea(q.x, q.y) >= w.toDouble() * h * 0.05
    }

    /** Corners on the frame border are guesses (the sheet continues beyond the photo). */
    private fun frameEdgeConfidence(source: Gray, q: DocumentDetector.Quad): List<Float> {
        val mx = source.w * 0.01f
        val my = source.h * 0.01f
        return List(4) { i ->
            val onEdge = q.x[i] <= mx || q.x[i] >= source.w - 1 - mx || q.y[i] <= my || q.y[i] >= source.h - 1 - my
            if (onEdge) 0.3f else 0.8f
        }
    }
}
