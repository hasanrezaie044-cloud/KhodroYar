package com.khodroyar.app.vision

import android.content.Context
import com.khodroyar.app.core.text.PersianInput
import org.json.JSONArray
import org.json.JSONObject

/**
 * Template Memory: remembers the structure of the company form (column count, column boundaries, printed
 * titles) after the user confirms a read. The next page is checked against it; a changed form is reported
 * instead of silently mapping values into the wrong fields. Stored locally only (no report values).
 */
data class ReportTemplate(val columns: Int, val boundaries: List<Float>, val headers: List<String>) {
    fun toJson(): String = JSONObject().put("columns", columns)
        .put("boundaries", JSONArray(boundaries.map { it.toDouble() })).put("headers", JSONArray(headers)).toString()

    companion object {
        fun fromJson(s: String): ReportTemplate? = runCatching {
            val o = JSONObject(s)
            val b = o.getJSONArray("boundaries"); val h = o.getJSONArray("headers")
            ReportTemplate(o.getInt("columns"), (0 until b.length()).map { b.getDouble(it).toFloat() }, (0 until h.length()).map { h.getString(it) })
        }.getOrNull()
    }
}

object TemplateDiff {
    const val BOUNDARY_TOLERANCE = 0.035f

    data class Result(val same: Boolean, val note: String)

    private fun norm(s: String) = PersianInput.latin(s).replace(Regex("[\\s\\u200c]+"), "")

    fun compare(saved: ReportTemplate?, columns: Int, boundaries: List<Float>, headers: List<String>?): Result {
        if (saved == null) return Result(true, "")
        if (saved.columns != columns) return Result(false, "تعداد ستون‌های فرم تغییر کرده (${saved.columns} → $columns)؛ ستون‌ها را بررسی کنید.")
        val moved = saved.boundaries.zip(boundaries).count { (a, b) -> kotlin.math.abs(a - b) > BOUNDARY_TOLERANCE }
        if (moved > 0) return Result(false, "جای $moved ستون نسبت به قالب ذخیره‌شده جابه‌جا شده؛ قالب فرم ممکن است عوض شده باشد.")
        if (headers != null && headers.size == saved.headers.size) {
            val changed = saved.headers.zip(headers).count { (a, b) -> norm(a).isNotEmpty() && norm(b).isNotEmpty() && norm(a) != norm(b) }
            if (changed > 0) return Result(false, "عنوان $changed ستون با قالب ذخیره‌شده فرق دارد؛ نگاشت ستون‌ها را بررسی کنید.")
        }
        return Result(true, "مطابق قالب ذخیره‌شده")
    }
}

class ReportTemplateStore(context: Context) {
    private val prefs = context.getSharedPreferences("vision_report_template", Context.MODE_PRIVATE)
    /**
     * 7.0.2: templates confirmed in 7.0.0/7.0.1 may hold the page's TITLE BOX as column titles (the header bug), and
     * the columns of such a page line up exactly, so they would be reused. They are dropped once; only templates
     * confirmed with the fixed header detection are kept.
     */
    fun load(): ReportTemplate? {
        // 7.0.3: 7.0.2 read the whole header row in one answer, which came back left-to-right on the real page;
        // templates confirmed with those titles are dropped too (titles are now read one cell at a time).
        if (LEGACY_KEYS.any { prefs.contains(it) }) prefs.edit().apply { LEGACY_KEYS.forEach { remove(it) } }.apply()
        return prefs.getString(KEY, null)?.let { ReportTemplate.fromJson(it) }
    }

    /**
     * 7.1.2: the template confirmed for a form with [columns] columns (the 1405 form has 11, the 1403 form 10, a 1406
     * form may differ again). Falls back to the most recent template when it has that many columns — templates saved
     * by 7.1.1 and earlier keep working. Null when no form with this column count was confirmed yet.
     */
    fun load(columns: Int): ReportTemplate? =
        prefs.getString(keyFor(columns), null)?.let { ReportTemplate.fromJson(it) }?.takeIf { it.columns == columns }
            ?: load()?.takeIf { it.columns == columns }

    /** Saves [t] as the most recent template and as the template for its column count (other counts are kept). */
    fun save(t: ReportTemplate) { val json = t.toJson(); prefs.edit().putString(KEY, json).putString(keyFor(t.columns), json).apply() }
    fun clear() {
        prefs.edit().remove(KEY).apply {
            LEGACY_KEYS.forEach { remove(it) }
            prefs.all.keys.filter { it.startsWith(BY_COLUMNS) }.forEach { remove(it) }
        }.apply()
    }

    private companion object {
        const val KEY = "default.v703"
        const val BY_COLUMNS = "columns.v712."
        val LEGACY_KEYS = listOf("default", "default.v702")
        fun keyFor(columns: Int) = BY_COLUMNS + columns
    }
}
