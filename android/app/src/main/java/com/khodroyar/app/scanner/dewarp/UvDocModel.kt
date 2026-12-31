package com.khodroyar.app.scanner.dewarp

import android.content.Context
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkBlockedException
import com.khodroyar.app.core.net.NetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * 7.1.0 «صاف‌کن هوشمند»: the one UVDoc weight file — where it comes from, where it lives, and its verified download.
 *
 *  - Source: this app's own GitHub release `uvdoc-model-v1` (rebuilt reproducibly from the official MIT checkpoint by
 *    tools/uvdoc/export_uvdoc.py and the «UVDoc model asset» workflow). Reached only through [NetworkPolicy.open] as
 *    [NetService.UVDOC_MODEL], only after the user presses the download button.
 *  - Redirects are followed by hand and only to GitHub's own hosts ([trustedHost]); HTTPS only.
 *  - `.part` + HTTP Range resume, a few retries with back-off; at the end size and SHA-256 must match exactly or the
 *    partial file is deleted. Weights only — nothing downloaded is ever executed.
 *  - Stored in the app's private files (no backup); «حذف» removes it.
 */
object UvDocModel {
    const val FILE_NAME = "uvdoc-fp16-v1.kyuv"
    const val URL = "https://github.com/hasanrezaie044-cloud/KhodroYar/releases/download/uvdoc-model-v1/$FILE_NAME"
    const val BYTES = 15_793_361L
    const val SHA256 = "b5bbb21c3c670a84f29c3e0f94bd62fb86eb267455dab5baec12c972d983af10"
    /** UVDoc (Verhoeven, Magne, Sorkine-Hornung, SIGGRAPH Asia 2023): code and weights under the MIT License. */
    const val LICENSE = "MIT"
    /** Shown on the download button. */
    const val SIZE_FA = "۱۶ مگابایت"

    private val TRUSTED_HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")

    fun trustedHost(host: String?): Boolean = host != null && host.lowercase() in TRUSTED_HOSTS

    fun dir(context: Context): File = File(context.filesDir, "models/uvdoc")
    fun file(context: Context): File = File(dir(context), FILE_NAME)
    private fun part(context: Context): File = File(dir(context), "$FILE_NAME.part")
    private fun marker(context: Context): File = File(dir(context), "$FILE_NAME.verified")

    /** Downloaded and verified (the marker is written only after the SHA-256 matched; size re-checked cheaply). */
    fun installed(context: Context): Boolean {
        val f = file(context)
        return f.isFile && f.length() == BYTES && marker(context).isFile
    }

    fun delete(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
        synchronized(this) { cached?.close(); cached = null }
    }

    // ------------------------------------------------------------------ loaded engine (kept while the app runs)

    @Volatile private var cached: UvDocEngine? = null

    /** The loaded engine, or null when the model is not installed or cannot be loaded here. */
    fun engine(context: Context): UvDocEngine? {
        if (!installed(context)) return null
        cached?.let { return it }
        return synchronized(this) {
            cached ?: runCatching { UvDocEngine.open(file(context)) }.getOrNull().also { cached = it }
        }
    }

    // ------------------------------------------------------------------ download

    class IntegrityException(message: String) : IOException(message)
    class UntrustedRedirectException(host: String) : IOException("redirect to $host")

    /** Minimal HTTP seam (JVM tests use a fake). */
    interface Source {
        class Response(val code: Int, val contentLength: Long, val location: String?, val body: InputStream?, val close: () -> Unit)
        fun open(url: String, fromByte: Long): Response
    }

    object PolicySource : Source {
        override fun open(url: String, fromByte: Long): Source.Response {
            val c: HttpURLConnection = NetworkPolicy.open(url, explicit = NetService.UVDOC_MODEL)
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "KhodroYar-UvDocModel")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (fromByte > 0) c.setRequestProperty("Range", "bytes=$fromByte-")
            val code = try { c.responseCode } catch (e: IOException) { NetworkPolicy.finish(c, null, e); throw e }
            val body = if (code in 200..299) c.inputStream else null
            return Source.Response(code, c.contentLengthLong, c.getHeaderField("Location"), body) {
                runCatching { body?.close() }
                NetworkPolicy.finish(c, code, null)
                c.disconnect()
            }
        }
    }

    /** Downloads (or resumes) the model into [context]'s files. [onProgress] gets (done, total) bytes. */
    suspend fun download(context: Context, onProgress: (Long, Long) -> Unit, source: Source = PolicySource,
        retryDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000)) {
        downloadTo(dir(context), onProgress, source, retryDelaysMs)
    }

    /** [download] into an explicit directory (JVM-testable). */
    suspend fun downloadTo(dir: File, onProgress: (Long, Long) -> Unit, source: Source = PolicySource,
        retryDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000), url: String = URL, bytes: Long = BYTES, sha256: String = SHA256) {
        dir.mkdirs()
        val target = File(dir, FILE_NAME)
        val part = File(dir, "$FILE_NAME.part")
        val mark = File(dir, "$FILE_NAME.verified")
        if (target.isFile && target.length() == bytes && mark.isFile) return
        mark.delete()
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                if (part.length() < bytes) fetch(url, part, bytes, source) { onProgress(it, bytes) }
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: IntegrityException) {
                throw e
            } catch (e: UntrustedRedirectException) {
                throw e
            } catch (e: NetworkBlockedException) {
                throw e // the user's network settings decide; never retry around them
            } catch (e: IOException) {
                if (attempt >= retryDelaysMs.size) throw e
                delay(retryDelaysMs[attempt++])
            }
        }
        if (part.length() != bytes) { part.delete(); throw IntegrityException("size mismatch") }
        val hash = sha256(part)
        if (!hash.equals(sha256, ignoreCase = true)) { part.delete(); throw IntegrityException("sha256 mismatch") }
        target.delete()
        if (!part.renameTo(target)) throw IOException("rename failed")
        mark.writeText(sha256)
        onProgress(bytes, bytes)
    }

    private suspend fun fetch(start: String, part: File, bytes: Long, source: Source, onBytes: (Long) -> Unit) {
        var url = start
        var from = part.length()
        repeat(6) {
            val host = runCatching { URI(url).host }.getOrNull()
            if (!trustedHost(host) || !url.startsWith("https://")) throw UntrustedRedirectException(host.orEmpty())
            val response = source.open(url, from)
            try {
                when (response.code) {
                    301, 302, 303, 307, 308 -> {
                        val next = response.location ?: throw IOException("redirect without location")
                        url = URI(url).resolve(next).toString()
                        return@repeat
                    }
                    416 -> {
                        if (part.length() >= bytes) return
                        part.delete(); from = 0
                        throw IOException("range rejected; restarting")
                    }
                    200, 206 -> {
                        val append = response.code == 206 && from > 0
                        if (!append) from = 0
                        val expected = if (response.contentLength >= 0) from + response.contentLength else -1
                        if (expected > bytes) throw IntegrityException("unexpected size $expected")
                        copy(requireNotNull(response.body), part, append, from, bytes, onBytes)
                        if (part.length() < bytes) throw IOException("connection ended early")
                        return
                    }
                    else -> throw IOException("http ${response.code}")
                }
            } finally {
                response.close()
            }
        }
        throw IOException("too many redirects")
    }

    private suspend fun copy(input: InputStream, part: File, append: Boolean, start: Long, limit: Long, onBytes: (Long) -> Unit) {
        val buffer = ByteArray(128 * 1024)
        var done = start
        var lastReport = 0L
        FileOutputStream(part, append).use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                if (done + n > limit) throw IntegrityException("file larger than expected")
                out.write(buffer, 0, n)
                done += n
                if (done - lastReport >= 262_144 || done == limit) { onBytes(done); lastReport = done }
            }
            out.fd.sync()
        }
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1024 * 1024)
        file.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Persian reason for a failed download. */
    fun describe(e: Throwable): String = when (e) {
        is NetworkBlockedException -> e.reason.messageFa
        is IntegrityException -> "فایل دریافتی سالم نبود و پاک شد؛ دوباره امتحان کنید."
        is UntrustedRedirectException -> "مقصد دانلود مجاز نبود؛ دانلود متوقف شد."
        is java.net.UnknownHostException -> "به اینترنت وصل نیست یا نشانی پیدا نشد."
        is java.net.SocketTimeoutException -> "اتصال خیلی کند بود؛ دوباره امتحان کنید (ادامه از همان‌جا)."
        is IOException -> "دانلود قطع شد (${e.message ?: "خطای شبکه"})؛ دوباره بزنید تا از همان‌جا ادامه دهد."
        else -> "دانلود انجام نشد (${e.javaClass.simpleName})."
    }
}
