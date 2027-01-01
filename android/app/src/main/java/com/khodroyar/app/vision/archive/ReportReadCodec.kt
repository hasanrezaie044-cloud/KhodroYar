package com.khodroyar.app.vision.archive

import com.khodroyar.app.vision.CellBox
import com.khodroyar.app.vision.ReportCell
import com.khodroyar.app.vision.ReportField
import com.khodroyar.app.vision.ReportRead
import com.khodroyar.app.vision.ReportRowRead
import com.khodroyar.app.vision.ReportTotals
import org.json.JSONArray
import org.json.JSONObject

/**
 * 8.0.0: lossless JSON of a [ReportRead] for the scan archive — every cell with its raw answer, final value,
 * confidence, box, review / edit / check flags, the printed totals and the run details — so an archived scan
 * reopens exactly as it was left, without reading the page again. (The glyph signatures of the reading memory are
 * not part of it; they live in the memory store.)
 */
object ReportReadCodec {
    const val VERSION = 1

    fun toJson(r: ReportRead): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("headers", JSONArray(r.headers))
        .put("fields", JSONArray(r.fields.map { it.name }))
        .put("ruled", r.ruled)
        .put("template", r.templateNote)
        .put("model", r.modelVersion)
        .put("runtime", r.runtimeVersion)
        .put("elapsedMs", r.elapsedMs)
        .put("totals", JSONArray().apply { r.totals.forEach { put(JSONObject().put("column", it.column).put("printed", it.printed)) } })
        .put("rows", JSONArray().apply {
            r.rows.forEach { row ->
                put(JSONObject().put("index", row.index).put("issue", row.issue).put("confirmed", row.confirmed)
                    .apply { row.box?.let { put("box", box(it)) } }
                    .put("cells", JSONArray().apply {
                        row.cells.forEach { c ->
                            put(JSONObject().put("field", c.field.name).put("header", c.header).put("raw", c.raw).put("value", c.value)
                                .put("confidence", c.confidence.toDouble()).put("readable", c.readable).put("needsReview", c.needsReview)
                                .put("issue", c.issue).put("edited", c.edited).put("checked", c.checked)
                                .apply { c.box?.let { put("box", box(it)) } })
                        }
                    }))
            }
        })

    fun fromJson(o: JSONObject): ReportRead {
        require(o.optInt("version", 0) in 1..VERSION) { "قالب دادهٔ اسکن پشتیبانی نمی‌شود." }
        val headers = strings(o.optJSONArray("headers"))
        val fields = strings(o.optJSONArray("fields")).map { field(it) }
        val totals = o.optJSONArray("totals")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
            .map { ReportTotals.Column(it.optInt("column"), it.optString("printed")) } }.orEmpty()
        val rowsJson = o.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until rowsJson.length()).mapNotNull { rowsJson.optJSONObject(it) }.map { r ->
            val cellsJson = r.optJSONArray("cells") ?: JSONArray()
            ReportRowRead(
                index = r.optInt("index"),
                cells = (0 until cellsJson.length()).mapNotNull { cellsJson.optJSONObject(it) }.map { c ->
                    ReportCell(
                        field = field(c.optString("field")), header = c.optString("header"), raw = c.optString("raw"),
                        value = c.optString("value"), confidence = c.optDouble("confidence", 0.0).toFloat(),
                        readable = c.optBoolean("readable", true), box = box(c.optJSONArray("box")),
                        needsReview = c.optBoolean("needsReview"), issue = c.optString("issue"),
                        edited = c.optBoolean("edited"), checked = c.optBoolean("checked"),
                    )
                },
                box = box(r.optJSONArray("box")),
                issue = r.optString("issue"),
                confirmed = r.optBoolean("confirmed"),
            )
        }
        return ReportRead(
            headers = headers, fields = if (fields.size == headers.size) fields else headers.map { ReportField.fromHeader(it) },
            rows = rows, ruled = o.optBoolean("ruled"), templateNote = o.optString("template"),
            modelVersion = o.optString("model"), runtimeVersion = o.optString("runtime"), elapsedMs = o.optLong("elapsedMs"),
            totals = totals,
        )
    }

    /** The cells of each row in header order (the «فرم ساخته‌شده» of the scan). */
    fun table(r: ReportRead): List<List<String>> = r.rows.map { row ->
        r.headers.indices.map { i -> row.cells.getOrNull(i)?.takeIf { it.readable }?.value.orEmpty() }
    }

    private fun field(name: String): ReportField = ReportField.entries.firstOrNull { it.name == name } ?: ReportField.OTHER
    private fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).map { i -> it.optString(i) } }.orEmpty()
    private fun box(b: CellBox) = JSONArray().put(b.left.toDouble()).put(b.top.toDouble()).put(b.right.toDouble()).put(b.bottom.toDouble())
    private fun box(a: JSONArray?): CellBox? = a?.takeIf { it.length() == 4 }?.let {
        CellBox(it.optDouble(0, 0.0).toFloat(), it.optDouble(1, 0.0).toFloat(), it.optDouble(2, 0.0).toFloat(), it.optDouble(3, 0.0).toFloat())
    }
}
