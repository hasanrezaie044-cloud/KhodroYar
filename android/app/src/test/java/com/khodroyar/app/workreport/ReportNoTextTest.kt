package com.khodroyar.app.workreport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportNoTextTest {
    private fun failure(code: String?, kept: Int = 0) = FastOcrReportReader.PageFailed(
        "page-b", 2, code, ReportUpload.Kind.ENCODED_IMAGE,
        FastOcrReportReader.Result(List(kept) { OcrPage("p$it", it + 1, emptyList(), "متن", source = ReportTextSource.FASTOCR) }, emptyList()),
        "failed", IllegalStateException("failed"),
    )

    @Test fun noTextOnAPhotoOffersTheScanOfThatPage() {
        val advice = requireNotNull(ReportNoText.from(failure("no_text_detected"), scanned = false))
        assertEquals("page-b", advice.pageId)
        assertEquals(2, advice.pageNumber)
        assertTrue(advice.canScan)
        val text = advice.messageFa()
        assertTrue(text.contains("no_text_detected"))
        assertTrue(text.contains("صفحهٔ ۲"))
        assertTrue(text.contains("اسکن همین صفحه"))
        assertFalse(text.contains("نگه داشته شد"))
    }

    @Test fun anAlreadyScannedPageGetsPhotoAdviceInsteadOfAnotherScan() {
        val advice = requireNotNull(ReportNoText.from(failure("no_text_detected", kept = 1), scanned = true))
        assertFalse(advice.canScan)
        assertEquals(1, advice.keptPages)
        val text = advice.messageFa()
        assertFalse(text.contains("«اسکن همین صفحه»"))
        assertTrue(text.contains("اسکن‌شده بود"))
        assertTrue(text.contains("۱ صفحهٔ قبلی"))
    }

    @Test fun otherFailuresAreNotTreatedAsNoText() {
        assertNull(ReportNoText.from(failure("buy_pages"), scanned = false))
        assertNull(ReportNoText.from(failure("timeout"), scanned = false))
        assertNull(ReportNoText.from(failure(null), scanned = false))
    }
}
