package com.khodroyar.app.scanner.core

import com.khodroyar.app.vision.ClassicTable

/**
 * 7.1.0: the «table check» that decides between the rule-flattened page and the UVDoc page — the report reader's
 * own measure ([ClassicTable.score]: dates read in order first, then matched row numbers) at the reader's working
 * size. A page with no readable table scores −1.
 */
object TableCheck {
    const val WORK_EDGE = 2400

    fun of(page: Gray): TableScan.Check {
        val t = ClassicTable.analyse(ScanPipeline.downscaleTo(page, WORK_EDGE)) ?: return TableScan.Check(-1, false)
        return TableScan.Check(t.score, t.confident)
    }
}
