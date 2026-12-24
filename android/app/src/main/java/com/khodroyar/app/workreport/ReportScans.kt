package com.khodroyar.app.workreport

import org.json.JSONObject
import java.io.File

/**
 * Which report pages were produced by the on-device document scanner, and the original
 * page each one replaced, so the user can always return to the untouched source.
 *
 * Kept beside the draft (not inside it) so the draft format (v5) and the database are
 * unchanged. Original files are never deleted by a scan; like every removed page they
 * stay until the user clears the report (see [ReportDocuments.prune]).
 */
class ReportScans(private val directory: File) {
    private val file = File(directory, "scans.json")
    private val fileName = Regex("[a-f0-9-]+\\.(pdf|img)")

    @Synchronized
    fun record(scannedFile: String, original: ReportPage) {
        require(fileName.matches(scannedFile) && fileName.matches(original.file))
        val all = read()
        // A re-scan of a scanned page still points at the first, untouched original.
        val root = all[original.file] ?: original
        all[scannedFile] = root
        if (all.size > MAX_ENTRIES) all.keys.take(all.size - MAX_ENTRIES).forEach { all.remove(it) }
        write(all)
    }

    @Synchronized
    fun originalOf(page: ReportPage): ReportPage? = read()[page.file]

    fun isScan(page: ReportPage): Boolean = originalOf(page) != null

    @Synchronized
    fun clear() { file.delete() }

    private fun read(): LinkedHashMap<String, ReportPage> {
        val out = LinkedHashMap<String, ReportPage>()
        if (!file.isFile || file.length() > 4_000_000) return out
        val json = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return out
        if (json.optInt("version") != 1) return out
        val scans = json.optJSONObject("scans") ?: return out
        for (key in scans.keys()) {
            val o = scans.optJSONObject(key) ?: continue
            val original = ReportPage(o.optString("id"), o.optString("file"), o.optString("name").take(100), o.optInt("pdf", -1), Math.floorMod(o.optInt("rotation", 0), 4))
            if (fileName.matches(key) && fileName.matches(original.file) && original.id.isNotBlank()) out[key] = original
        }
        return out
    }

    private fun write(all: Map<String, ReportPage>) {
        val scans = JSONObject()
        all.forEach { (key, p) ->
            scans.put(key, JSONObject().put("id", p.id).put("file", p.file).put("name", p.name).put("pdf", p.pdfPage).put("rotation", p.rotation))
        }
        val data = JSONObject().put("version", 1).put("scans", scans).toString()
        val tmp = File(directory, "scans.json.tmp")
        tmp.writeText(data)
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "ذخیرهٔ اطلاعات اسکن انجام نشد." }
        }
    }

    companion object { const val MAX_ENTRIES = 500 }
}
