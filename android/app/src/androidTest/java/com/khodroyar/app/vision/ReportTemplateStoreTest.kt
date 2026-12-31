package com.khodroyar.app.vision

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * 7.1.2: one confirmed template per column count. Before, only the last confirmed form was kept, so after an 11-column
 * 1405 page a 10-column 1403 page re-read all ten titles with the model (≈ 48 s on the owner's phone) and vice versa.
 */
class ReportTemplateStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var saved: Map<String, *>

    private val form1405 = ReportTemplate(11, List(12) { it / 11f }, List(11) { "عنوان $it" })
    private val form1403 = ReportTemplate(10, List(11) { it / 10f }, List(10) { "ستون $it" })

    private fun prefs() = context.getSharedPreferences("vision_report_template", android.content.Context.MODE_PRIVATE)

    @Before fun keepTheOwnersTemplates() { saved = HashMap(prefs().all); prefs().edit().clear().commit() }

    @After fun restore() {
        prefs().edit().clear().apply { saved.forEach { (k, v) -> if (v is String) putString(k, v) } }.commit()
    }

    @Test fun eachColumnCountKeepsItsOwnTemplate() {
        val store = ReportTemplateStore(context)
        store.save(form1405)
        store.save(form1403)
        assertEquals(form1403, store.load())       // the most recent, as before
        assertEquals(form1405, store.load(11))
        assertEquals(form1403, store.load(10))
        assertNull(store.load(12))                 // a changed (1406?) form has none yet
    }

    @Test fun aTemplateSavedByOlderVersionsStillServesItsColumnCount() {
        // 7.1.1 and earlier wrote only the single «default.v703» key.
        prefs().edit().putString("default.v703", form1405.toJson()).commit()
        val store = ReportTemplateStore(context)
        assertEquals(form1405, store.load(11))
        assertNull(store.load(10))
    }

    @Test fun clearForgetsEveryColumnCount() {
        val store = ReportTemplateStore(context)
        store.save(form1405); store.save(form1403)
        store.clear()
        assertNull(store.load())
        assertNull(store.load(11))
        assertNull(store.load(10))
    }
}
