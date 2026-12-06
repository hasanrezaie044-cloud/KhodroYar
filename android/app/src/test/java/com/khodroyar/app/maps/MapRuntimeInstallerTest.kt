package com.khodroyar.app.maps

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** Round 9 (option هـ): the optional map kit is used only when every pinned size and SHA-256 matches. */
class MapRuntimeInstallerTest {
    private val root: File = Files.createTempDirectory("map-runtime").toFile()
    private val js = "console.log('kit');".toByteArray()
    private val css = ".maplibregl-map{}".toByteArray()
    private val files = listOf(
        RuntimeFile("kit.js", "https://static.neshan.org/sdk/maplibre/t/kit.js", js.size.toLong(), MapRuntimeInstaller.sha256(js)),
        RuntimeFile("kit.css", "https://static.neshan.org/sdk/maplibre/t/kit.css", css.size.toLong(), MapRuntimeInstaller.sha256(css)),
    )
    private fun installer(version: String = "t") = MapRuntimeInstaller(root, files, version)
    private fun source(bodies: Map<String, ByteArray>, status: Int = 200) = RuntimeSource { url ->
        val name = url.substringAfterLast('/')
        RuntimeResponse(status, bodies[name]?.let { ByteArrayInputStream(it) })
    }
    private val good get() = mapOf("kit.js" to js, "kit.css" to css)

    @After fun cleanup() { root.deleteRecursively() }

    @Test fun pinnedSpecMatchesTheVerifiedNeshanSdk() {
        assertEquals("6.16.0", MapRuntimeSpec.VERSION)
        assertEquals(listOf(1_638_507L, 71_351L), MapRuntimeSpec.FILES.map { it.bytes })
        assertTrue(MapRuntimeSpec.FILES.all { it.url.startsWith("https://static.neshan.org/sdk/maplibre/6.16.0/") && it.sha256.matches(Regex("[0-9a-f]{64}")) })
        assertTrue(MapRuntimeSpec.FILES.all { it.bytes < MapRuntimeSpec.MAX_FILE_BYTES })
    }

    @Test fun matchingFilesAreInstalledAtomicallyAndVerifiedOnEveryRead() = runBlocking {
        val progress = mutableListOf<Long>()
        assertEquals(InstallResult.INSTALLED, installer().install(source(good)) { done, _ -> progress += done })
        val i = installer()
        assertTrue(i.installed()); assertTrue(i.verifyAll())
        assertArrayEquals(js, i.verifiedBytes("kit.js"))
        assertEquals((js.size + css.size).toLong(), progress.last())
        assertFalse("staging directory is gone", File(root, "tmp").exists())
        assertEquals((js.size + css.size).toLong(), i.usedBytes())
        assertNotNull(i.installedAt())
        assertNull("unknown names are never served", i.verifiedBytes("other.js"))
    }

    @Test fun aHashMismatchKeepsNothing() = runBlocking {
        val tampered = good + ("kit.css" to ".maplibregl-map{x}".toByteArray().copyOf(css.size))
        assertEquals(InstallResult.HASH_MISMATCH, installer().install(source(tampered)))
        assertFalse(installer().installed())
        assertFalse(File(root, "tmp").exists())
    }

    @Test fun anOversizedOrHttpErrorBodyIsRejected() = runBlocking {
        assertEquals(InstallResult.TOO_LARGE, installer().install(source(good + ("kit.js" to (js + js)))))
        assertFalse(installer().installed())
        assertEquals(InstallResult.HTTP_ERROR, installer().install(source(good, status = 404)))
        assertEquals(InstallResult.HTTP_ERROR, installer().install(source(mapOf("kit.js" to js))))
        assertFalse(installer().installed())
    }

    @Test fun cancellationDeletesTheStagingCopyAndNeverDamagesAnInstalledKit() = runBlocking {
        assertEquals(InstallResult.INSTALLED, installer().install(source(good)))
        val cancelling = RuntimeSource { throw CancellationException("user cancelled") }
        try { installer().install(cancelling); fail("expected cancellation") } catch (e: CancellationException) { }
        assertFalse(File(root, "tmp").exists())
        assertTrue("the earlier verified copy is still usable", installer().verifyAll())
    }

    @Test fun aFileChangedOnDiskIsNeverServedAndRemovesTheCopy() = runBlocking {
        assertEquals(InstallResult.INSTALLED, installer().install(source(good)))
        val onDisk = File(installer().dir, "kit.js")
        onDisk.writeBytes(js.copyOf().also { it[0] = 'C'.code.toByte() })
        assertNull(installer().verifiedBytes("kit.js"))
        assertFalse(installer().installed())
    }

    @Test fun aNewVersionReplacesTheOldOneAndRemoveDeletesEverything() = runBlocking {
        assertEquals(InstallResult.INSTALLED, installer("old").install(source(good)))
        assertEquals(InstallResult.INSTALLED, installer("new").install(source(good)))
        assertEquals(listOf("new"), root.listFiles()!!.map { it.name })
        assertTrue(installer("new").remove())
        assertTrue(root.listFiles()!!.isEmpty())
    }
}
