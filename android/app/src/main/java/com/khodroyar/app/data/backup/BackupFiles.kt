package com.khodroyar.app.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.khodroyar.app.core.jalali.Jalali
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.UUID

/**
 * Real device file storage for backups — the native equivalent of the legacy
 * StorageAccessFramework path.
 *
 * Share alone is NOT a backup: [writeToUri] persists the JSON to a folder the user
 * picked through the system document picker (ACTION_CREATE_DOCUMENT), which needs no
 * storage permission and survives app uninstall. Share is kept as an extra route.
 */
object BackupFiles {

    const val MIME_JSON = "application/json"

    fun suggestedFileName(): String {
        val date = Jalali.todayString().replace("/", "-")
        val stamp = System.currentTimeMillis()
        return "car-backup-$date-$stamp.json"
    }

    /** A3: the manual plain backup in Documents/KhodroYar/Backups — one file per save, never pruned. */
    fun plainBackupName(nowMillis: Long = System.currentTimeMillis()): String {
        val date = Jalali.todayString().replace("/", "-")
        val time = java.text.SimpleDateFormat("HHmmss", java.util.Locale.US).format(java.util.Date(nowMillis))
        return "khodroyar-backup-$date-$time.json"
    }

    /** Writes [content] into the user-picked document. Returns false on any failure. */
    fun writeToUri(context: Context, uri: Uri, content: String): Boolean {
        if (content.isEmpty()) return false
        val ok = try {
            // Some document providers reject the non-default "wt" mode. The default
            // mode is the most interoperable SAF write mode; the newly-created document
            // is already empty, so truncation is unnecessary.
            val output = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("No output stream for SAF document")
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(content)
                writer.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
        if (!ok) runCatching { context.contentResolver.delete(uri, null, null) }
        return ok
    }

    /** Streams an already-created backup file to SAF without buffering another full copy in RAM. */
    fun writeToUri(context: Context, uri: Uri, source: File): Boolean {
        if (!source.isFile || source.length() <= 0L) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            return false
        }
        val ok = try {
            val output = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("No output stream for SAF document")
            var copied = 0L
            BufferedInputStream(FileInputStream(source)).use { input ->
                BufferedOutputStream(output).use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        copied += read
                    }
                    out.flush()
                }
            }
            copied == source.length()
        } catch (_: Exception) {
            false
        }
        if (!ok) runCatching { context.contentResolver.delete(uri, null, null) }
        return ok
    }

    /** Creates an atomic cache file so a large backup is not kept in Compose state or copied on UI. */
    fun writeExportFile(context: Context, content: String, fileName: String): File {
        require(content.isNotEmpty()) { "پشتیبان خالی ساخته نشد." }
        val directory = File(context.cacheDir, "backup-exports")
        check(directory.isDirectory || directory.mkdirs()) { "فضای موقت برای ساخت پشتیبان در دسترس نیست." }
        val target = File(directory, fileName)
        check(!target.exists()) { "نام فایل موقت پشتیبان تکراری است." }
        val temporary = File(directory, ".$fileName.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                OutputStreamWriter(stream, Charsets.UTF_8).buffered().use { writer ->
                    writer.write(content)
                    writer.flush()
                    stream.fd.sync()
                }
            }
            check(temporary.length() > 0L && temporary.renameTo(target)) {
                "ذخیرهٔ موقت پشتیبان کامل نشد. فضای خالی دستگاه را بررسی کنید."
            }
            return target
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    fun readFromUri(context: Context, uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
    } catch (e: Exception) {
        null
    }

    /** Atomic cache file for an encrypted backup before the user picks where it goes. */
    fun writeExportFile(context: Context, content: ByteArray, fileName: String): File {
        require(content.isNotEmpty()) { "پشتیبان خالی ساخته نشد." }
        val directory = File(context.cacheDir, "backup-exports")
        check(directory.isDirectory || directory.mkdirs()) { "فضای موقت برای ساخت پشتیبان در دسترس نیست." }
        val target = File(directory, fileName)
        check(!target.exists()) { "نام فایل موقت پشتیبان تکراری است." }
        val temporary = File(directory, ".$fileName.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { stream -> stream.write(content); stream.flush(); stream.fd.sync() }
            check(temporary.length() == content.size.toLong() && temporary.renameTo(target)) {
                "ذخیرهٔ موقت پشتیبان کامل نشد. فضای خالی دستگاه را بررسی کنید."
            }
            return target
        } catch (e: Exception) {
            temporary.delete()
            throw e
        }
    }

    /** Copies an encrypted backup into the FileProvider share folder (cache/exports only). */
    fun shareBackupFile(context: Context, source: File, chooserTitle: String) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val shared = File(dir, source.name)
        source.copyTo(shared, overwrite = true)
        shareFile(context, shared, EncryptedBackups.MIME, chooserTitle)
    }

    /**
     * Temp-file hygiene: share/export staging files (backups, reports, camera captures)
     * older than [maxAgeMs] are removed at app start. Nothing outside the two cache
     * staging folders is touched.
     */
    fun cleanStaleExports(context: Context, maxAgeMs: Long = 24 * 60 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        listOf(File(context.cacheDir, "exports"), File(context.cacheDir, "backup-exports")).forEach { dir ->
            dir.listFiles()?.filter { it.isFile && now - it.lastModified() > maxAgeMs }?.forEach { it.delete() }
        }
    }

    fun shareFile(context: Context, file: File, mime: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun mimeFor(file: File): String = when (file.extension.lowercase()) {
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pdf" -> "application/pdf"
        "json" -> MIME_JSON
        else -> "application/octet-stream"
    }
}
