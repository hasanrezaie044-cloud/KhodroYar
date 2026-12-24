package com.khodroyar.app.workreport

import android.graphics.Bitmap
import com.khodroyar.app.scanner.DocumentScanner
import com.khodroyar.app.scanner.core.DocumentDetector

/** UI state of the optional on-device scanner for one page. Previews are ≤ 1600 px. */
data class ReportScanState(
    val pageId: String,
    val pageName: String,
    /** Pages still waiting after this one. */
    val queued: Int,
    val stage: Stage,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val preview: Bitmap? = null,
    val detection: DocumentScanner.Detection? = null,
    /** The corners the user last confirmed (kept when going back from review). */
    val quad: DocumentDetector.Quad? = null,
    val review: Bitmap? = null,
    val output: DocumentScanner.Output = DocumentScanner.Output.RECTIFIED,
    val turns: Int = 0,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val message: String = "",
) {
    enum class Stage { LOADING, CROP, PROCESSING, REVIEW, SAVING, FAILED }
}
