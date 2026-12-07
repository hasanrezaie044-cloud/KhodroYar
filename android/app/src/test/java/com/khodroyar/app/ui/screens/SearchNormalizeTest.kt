package com.khodroyar.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.5.0 global search: digits and Arabic letter forms never hide a record. */
class SearchNormalizeTest {
    @Test fun persianAndArabicDigitsMatchStoredLatinDates() {
        assertEquals("1405/09/10", searchNormalize("۱۴۰۵/۰۹/۱۰"))
        assertEquals("1405", searchNormalize("١٤٠٥"))
        assertTrue(searchNormalize("سرویس 1405/09/10 اصفهان").contains(searchNormalize("۱۴۰۵/۰۹")))
    }

    @Test fun arabicYehKafAndCaseAreFolded() {
        assertEquals(searchNormalize("کیلومتر"), searchNormalize("كيلومتر"))
        assertEquals("abc", searchNormalize("AbC"))
        assertEquals("می شود", searchNormalize("می\u200cشود"))
    }
}
