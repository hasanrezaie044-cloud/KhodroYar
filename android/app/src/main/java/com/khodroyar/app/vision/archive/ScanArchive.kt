package com.khodroyar.app.vision.archive

import com.khodroyar.app.vision.ReportRead
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 8.0.0 «بایگانی اسکن‌ها»: every page read by «گزارش‌خوان هوشمند آفلاین» is kept in private app storage
 * (`files/scan-archive/<id>/`) with
 *  - the photo exactly as captured / picked ([ScanFile.Role.ORIGINAL], bytes untouched, SHA-256 recorded),
 *  - the page that was read, when the document scanner produced one ([ScanFile.Role.PAGE]),
 *  - the prepared page the cells were located on ([ScanFile.Role.PREPARED]),
 *  - all extracted data (`read.json`, [ReportReadCodec]) — updated when the user corrects and confirms it,
 *  - the scan / processing details and the links to the services registered from it (`meta.json`, [ScanRecord]).
 * Files are written atomically; the archive survives restarts and is part of the full backup ([ScanArchiveBackup]).
 */
class ScanArchive(val root: File) {
    companion object {
        const val MAX_SCANS = 300
        private val shared = HashMap<String, ScanArchive>()
        /** One instance per folder in the process, so every writer shares the same lock. */
        fun shared(root: File): ScanArchive = synchronized(shared) { shared.getOrPut(root.absolutePath) { ScanArchive(root) } }
        private val ID = Regex("[a-z0-9-]{6,64}")
        private const val META = "meta.json"
        private const val READ = "read.json"

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input -> val buf = ByteArray(64 * 1024); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        fun extensionFor(bytes: ByteArray): String = when {
            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
            bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
            bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "%PDF" -> "pdf"
            else -> "img"
        }
        fun mimeFor(name: String): String = when (name.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "pdf" -> "application/pdf"; else -> "application/octet-stream"
        }
    }

    init { root.mkdirs() }

    private fun dir(id: String): File { require(ID.matches(id)) { "شناسهٔ اسکن معتبر نیست." }; return File(root, id) }

    /** Newest first. Broken folders (no readable meta) are skipped, never deleted. */
    @Synchronized fun list(): List<ScanRecord> =
        (root.listFiles()?.filter { it.isDirectory && ID.matches(it.name) } ?: emptyList())
            .mapNotNull { d -> runCatching { ScanRecord.fromJson(JSONObject(File(d, META).readText())) }.getOrNull()?.takeIf { it.id == d.name } }
            .sortedWith(compareByDescending<ScanRecord> { it.createdAt }.thenByDescending { it.id })

    @Synchronized fun get(id: String): ScanRecord? = runCatching { ScanRecord.fromJson(JSONObject(File(dir(id), META).readText())) }.getOrNull()

    @Synchronized fun read(id: String): ReportRead? = runCatching { ReportReadCodec.fromJson(JSONObject(File(dir(id), READ).readText())) }.getOrNull()

    fun file(id: String, role: ScanFile.Role): File? {
        val rec = get(id) ?: return null
        val f = rec.files.firstOrNull { it.role == role } ?: return null
        return File(dir(id), f.name).takeIf { it.isFile }
    }

    /** Stores a new scan. [files] are copied in (the caller's temporary files may disappear afterwards). */
    @Synchronized fun create(record: ScanRecord, read: ReportRead, files: Map<ScanFile.Role, File>): ScanRecord {
        val d = dir(record.id)
        require(!d.exists()) { "این اسکن قبلاً بایگانی شده است." }
        val tmp = File(root, ".${record.id}.tmp").apply { deleteRecursively(); mkdirs() }
        try {
            val stored = files.mapNotNull { (role, src) ->
                if (!src.isFile || src.length() <= 0L) return@mapNotNull null
                val head = src.inputStream().use { i -> ByteArray(16).also { b -> i.read(b) } }
                val name = role.fileName(extensionFor(head))
                val target = File(tmp, name)
                src.copyTo(target, overwrite = true)
                ScanFile(role, name, target.length(), sha256(target))
            }
            val rec = record.copy(files = stored)
            File(tmp, READ).writeText(ReportReadCodec.toJson(read).toString())
            File(tmp, META).writeText(rec.toJson().toString())
            check(tmp.renameTo(d)) { "ذخیرهٔ اسکن در بایگانی انجام نشد." }
            prune()
            return rec
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Stores the corrected / confirmed table and its counts in place of the first reading. */
    @Synchronized fun updateRead(id: String, read: ReportRead, status: ScanRecord.Status): ScanRecord? {
        val rec = get(id) ?: return null
        writeAtomic(File(dir(id), READ), ReportReadCodec.toJson(read).toString())
        val next = rec.withRead(read).copy(status = if (rec.status == ScanRecord.Status.CONFIRMED) rec.status else status,
            confirmedAt = if (status == ScanRecord.Status.CONFIRMED && rec.confirmedAt == 0L) System.currentTimeMillis() else rec.confirmedAt)
        writeAtomic(File(dir(id), META), next.toJson().toString())
        return next
    }

    /** Links registered services (and the sheet rows they came from) to the scan. */
    @Synchronized fun linkServices(id: String, links: List<ScanRecord.ServiceLink>): ScanRecord? {
        val rec = get(id) ?: return null
        val next = rec.copy(services = (rec.services + links).distinctBy { it.serviceId })
        writeAtomic(File(dir(id), META), next.toJson().toString())
        return next
    }

    @Synchronized fun unlinkServices(id: String, serviceIds: Collection<String>): ScanRecord? {
        val rec = get(id) ?: return null
        val next = rec.copy(services = rec.services.filter { it.serviceId !in serviceIds })
        writeAtomic(File(dir(id), META), next.toJson().toString())
        return next
    }

    @Synchronized fun rename(id: String, title: String): ScanRecord? {
        val rec = get(id) ?: return null
        val next = rec.copy(title = title.trim().take(80))
        writeAtomic(File(dir(id), META), next.toJson().toString())
        return next
    }

    @Synchronized fun delete(id: String): Boolean = dir(id).let { it.exists() && it.deleteRecursively() }

    @Synchronized fun clear() { root.listFiles()?.forEach { it.deleteRecursively() } }

    /** Restores one scan from a backup (replacing a scan with the same id). */
    @Synchronized fun put(record: ScanRecord, readJson: JSONObject, files: Map<String, ByteArray>) {
        val d = dir(record.id)
        val tmp = File(root, ".${record.id}.tmp").apply { deleteRecursively(); mkdirs() }
        try {
            val kept = record.files.filter { f -> files[f.name]?.let { sha256(it) == f.sha256 } == true }
            kept.forEach { f -> File(tmp, f.name).writeBytes(files.getValue(f.name)) }
            File(tmp, READ).writeText(readJson.toString())
            File(tmp, META).writeText(record.copy(files = kept).toJson().toString())
            d.deleteRecursively()
            check(tmp.renameTo(d)) { "بازگردانی اسکن انجام نشد." }
        } finally { tmp.deleteRecursively() }
    }

    internal fun readJson(id: String): JSONObject? = runCatching { JSONObject(File(dir(id), READ).readText()) }.getOrNull()
    internal fun bytes(id: String, f: ScanFile): ByteArray? = File(dir(id), f.name).takeIf { it.isFile }?.readBytes()

    private fun prune() {
        val all = list()
        if (all.size > MAX_SCANS) all.drop(MAX_SCANS).forEach { delete(it.id) }
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) { target.delete(); check(tmp.renameTo(target)) { "ذخیرهٔ بایگانی اسکن انجام نشد." } }
    }
}

data class ScanFile(val role: Role, val name: String, val size: Long, val sha256: String) {
    enum class Role(val key: String, val label: String) {
        ORIGINAL("original", "تصویر اصلی (همان‌طور که گرفته شد)"),
        PAGE("page", "برگهٔ اسکن‌شده"),
        PREPARED("prepared", "صفحهٔ آماده‌شده برای خواندن");
        fun fileName(ext: String) = "$key.$ext"
        companion object { fun fromKey(k: String) = entries.firstOrNull { it.key == k } }
    }
    fun toJson(): JSONObject = JSONObject().put("role", role.key).put("name", name).put("size", size).put("sha256", sha256)
    companion object {
        private val NAME = Regex("(original|page|prepared)\\.(jpg|png|webp|pdf|img)")
        fun fromJson(o: JSONObject): ScanFile? {
            val role = Role.fromKey(o.optString("role")) ?: return null
            val name = o.optString("name").takeIf { NAME.matches(it) } ?: return null
            return ScanFile(role, name, o.optLong("size"), o.optString("sha256"))
        }
    }
}

/** Scan and processing details of one archived page. */
data class ScanRecord(
    val id: String,
    val createdAt: Long,
    /** Jalali date and «HH:mm» of the scan (device time). */
    val date: String,
    val time: String,
    val title: String = "",
    val status: Status = Status.READ,
    val confirmedAt: Long = 0L,
    val source: String = "",
    val mode: String = "",
    val quarterTurns: Int = 0,
    val elapsedMs: Long = 0,
    val model: String = "",
    val runtime: String = "",
    val modelCalls: Int = 0,
    val modelLoaded: Boolean = false,
    val ruled: Boolean = false,
    val template: String = "",
    val rows: Int = 0,
    val columns: Int = 0,
    val uncertain: Int = 0,
    val edited: Int = 0,
    val gridRows: Int = 0,
    val gridColumns: Int = 0,
    val firstDate: String = "",
    val lastDate: String = "",
    val headers: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val files: List<ScanFile> = emptyList(),
    val services: List<ServiceLink> = emptyList(),
) {
    enum class Status(val key: String, val label: String) {
        READ("read", "خوانده‌شده"), CONFIRMED("confirmed", "تأییدشده");
        companion object { fun fromKey(k: String) = entries.firstOrNull { it.key == k } ?: READ }
    }
    data class ServiceLink(val serviceId: String, val row: Int, val date: String)

    /** «1405/05» — the month of the sheet (from its first date), empty when no row has a date. */
    val month: String get() = firstDate.takeIf { it.length >= 7 }?.substring(0, 7).orEmpty()

    fun withRead(read: ReportRead): ScanRecord {
        val dates = read.rows.mapNotNull { com.khodroyar.app.core.text.PersianInput.date(it.date) }.sorted()
        return copy(rows = read.rows.size, columns = read.headers.size, uncertain = read.uncertainCount,
            edited = read.rows.sumOf { r -> r.cells.count { it.edited } }, ruled = read.ruled, template = read.templateNote,
            elapsedMs = read.elapsedMs.takeIf { it > 0 } ?: elapsedMs, model = read.modelVersion, runtime = read.runtimeVersion,
            firstDate = dates.firstOrNull().orEmpty(), lastDate = dates.lastOrNull().orEmpty(), headers = read.headers)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("version", 1).put("id", id).put("createdAt", createdAt).put("date", date).put("time", time).put("title", title)
        .put("status", status.key).put("confirmedAt", confirmedAt).put("source", source).put("mode", mode)
        .put("quarterTurns", quarterTurns).put("elapsedMs", elapsedMs).put("model", model).put("runtime", runtime)
        .put("modelCalls", modelCalls).put("modelLoaded", modelLoaded).put("ruled", ruled).put("template", template)
        .put("rows", rows).put("columns", columns).put("uncertain", uncertain).put("edited", edited)
        .put("gridRows", gridRows).put("gridColumns", gridColumns).put("firstDate", firstDate).put("lastDate", lastDate)
        .put("headers", JSONArray(headers)).put("notes", JSONArray(notes))
        .put("files", JSONArray().apply { files.forEach { put(it.toJson()) } })
        .put("services", JSONArray().apply { services.forEach { put(JSONObject().put("id", it.serviceId).put("row", it.row).put("date", it.date)) } })

    companion object {
        fun fromJson(o: JSONObject): ScanRecord {
            fun strings(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            val files = o.optJSONArray("files")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(ScanFile::fromJson) } }.orEmpty()
            val services = o.optJSONArray("services")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .map { ServiceLink(it.optString("id"), it.optInt("row"), it.optString("date")) }.filter { it.serviceId.isNotBlank() } }.orEmpty()
            return ScanRecord(
                id = o.getString("id"), createdAt = o.optLong("createdAt"), date = o.optString("date"), time = o.optString("time"),
                title = o.optString("title"), status = Status.fromKey(o.optString("status")), confirmedAt = o.optLong("confirmedAt"),
                source = o.optString("source"), mode = o.optString("mode"), quarterTurns = o.optInt("quarterTurns"),
                elapsedMs = o.optLong("elapsedMs"), model = o.optString("model"), runtime = o.optString("runtime"),
                modelCalls = o.optInt("modelCalls"), modelLoaded = o.optBoolean("modelLoaded"), ruled = o.optBoolean("ruled"),
                template = o.optString("template"), rows = o.optInt("rows"), columns = o.optInt("columns"),
                uncertain = o.optInt("uncertain"), edited = o.optInt("edited"), gridRows = o.optInt("gridRows"),
                gridColumns = o.optInt("gridColumns"), firstDate = o.optString("firstDate"), lastDate = o.optString("lastDate"),
                headers = strings("headers"), notes = strings("notes"), files = files, services = services,
            )
        }
    }
}
