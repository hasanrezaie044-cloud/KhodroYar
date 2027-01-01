package com.khodroyar.app.vision.archive

import org.json.JSONArray
import org.json.JSONObject

/**
 * 8.0.0: the scan archive inside the full JSON backup («scanArchive»). Every scan's details and extracted data are
 * always included; image files go in base64 with size + SHA-256, newest scans first, up to [MAX_TOTAL_BYTES]
 * (larger archives keep the data of every scan and report how many images were left out).
 */
object ScanArchiveBackup {
    const val KEY = "scanArchive"
    const val MAX_FILE_BYTES = 12L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 40L * 1024 * 1024

    data class Entry(val record: ScanRecord, val read: JSONObject, val files: Map<String, ByteArray>)
    data class Parsed(val entries: List<Entry>)

    fun export(archive: ScanArchive, encode: (ByteArray) -> String): JSONObject {
        var total = 0L
        var omitted = 0
        val scans = JSONArray()
        archive.list().forEach { rec ->
            val read = archive.readJson(rec.id) ?: return@forEach
            val files = JSONArray()
            rec.files.forEach { f ->
                val bytes = archive.bytes(rec.id, f)
                if (bytes == null || bytes.size > MAX_FILE_BYTES || total + bytes.size > MAX_TOTAL_BYTES) { omitted++; return@forEach }
                total += bytes.size
                files.put(f.toJson().put("data", encode(bytes)))
            }
            scans.put(JSONObject().put("meta", rec.toJson()).put("read", read).put("files", files))
        }
        return JSONObject().put("version", 1).put("scans", scans).put("omittedFiles", omitted)
    }

    /** Validates everything (sizes, hashes, names) before the restore touches the current archive. */
    fun parse(o: JSONObject, decode: (String) -> ByteArray): Parsed {
        require(o.optInt("version") == 1) { "نسخهٔ بایگانی اسکن در پشتیبان پشتیبانی نمی‌شود." }
        val scans = o.optJSONArray("scans") ?: JSONArray()
        require(scans.length() <= ScanArchive.MAX_SCANS) { "تعداد اسکن‌های پشتیبان بیش از حد مجاز است." }
        var total = 0L
        val entries = (0 until scans.length()).map { i ->
            val s = scans.getJSONObject(i)
            val rec = ScanRecord.fromJson(s.getJSONObject("meta"))
            val read = s.getJSONObject("read")
            ReportReadCodec.fromJson(read) // must decode
            val files = linkedMapOf<String, ByteArray>()
            val arr = s.optJSONArray("files") ?: JSONArray()
            (0 until arr.length()).forEach { j ->
                val fo = arr.getJSONObject(j)
                val f = ScanFile.fromJson(fo) ?: throw IllegalArgumentException("نام فایل اسکن در پشتیبان معتبر نیست.")
                val bytes = decode(fo.getString("data"))
                require(bytes.size.toLong() == f.size && bytes.size in 1..MAX_FILE_BYTES) { "اندازهٔ فایل اسکن «${f.name}» معتبر نیست." }
                require(ScanArchive.sha256(bytes) == f.sha256) { "فایل اسکن «${f.name}» خراب است." }
                total += bytes.size
                require(total <= MAX_TOTAL_BYTES) { "حجم تصاویر اسکن در پشتیبان بیش از حد مجاز است." }
                files[f.name] = bytes
            }
            Entry(rec, read, files)
        }
        return Parsed(entries)
    }

    /** Replaces the archive with the backup's scans. Returns how many scans were restored. */
    fun apply(archive: ScanArchive, parsed: Parsed): Int {
        archive.clear()
        parsed.entries.forEach { e -> archive.put(e.record, e.read, e.files) }
        return parsed.entries.size
    }
}
