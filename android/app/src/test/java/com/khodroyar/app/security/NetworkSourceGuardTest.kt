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

    @Test fun noWebViewBridgeAndNoMapProviderBesidesNeshan() {
        assertEquals("no JavaScript bridge into the app", emptyList<String>(),
            kotlinFiles.filter { Regex("""\.addJavascriptInterface\s*\(""").containsMatchIn(it.readText()) }.map { it.name })
        // 6.5.0: Neshan is the only traffic provider — no map WebView, no bundled map page, no tile/CDN hosts.
        assertEquals(emptyList<String>(), kotlinFiles.filter { Regex("""\bandroid\.webkit\.WebView\b|\bWebView\s*\(""").containsMatchIn(it.readText()) }.map { it.name })
        assertTrue("no bundled map assets", !main.resolve("assets/map").exists())
        val hosts = Regex(""""https://([a-z0-9.-]+)""").findAll(kotlinFiles.joinToString("\n") { it.readText() }).map { it.groupValues[1] }.toSet()
        assertTrue(hosts.toString(), hosts.none { it.contains("openfreemap") || it.contains("openstreetmap") || it == "unpkg.com" || it == "cdn.jsdelivr.net" })
    }

    /**
     * Big round A3 (explicit user requirement, replaces the 5.9.2 "never plaintext in shared storage" rule):
     * automatic backups are plain JSON in Documents/KhodroYar/Backups — written only through
     * [com.khodroyar.app.data.backup.DocumentsBackups], never into Download, and with no storage permission.
     */
    @Test fun autoBackupWritesPlainJsonOnlyToDocumentsKhodroYarBackups() {
        val auto = kotlinFiles.first { it.name == "AutoBackup.kt" }.readText()
        assertTrue(auto.contains("DocumentsBackups.write("))
        assertTrue("auto-backup must not insert anywhere itself", !Regex("""contentResolver\.insert""").containsMatchIn(auto))
        val docs = kotlinFiles.first { it.name == "DocumentsBackups.kt" }.readText()
        assertTrue(docs.contains("Environment.DIRECTORY_DOCUMENTS"))
        assertTrue(docs.contains("\"KhodroYar/Backups\""))
        assertTrue("never written to Download", !docs.contains("DIRECTORY_DOWNLOADS") && !docs.contains("MediaStore.Downloads"))
        val manifest = main.resolve("AndroidManifest.xml").readText()
        assertTrue("no storage permission is requested for it",
            Regex("""WRITE_EXTERNAL_STORAGE"\s*tools:node="remove"""").containsMatchIn(manifest))
    }
}
