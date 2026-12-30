package com.khodroyar.app.vision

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
 * Resumable, verified download of the [VisionModelManifest] files.
 *  - HTTP Range resume into `<name>.part`; a server that ignores Range restarts the file cleanly.
 *  - Network drops are retried with back-off; afterwards the `.part` stays for a later «ادامه».
 *  - Redirects are followed by hand and only to Hugging Face hosts ([VisionModelManifest.trustedHost]).
 *  - At the end the size and SHA-256 must match exactly; otherwise the partial file is deleted.
 *    Only then is the file renamed and recorded as verified. Nothing downloaded is ever executed.
 */
class VisionModelDownloader(
    private val store: VisionModelStore,
    private val source: RangeSource = PolicySource,
    private val retryDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000, 20_000, 30_000),
) {
    data class Progress(val fileName: String, val fileIndex: Int, val fileCount: Int, val doneBytes: Long, val totalBytes: Long, val verifying: Boolean = false)

    class IntegrityException(message: String) : IOException(message)
    class UntrustedRedirectException(host: String) : IOException("redirect to $host")

    /** Minimal HTTP abstraction (tests use a fake). */
    interface RangeSource {
        class Response(val code: Int, val contentLength: Long, val location: String?, val body: InputStream?, val close: () -> Unit)
        fun open(url: String, fromByte: Long): Response
    }

    /** Real network: every connection goes through [NetworkPolicy.open] as [NetService.VISION_MODEL]. */
    object PolicySource : RangeSource {
        override fun open(url: String, fromByte: Long): RangeSource.Response {
            val c: HttpURLConnection = NetworkPolicy.open(url, explicit = NetService.VISION_MODEL)
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "KhodroYar-VisionModel")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (fromByte > 0) c.setRequestProperty("Range", "bytes=$fromByte-")
            val code = try { c.responseCode } catch (e: IOException) { NetworkPolicy.finish(c, null, e); throw e }
            val body = if (code in 200..299) c.inputStream else null
            return RangeSource.Response(code, c.contentLengthLong, c.getHeaderField("Location"), body) {
                runCatching { body?.close() }
                NetworkPolicy.finish(c, code, null)
                c.disconnect()
            }
        }
    }

    /** Downloads every missing file in order. [onProgress] is called often; it must be cheap. */
    suspend fun downloadAll(onProgress: (Progress) -> Unit) {
        store.dir.mkdirs()
        store.pruneOldVersions()
        val files = VisionModelManifest.files
        files.forEachIndexed { index, f ->
            if (store.isReady(f)) return@forEachIndexed
            download(f, index, files.size, onProgress)
        }
    }

    private suspend fun download(f: VisionModelManifest.ModelFile, index: Int, count: Int, onProgress: (Progress) -> Unit) {
        val part = store.part(f)
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                if (part.length() < f.bytes) fetch(f, part) { done -> onProgress(Progress(f.name, index, count, done, f.bytes)) }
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
        onProgress(Progress(f.name, index, count, f.bytes, f.bytes, verifying = true))
        verifyAndCommit(f, part)
    }

    /** Appends to [part] from its current length until [f] is complete. */
    private suspend fun fetch(f: VisionModelManifest.ModelFile, part: File, onBytes: (Long) -> Unit) {
        var url = f.url
        var from = part.length()
        repeat(6) {
            val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            if (!VisionModelManifest.trustedHost(host) || !url.startsWith("https://")) throw UntrustedRedirectException(host)
            val response = source.open(url, from)
            try {
                when (response.code) {
                    301, 302, 303, 307, 308 -> {
                        val next = response.location ?: throw IOException("redirect without location")
                        url = URI(url).resolve(next).toString()
                        return@repeat
                    }
                    416 -> {
                        // Range not satisfiable: the part is already complete (or broken — the hash decides).
                        if (part.length() >= f.bytes) return
                        part.delete(); from = 0
                        throw IOException("range rejected; restarting")
                    }
                    200, 206 -> {
                        val append = response.code == 206 && from > 0
                        if (!append) { from = 0 }
                        val expected = if (response.contentLength >= 0) from + response.contentLength else -1
                        if (expected > f.bytes) throw IntegrityException("unexpected size $expected")
                        copy(requireNotNull(response.body), part, append, from, f.bytes, onBytes)
                        if (part.length() < f.bytes) throw IOException("connection ended early")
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
        val buffer = ByteArray(256 * 1024)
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
                if (done - lastReport >= 1_048_576 || done == limit) { onBytes(done); lastReport = done }
            }
            out.fd.sync()
        }
    }

    private suspend fun verifyAndCommit(f: VisionModelManifest.ModelFile, part: File) {
        if (part.length() != f.bytes) { part.delete(); throw IntegrityException("size mismatch") }
        val hash = sha256(part)
        if (!hash.equals(f.sha256, ignoreCase = true)) {
            part.delete()
            throw IntegrityException("sha256 mismatch")
        }
        val target = store.file(f)
        target.delete()
        if (!part.renameTo(target)) throw IOException("rename failed")
        store.markVerified(f)
    }

    companion object {
        suspend fun sha256(file: File): String {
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
    }
}
