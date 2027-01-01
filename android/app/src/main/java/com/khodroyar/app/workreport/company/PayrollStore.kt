package com.khodroyar.app.workreport.company

import org.json.JSONObject
import java.io.File

/**
 * 8.0.0: the payroll lines the user entered per month, in private app storage
 * (`files/company-report/payroll.json`, written atomically). Part of the full backup («companyPayroll»).
 */
class PayrollStore(private val file: File) {
    companion object {
        const val BACKUP_KEY = "companyPayroll"
        fun forApp(filesDir: File) = PayrollStore(File(filesDir, "company-report/payroll.json"))

        fun toJson(sheets: Collection<PayrollSheet>): JSONObject {
            val root = JSONObject().put("version", 1)
            val months = JSONObject()
            sheets.filter { !it.isEmpty }.forEach { sheet ->
                val o = JSONObject()
                sheet.entries.forEach { (f, e) ->
                    o.put(f.key, JSONObject().put("amount", e.amount).put("source", e.source.key).apply { if (e.detail.isNotBlank()) put("detail", e.detail) })
                }
                months.put(sheet.month, o)
            }
            return root.put("months", months)
        }

        fun fromJson(root: JSONObject?): Map<String, PayrollSheet> {
            val months = root?.optJSONObject("months") ?: return emptyMap()
            val out = linkedMapOf<String, PayrollSheet>()
            months.keys().forEach { month ->
                if (!Regex("\\d{4}/\\d{2}").matches(month)) return@forEach
                val o = months.optJSONObject(month) ?: return@forEach
                val entries = linkedMapOf<PayrollField, PayrollEntry>()
                o.keys().forEach { k ->
                    val f = PayrollField.fromKey(k)?.takeIf { it.editable } ?: return@forEach
                    val e = o.optJSONObject(k) ?: return@forEach
                    if (!e.has("amount")) return@forEach
                    entries[f] = PayrollEntry(e.optLong("amount"), PayrollSource.fromKey(e.optString("source")), e.optString("detail"))
                }
                out[month] = PayrollSheet(month, entries)
            }
            return out
        }
    }

    @Synchronized fun all(): Map<String, PayrollSheet> =
        runCatching { if (file.exists()) fromJson(JSONObject(file.readText())) else emptyMap() }.getOrDefault(emptyMap())

    fun load(month: String): PayrollSheet = all()[month] ?: PayrollSheet(month)

    @Synchronized fun save(sheet: PayrollSheet) {
        val next = all().toMutableMap().apply { if (sheet.isEmpty) remove(sheet.month) else put(sheet.month, sheet) }
        replaceAll(next.values)
    }

    @Synchronized fun replaceAll(sheets: Collection<PayrollSheet>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(toJson(sheets).toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
