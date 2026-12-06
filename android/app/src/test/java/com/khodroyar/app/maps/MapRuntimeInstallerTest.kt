package com.khodroyar.app.maps

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** The optional free map's library is used only when every pinned size and SHA-256 matches (6.4.0: two mirrors). */
class MapRuntimeInstallerTest {
    private val root: File = Files.createTempDirectory("map-runtime").toFile()
    private val js = "console.log('kit');".toByteArray()
    private val css = ".maplibregl-map{}".toByteArray()
    private val files = listOf(
        RuntimeFile("kit.js", listOf("https://cdn.jsdelivr.net/npm/t/kit.js", "https://unpkg.com/t/kit.js"), js.size.toLong(), MapRuntimeInstaller.sha256(js)),
        RuntimeFile("kit.css", listOf("https://cdn.jsdelivr.net/npm/t/kit.css", "https://unpkg.com/t/kit.css"), css.size.toLong(), MapRuntimeInstaller.sha256(css)),
    )
    private fun installer(version: String = "t") = MapRuntimeInstaller(root, files, version)
    private fun source(bodies: Map<String, ByteArray>, status: Int = 200) = RuntimeSource { url ->
        val name = url.substringAfterLast('/')
        RuntimeResponse(status, bodies[name]?.let { ByteArrayInputStream(it) })
    }
    private val good get() = mapOf("kit.js" to js, "kit.css" to css)

    @After fun cleanup() { root.deleteRecursively() }

    @Test fun pinnedSpecMatchesTheVerifiedNpmPackages() {
        assertEquals("maplibre-5.24.1", MapRuntimeSpec.VERSION)
        assertEquals(listOf(MapRuntimeSpec.JS, MapRuntimeSpec.CSS, MapRuntimeSpec.RTL), MapRuntimeSpec.FILES.map { it.name })
        assertEquals(listOf(1_058_059L, 70_024L, 147_947L), MapRuntimeSpec.FILES.map { it.bytes })
        assertEquals("a9c9e2aa36d4d5b63b131f27c1272f1a28883eeecc0eddd1e0dbfae4033bc7c9", MapRuntimeSpec.FILES[0].sha256)
        assertEquals("d1c69035295613baaf83fe23fd9266b0eaed7e5e472e9632b0b5438afc3f589e", MapRuntimeSpec.FILES[2].sha256)
        assertTrue(MapRuntimeSpec.FILES.all { f ->
            f.urls.size == 2 && f.urls[0].startsWith("https://cdn.jsdelivr.net/npm/") && f.urls[1].startsWith("https://unpkg.com/") &&
                f.urls.all { "@" in it && it.endsWith("/dist/${f.name}") } && f.sha256.matches(Regex("[0-9a-f]{64}"))
        })
        assertTrue(MapRuntimeSpec.FILES.all { it.bytes < MapRuntimeSpec.MAX_FILE_BYTES })
        assertEquals(1_276_030L, MapRuntimeSpec.TOTAL_BYTES)
    }

    @Test fun aFailingOrTamperedFirstMirrorFallsBackToTheSecond() = runBlocking {
        val seen = mutableListOf<String>()
        val src = RuntimeSource { url ->
            seen += url
            val name = url.substringAfterLast('/')
            when {
                url.contains("jsdelivr") && name == "kit.js" -> RuntimeResponse(503, null)
                url.contains("jsdelivr") -> RuntimeResponse(200, ByteArrayInputStream(".maplibregl-map{x}".toByteArray().copyOf(css.size)))
                else -> RuntimeResponse(200, ByteArrayInputStream(good.getValue(name)))
            }
        }
        val progress = mutableListOf<Long>()
        assertEquals(InstallResult.INSTALLED, installer().install(src) { done, _ -> progress += done })
        assertEquals(4, seen.size)
        assertTrue(installer().verifyAll())
        assertEquals("bytes of a rejected mirror are not counted", (js.size + css.size).toLong(), progress.last())
    }

    @Test fun aBlockedConnectionStopsAtOnceInsteadOfTryingTheMirror() = runBlocking {
        val seen = mutableListOf<String>()
        val src = RuntimeSource { url ->
            seen += url
            throw com.khodroyar.app.core.net.NetworkBlockedException(null, com.khodroyar.app.core.net.BlockReason.PRIVACY_MODE)
        }
        try { installer().install(src); fail("expected block") } catch (e: com.khodroyar.app.core.net.NetworkBlockedException) { }
        assertEquals(1, seen.size)
        assertFalse(File(root, "tmp").exists())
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
        File(root, "old-sdk").mkdirs(); File(root, "old-sdk/kit.js").writeText("x")
        assertEquals(1, installer("new").pruneOtherVersions())
        assertEquals(listOf("new"), root.listFiles()!!.map { it.name })
        assertTrue(installer("new").verifyAll())
        assertTrue(installer("new").remove())
        assertTrue(root.listFiles()!!.isEmpty())
    }
}
