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
    fun load(): ReportTemplate? = prefs.getString("default", null)?.let { ReportTemplate.fromJson(it) }
    fun save(t: ReportTemplate) { prefs.edit().putString("default", t.toJson()).apply() }
    fun clear() { prefs.edit().remove("default").apply() }
}
