#!/usr/bin/env python3
"""Reproducible port of the document-scanner core from hasanrezaie044-cloud/Ocr.

usage: port.py OCR_CHECKOUT OUT_DIR
The checkout must be at commit 84af50c9c8f008e95ffa02beb2db2c2f510380c3.

It copies only the pure-Kotlin geometry/imaging files and applies the documented
adaptations; the result is checked in, so this script is provenance, not a build step.
KhodroYar-only files (ScanLog.kt, PaperBandLocator.kt) are maintained by hand.
"""
import os, re, sys

FILES = ["ImageOps", "Components", "DocumentDetector", "Perspective", "ScanQuality", "ArgbImage",
         "Enhancer", "OcrPrep", "PageLocator", "CornerRefiner", "LatticeLocator", "LiveDocumentGuard",
         "ScanPipeline"]
PKG_FROM = "package ir.atieh.formocr.pipeline"
PKG_TO = "package com.khodroyar.app.scanner.core"


def block(src, start):
    """Text of the brace-balanced block starting at index start."""
    i = src.index("{", start); depth = 0
    for j in range(i, len(src)):
        if src[j] == "{": depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0: return src[start:j + 1]
    raise ValueError("unbalanced")


def sub(s, old, new, count=1):
    assert old in s, old[:80]
    return s.replace(old, new, count)


def main(root, out):
    pipe = os.path.join(root, "app/src/main/kotlin/ir/atieh/formocr/pipeline")
    os.makedirs(out, exist_ok=True)
    text = {}
    for f in FILES:
        s = open(os.path.join(pipe, f + ".kt"), encoding="utf-8").read()
        s = sub(s, PKG_FROM, PKG_TO)
        s = s.replace("AppLog.add(", "ScanLog.add(").replace("CrashLog.record(", "ScanLog.add(")
        text[f] = s

    # 1. CellPreparer.boxBlur is the only thing ImageOps needs from the OCR stage.
    cp = open(os.path.join(pipe, "CellPreparer.kt"), encoding="utf-8").read()
    fn = block(cp, cp.index("    fun boxBlur(src: Gray, radius: Int): IntArray {")).replace("fun boxBlur(", "internal fun boxBlurInts(")
    s = text["ImageOps"].replace("CellPreparer.boxBlur(", "boxBlurInts(")
    k = s.index("object ImageOps {") + len("object ImageOps {\n")
    text["ImageOps"] = s[:k] + "    /** Separable box blur (from the source repo's CellPreparer; only this helper is needed). */\n" + fn + "\n\n" + s[k:]

    # 2. Deskew lives in the source's OcrEngine.kt; only the object is taken.
    oe = open(os.path.join(pipe, "OcrEngine.kt"), encoding="utf-8").read()
    deskew = block(oe, oe.index("object Deskew")).replace("AppLog.add(", "ScanLog.add(")
    doc_start = oe.rfind("/**", 0, oe.index("object Deskew"))
    doc = oe[doc_start:oe.index("object Deskew")] if oe.index("object Deskew") - doc_start < 4000 else ""
    text["Deskew"] = PKG_TO + "\n\nimport kotlin.math.abs\n\n" + doc + deskew + "\n"

    # 3. ScanPipeline: no FormGridDetector/OrientationRules/FormTemplate.
    s = text["ScanPipeline"]
    a = s.index("            val warped = try {"); b = s.index("            rectified = when {")
    s = s[:a] + '''            val warped = try {
                // KhodroYar adaptation: the source app chose the upright turn by
                // running its FormGridDetector (a template-specific table stage)
                // on throwaway warps. That stage is not part of this module: the
                // host applies EXIF orientation and the user's quarter turns, and
                // [PageLocator] reports the turn that made a sideways sheet
                // findable, so that turn is used directly.
                val prior = if (boxIsLandscape(quad)) formAspect(page.source) else null
                Perspective.rectify(source, quad, warpTarget, quarterTurn = page.turn, aspectOverride = prior)
            } catch (t: Throwable) {
                ScanLog.add("اصلاح پرسپکتیو صفحه شکست خورد", t)
                null
            }
''' + s[b:]
    a = s.index("    /**\n     * How much a throwaway warp looks like *this form*")
    b = s.index("    /** True when the page box is wider than it is tall. */")
    s = s[:a] + s[b:]
    a = s.index("    private fun orientationOf(page: Gray): Int {")
    b = s.index("\n    }\n", a) + len("\n    }\n")
    s = s[:a] + '    private fun orientationOf(@Suppress("UNUSED_PARAMETER") page: Gray): Int = 0\n' + s[b:]
    s = sub(s, "FormTemplate.WIDTH_PER_PITCH / FORM_ROWS", "FORM_WIDTH_PER_PITCH / FORM_ROWS")
    s = sub(s, "    private const val FORM_ROWS = 39.0",
            "    private const val FORM_ROWS = 39.0\n\n    /** FormTemplate.WIDTH_PER_PITCH of the source repo (table width in row pitches). */\n    private const val FORM_WIDTH_PER_PITCH = 31.6")
    # Host-confirmed corners and an optional (expensive) OCR-candidate search.
    s = sub(s, "        presentMode: ScanMode = ScanMode.SMART\n    ): Result {",
            "        presentMode: ScanMode = ScanMode.SMART,\n"
            "        /** KhodroYar: [hint] are corners the user confirmed; warp exactly them. */\n"
            "        confirmedHint: Boolean = false,\n"
            "        /** KhodroYar: run the source's 4-candidate OCR-input search ([OcrPrep]). */\n"
            "        chooseOcrInput: Boolean = true\n    ): Result {")
    s = sub(s, "        val page = PageLocator.locate(source, hint, allowExtent)",
            "        val page = if (confirmedHint && hint != null && ImageOps.isConvexQuad(hint.x, hint.y)) {\n"
            "            PageLocator.Page(hint, PageLocator.Source.HINT, \"برگه: کادر تأییدشدهٔ کاربر\", PageLocator.touchesFrame(source, hint))\n"
            "        } else {\n"
            "            PageLocator.locate(source, hint, allowExtent)\n"
            "        }")
    s = sub(s, "        val choice = OcrPrep.choose(rectified)\n        ScanLog.add(choice.describe())\n        notes.add(\"ورودی OCR: ${choice.labelFa}\")",
            "        val choice = if (chooseOcrInput) OcrPrep.choose(rectified) else null\n"
            "        choice?.let { ScanLog.add(it.describe()); notes.add(\"ورودی OCR: ${it.labelFa}\") }")
    s = sub(s, "            ocr = choice.image,\n            ocrLabel = choice.labelFa,",
            "            ocr = choice?.image ?: rectified,\n            ocrLabel = choice?.labelFa ?: ScanMode.ORIGINAL.labelFa,")
    text["ScanPipeline"] = s

    # 4. PageLocator: KhodroYar's frame-edge rung (PaperBandLocator) and helpers.
    s = text["PageLocator"]
    s = sub(s, "        LATTICE(\"از شبکهٔ جدول فرم\"),",
            "        LATTICE(\"از شبکهٔ جدول فرم\"),\n\n        /** KhodroYar: paper bands fitted up to the frame edges ([PaperBandLocator]). */\n        BAND(\"از نوار کاغذ تا لبهٔ کادر\"),")
    s = sub(s, "        // ---- 4. the form's lattice ----------------------------------------",
            '''        // ---- 3b. KhodroYar: a sheet running off the frame edges ------------
        val band = if (allowExtent) {
            runCatching { PaperBandLocator.locate(gray) }.getOrElse { t -> ScanLog.add("نوار کاغذ: استثنا", t); null }
        } else null
        if (band != null) {
            return Page(
                band.quad, Source.BAND,
                band.reason + (if (band.clipped) " — لبهٔ برگه از کادر بیرون زده" else ""), band.clipped
            )
        }

        // ---- 4. the form's lattice ----------------------------------------''')
    s = sub(s, "    /** Was a quad produced by a path that can carry corner geometry? */",
            '''    /** KhodroYar: true when any corner lies on (within 1 % of) the frame border. */
    fun touchesFrame(gray: Gray, q: DocumentDetector.Quad): Boolean {
        val mx = gray.w * 0.01f
        val my = gray.h * 0.01f
        return (0 until 4).any { q.x[it] <= mx || q.x[it] >= gray.w - 1 - mx || q.y[it] <= my || q.y[it] >= gray.h - 1 - my }
    }

    /** Was a quad produced by a path that can carry corner geometry? */''')
    text["PageLocator"] = s

    for f, s in text.items():
        open(os.path.join(out, f + ".kt"), "w", encoding="utf-8").write(s)
    print("ported", len(text), "files to", out)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
