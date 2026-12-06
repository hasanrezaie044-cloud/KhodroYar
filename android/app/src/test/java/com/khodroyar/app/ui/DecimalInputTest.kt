package com.khodroyar.app.ui

import com.khodroyar.app.ui.components.asDouble
import com.khodroyar.app.ui.components.decimalInput
import org.junit.Assert.assertEquals
import org.junit.Test

/** 6.1.0 manual hours: decimal entry in Persian or Latin digits, never rounded. */
class DecimalInputTest {
    @Test fun persianDigitsAndDecimalSeparatorBecomeLatin() {
        assertEquals("7.5", "۷٫۵".decimalInput())
        assertEquals("8.25", "۸.۲۵".decimalInput())
        assertEquals("10.5", "١٠٫٥".decimalInput())
    }

    @Test fun onlyTheFirstDecimalPointIsKeptAndLettersAreDropped() {
        assertEquals("8.25", "8.2.5".decimalInput())
        assertEquals("12", "12 ساعت".decimalInput())
        assertEquals("", "".decimalInput())
        assertEquals(".5", ".5".decimalInput())
    }

    @Test fun cleanedValueParsesToTheExactHours() {
        assertEquals(7.5, "۷٫۵".decimalInput().asDouble(), 0.0)
        assertEquals(8.25, "8.25".decimalInput().asDouble(), 0.0)
        assertEquals(0.0, "".decimalInput().asDouble(), 0.0)
    }
}
