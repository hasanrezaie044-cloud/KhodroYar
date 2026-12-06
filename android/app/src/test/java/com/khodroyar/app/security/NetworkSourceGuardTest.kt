package com.khodroyar.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Static guards for the 5.9.2 network/privacy rules, read from the real source tree. */
class NetworkSourceGuardTest {
    private val main: File = listOf("src/main", "app/src/main", "android/app/src/main").map(::File).first { it.isDirectory }
    private val kotlinFiles = main.resolve("java").walkTopDown().filter { it.extension == "kt" }.toList()

    @Test fun onlyTheNetworkGateOpensConnections() {
        val offenders = kotlinFiles.filter { it.name != "NetworkPolicy.kt" && Regex("""\.openConnection\s*\(|\bOkHttpClient\b|\bSocket\s*\(""").containsMatchIn(it.readText()) }
        assertEquals("Network access must go through NetworkPolicy.open", emptyList<String>(), offenders.map { it.name })
    }

    @Test fun noCleartextEndpointsInCode() {
        val offenders = kotlinFiles.filter { f ->
            Regex(""""http://(?!schemas\.openxmlformats\.org|www\.w3\.org|purl\.org|ns\.adobe\.com)""").containsMatchIn(f.readText())
        }
        assertEquals(emptyList<String>(), offenders.map { it.name })
    }

    @Test fun manifestAndXmlHardening() {
        val manifest = main.resolve("AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:allowBackup="false""""))
        assertTrue(manifest.contains("""android:usesCleartextTraffic="false""""))
        assertTrue(manifest.contains("@xml/network_security_config"))
        val nsc = main.resolve("res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("""cleartextTrafficPermitted="false""""))
        assertTrue(!nsc.contains("""src="user""""))
        val rules = main.resolve("res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = rules.substringAfter("<$section>").substringBefore("</$section>")
            for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
                assertTrue("$section must exclude $domain (credentials and PIN are Keystore-bound)", body.contains("""<exclude domain="$domain" />"""))
            }
        }
        val paths = main.resolve("res/xml/file_paths.xml").readText()
        assertTrue("FileProvider must not expose the whole files dir", !Regex("""<files-path[^>]*path="(\.|/)?"""").containsMatchIn(paths))
    }

    @Test fun theOptionalMapWebViewHasNoBridgeNoFileAccessAndNoLocation() {
        assertEquals("no JavaScript bridge into the app", emptyList<String>(),
            kotlinFiles.filter { Regex("""\.addJavascriptInterface\s*\(""").containsMatchIn(it.readText()) }.map { it.name })
        val web = kotlinFiles.first { it.name == "MapWebView.kt" }.readText()
        for (rule in listOf("allowFileAccess = false", "allowContentAccess = false", "setGeolocationEnabled(false)", "MIXED_CONTENT_NEVER_ALLOW"))
            assertTrue(rule, web.contains(rule))
        // The map kit is downloaded, never bundled: the APK carries only the small local page.
        val assets = main.resolve("assets/map").listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(setOf("index.html", "map.css", "app.js"), assets)
        assertTrue(main.resolve("assets").walkTopDown().none { it.name.contains("maplibre") })
        assertTrue("only the small page is bundled", main.resolve("assets/map").listFiles().orEmpty().all { it.length() < 32_000 })
        // 6.4.0: the page loads code only from the app origin and talks only to the free tile host; no key anywhere.
        val html = main.resolve("assets/map/index.html").readText()
        assertEquals(listOf("/runtime/maplibre-gl.js", "/map/app.js"),
            Regex("""<script[^>]*src="([^"]+)"""").findAll(html).map { it.groupValues[1] }.toList())
        val js = main.resolve("assets/map/app.js").readText()
        assertEquals(setOf("tiles.openfreemap.org", "appassets.androidplatform.net"),
            Regex("""https://([a-z0-9.-]+)""").findAll(js + html).map { it.groupValues[1] }.toSet())
        assertTrue(!Regex("""(?i)api[-_]?key|neshan""").containsMatchIn(js + html))
        assertTrue("OpenStreetMap attribution stays visible", Regex("""attributionControl:\s*\{\s*compact:\s*false""").containsMatchIn(js))
        assertTrue(web.contains("NetService.OSM_MAP") && !web.contains("NESHAN"))
    }

    @Test fun autoBackupNeverWritesPlaintextToSharedStorage() {
        val auto = kotlinFiles.first { it.name == "AutoBackup.kt" }.readText()
        assertTrue(auto.contains("noBackupFilesDir"))
        assertTrue(!Regex("""MediaStore\.Downloads\.EXTERNAL_CONTENT_URI[^\n]*insert|contentResolver\.insert""").containsMatchIn(auto))
    }
}
