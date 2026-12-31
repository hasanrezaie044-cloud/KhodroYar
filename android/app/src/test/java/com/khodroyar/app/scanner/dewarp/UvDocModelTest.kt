package com.khodroyar.app.scanner.dewarp

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** 7.1.0: the UVDoc model download — trusted hosts only, resume, exact size + SHA-256, nothing kept when wrong. */
class UvDocModelTest {
    private val payload = ByteArray(300_000) { (it * 31 + 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val start = "https://github.com/hasanrezaie044-cloud/KhodroYar/releases/download/uvdoc-model-v1/x.kyuv"
    private val cdn = "https://release-assets.githubusercontent.com/github-production-release-asset/1/abc?sig=1"

    private class Fake(val handler: (String, Long) -> UvDocModel.Source.Response) : UvDocModel.Source {
        val urls = ArrayList<String>()
        override fun open(url: String, fromByte: Long): UvDocModel.Source.Response { urls += url; return handler(url, fromByte) }
    }

    private fun ok(bytes: ByteArray, from: Long = 0) = UvDocModel.Source.Response(if (from > 0) 206 else 200,
        bytes.size - from, null, ByteArrayInputStream(bytes, from.toInt(), (bytes.size - from).toInt())) {}
    private fun redirect(to: String) = UvDocModel.Source.Response(302, -1, to, null) {}

    private fun dir(): File = Files.createTempDirectory("uvdoc").toFile()

    @Test fun `the pinned model is the release asset of this app's repository`() {
        assertTrue(UvDocModel.URL.startsWith("https://github.com/hasanrezaie044-cloud/KhodroYar/releases/download/uvdoc-model-v1/"))
        assertTrue(UvDocModel.URL.endsWith(UvDocModel.FILE_NAME))
        assertEquals(15_793_361L, UvDocModel.BYTES)
        assertEquals(64, UvDocModel.SHA256.length)
        assertEquals("MIT", UvDocModel.LICENSE)
        for (h in listOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")) assertTrue(h, UvDocModel.trustedHost(h))
        for (h in listOf("raw.githubusercontent.com", "github.com.evil.example", "evil.example", "huggingface.co", "", null)) assertFalse("$h", UvDocModel.trustedHost(h))
    }

    @Test fun `a redirect to GitHub's asset host is followed and the verified file is kept`() = runBlocking {
        val d = dir()
        val src = Fake { url, from -> if (url == start) redirect(cdn) else ok(payload, from) }
        var last = 0L
        UvDocModel.downloadTo(d, { done, _ -> last = done }, src, emptyList(), start, payload.size.toLong(), sha)
        assertEquals(listOf(start, cdn), src.urls)
        assertTrue(File(d, UvDocModel.FILE_NAME).readBytes().contentEquals(payload))
        assertTrue(File(d, UvDocModel.FILE_NAME + ".verified").isFile)
        assertFalse(File(d, UvDocModel.FILE_NAME + ".part").exists())
        assertEquals(payload.size.toLong(), last)
        // Already there: no network at all.
        val again = Fake { _, _ -> fail("no request expected"); throw IllegalStateException() }
        UvDocModel.downloadTo(d, { _, _ -> }, again, emptyList(), start, payload.size.toLong(), sha)
        assertTrue(again.urls.isEmpty())
    }

    @Test fun `an untrusted redirect stops the download`() = runBlocking {
        val d = dir()
        val src = Fake { _, _ -> redirect("https://evil.example/model") }
        try {
            UvDocModel.downloadTo(d, { _, _ -> }, src, emptyList(), start, payload.size.toLong(), sha)
            fail("must not follow")
        } catch (_: UvDocModel.UntrustedRedirectException) {
        }
        assertEquals(1, src.urls.size)
        assertFalse(File(d, UvDocModel.FILE_NAME).exists())
    }

    @Test fun `a wrong hash deletes the partial file`() = runBlocking {
        val d = dir()
        val bad = payload.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        try {
            UvDocModel.downloadTo(d, { _, _ -> }, Fake { _, from -> ok(bad, from) }, emptyList(), start, payload.size.toLong(), sha)
            fail("must reject")
        } catch (_: UvDocModel.IntegrityException) {
        }
        assertFalse(File(d, UvDocModel.FILE_NAME).exists())
        assertFalse(File(d, UvDocModel.FILE_NAME + ".part").exists())
    }

    @Test fun `an interrupted download resumes with a range request`() = runBlocking {
        val d = dir()
        File(d, UvDocModel.FILE_NAME + ".part").writeBytes(payload.copyOfRange(0, 100_000))
        var asked = -1L
        UvDocModel.downloadTo(d, { _, _ -> }, Fake { _, from -> asked = from; ok(payload, from) }, emptyList(), start, payload.size.toLong(), sha)
        assertEquals(100_000L, asked)
        assertTrue(File(d, UvDocModel.FILE_NAME).readBytes().contentEquals(payload))
    }
}
