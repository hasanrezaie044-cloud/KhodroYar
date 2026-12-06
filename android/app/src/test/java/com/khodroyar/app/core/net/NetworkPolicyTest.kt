package com.khodroyar.app.core.net

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executors

class NetworkPolicyTest {
    private lateinit var store: InMemoryNetPolicyStore
    private val neshan = "https://api.neshan.org/v4/direction?type=car&origin=32.6,51.6&destination=32.5,51.5"
    private val groq = "https://api.groq.com/openai/v1/chat/completions"
    private val openRouter = "https://openrouter.ai/api/v1/models"
    private val fastOcr = "https://api.fastocr.org/v1/documents"
    private val presigned = "https://storage.example-bucket.com/upload/abc?X-Signature=secret"

    @Before fun setUp() { store = InMemoryNetPolicyStore(); NetworkPolicy.install(store) }
    @After fun tearDown() { NetworkPolicy.install(InMemoryNetPolicyStore()) }

    private fun blocked(reason: BlockReason, block: () -> Unit) {
        try { block(); fail("Expected block: $reason") }
        catch (e: NetworkBlockedException) { assertEquals(reason, e.reason); assertTrue(e is IOException) }
    }

    @Test fun eachHostMapsToExactlyItsService() {
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan))
        assertEquals(NetService.GROQ, NetworkPolicy.resolve(groq))
        assertEquals(NetService.OPENROUTER, NetworkPolicy.resolve(openRouter))
        assertEquals(NetService.FASTOCR, NetworkPolicy.resolve(fastOcr))
        assertEquals(NetService.FASTOCR, NetworkPolicy.resolve(presigned, explicit = NetService.FASTOCR))
    }

    @Test fun unknownHostsCleartextAndUserInfoAreRefused() {
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://evil.example.com/collect") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(presigned) } // only as an explicit FastOCR step
        blocked(BlockReason.NOT_HTTPS) { NetworkPolicy.resolve("http://api.neshan.org/v4/direction") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://user:pw@api.groq.com/x") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(groq, explicit = NetService.NESHAN) }
    }

    @Test fun theFreeMapReachesOnlyOpenFreeMapAndTheKitMirrorsOnlyAsAnExplicitDownload() {
        val tile = "https://tiles.openfreemap.org/planet/20251112_001001_pt/14/10417/6655.pbf"
        val style = "https://tiles.openfreemap.org/styles/positron"
        val kit = "https://cdn.jsdelivr.net/npm/maplibre-gl@5.24.1/dist/maplibre-gl.js"
        val mirror = "https://unpkg.com/maplibre-gl@5.24.1/dist/maplibre-gl.js"
        assertEquals(NetService.OSM_MAP, NetworkPolicy.resolve(tile))
        assertEquals(NetService.OSM_MAP, NetworkPolicy.resolve(kit, explicit = NetService.OSM_MAP))
        assertEquals(NetService.OSM_MAP, NetworkPolicy.resolve(mirror, explicit = NetService.OSM_MAP))
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(kit) } // the CDN is not a general service
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://evil.openfreemap.org/x", explicit = NetService.OSM_MAP) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://tiles.openfreemap.org.evil.com/x", explicit = NetService.OSM_MAP) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://tile.openstreetmap.org/1/1/1.png", explicit = NetService.OSM_MAP) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(groq, explicit = NetService.OSM_MAP) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(tile, explicit = NetService.NESHAN) }
        // The WebView filter: pure check, no history entry, same switches; the page can reach only the tile host.
        assertTrue(NetworkPolicy.permits(tile, NetService.OSM_MAP))
        assertTrue(NetworkPolicy.permits(style, NetService.OSM_MAP))
        assertFalse("the page never loads code from a CDN", NetworkPolicy.permits(kit, NetService.OSM_MAP))
        assertFalse(NetworkPolicy.permits(mirror, NetService.OSM_MAP))
        assertFalse(NetworkPolicy.permits("http://tiles.openfreemap.org/x", NetService.OSM_MAP))
        assertFalse(NetworkPolicy.permits("https://user@tiles.openfreemap.org/x", NetService.OSM_MAP))
        assertFalse(NetworkPolicy.permits("https://api.neshan.org/v4/direction", NetService.OSM_MAP))
        assertFalse(NetworkPolicy.permits(groq, NetService.OSM_MAP))
        assertFalse("a map request is never treated as the routing service", NetworkPolicy.permits(tile, NetService.NESHAN))
        NetworkPolicy.setEnabled(NetService.OSM_MAP, false)
        assertFalse(NetworkPolicy.permits(tile, NetService.OSM_MAP))
        blocked(BlockReason.SERVICE_DISABLED) { NetworkPolicy.resolve(kit, explicit = NetService.OSM_MAP) }
        assertTrue("turning the map off leaves traffic checks working", NetworkPolicy.allows(NetService.NESHAN))
        NetworkPolicy.setEnabled(NetService.OSM_MAP, true)
        NetworkPolicy.setPrivacyMode(true)
        assertFalse(NetworkPolicy.permits(tile, NetService.OSM_MAP))
        NetworkPolicy.setPrivacyMode(false)
    }

    @Test fun privacyModeBlocksEveryServiceAndPersists() {
        NetworkPolicy.setPrivacyMode(true)
        for (url in listOf(neshan, groq, openRouter, fastOcr)) blocked(BlockReason.PRIVACY_MODE) { NetworkPolicy.resolve(url) }
        blocked(BlockReason.PRIVACY_MODE) { NetworkPolicy.resolve(presigned, explicit = NetService.FASTOCR) }
        blocked(BlockReason.PRIVACY_MODE) { NetworkPolicy.open(neshan) }
        NetService.entries.forEach { assertFalse(NetworkPolicy.allows(it)) }
        // "Restart": a fresh install of the same persisted store keeps Privacy Mode on.
        NetworkPolicy.install(store)
        assertTrue(NetworkPolicy.privacyMode)
        assertTrue(NetworkPolicy.state.value.history.any { it.outcome == "blocked:PRIVACY_MODE" })
        NetworkPolicy.setPrivacyMode(false)
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan))
    }

    @Test fun perServiceSwitchBlocksOnlyThatServiceAndItsBackgroundJob() {
        NetworkPolicy.setEnabled(NetService.NESHAN, false)
        blocked(BlockReason.SERVICE_DISABLED) { NetworkPolicy.resolve(neshan) }
        assertEquals(NetService.GROQ, NetworkPolicy.resolve(groq))
        assertFalse(NetworkPolicy.allows(NetService.NESHAN_BACKGROUND))
        NetworkPolicy.setEnabled(NetService.NESHAN, true)
        assertTrue(NetworkPolicy.allows(NetService.NESHAN_BACKGROUND))
    }

    @Test fun backgroundJobsAreMarkedAndSeparatelySwitchable() = runBlocking<Unit> {
        assertEquals(NetService.NESHAN_BACKGROUND, NetworkPolicy.background(NetService.NESHAN_BACKGROUND) { NetworkPolicy.resolve(neshan) })
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan)) // marker does not leak
        NetworkPolicy.setEnabled(NetService.NESHAN_BACKGROUND, false)
        blocked(BlockReason.BACKGROUND_DISABLED) { runBlocking { NetworkPolicy.background(NetService.NESHAN_BACKGROUND) { NetworkPolicy.resolve(neshan) } } }
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan)) // foreground still works
        // A background job may only reach its own service.
        blocked(BlockReason.HOST_NOT_ALLOWED) { runBlocking { NetworkPolicy.background(NetService.OPENROUTER_MODEL_REFRESH) { NetworkPolicy.resolve(groq) } } }
    }

    @Test fun backgroundMarkerSurvivesTheTransportThreadHop() {
        NetworkPolicy.setEnabled(NetService.OPENROUTER_MODEL_REFRESH, false)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val caller = runBlocking { NetworkPolicy.background(NetService.OPENROUTER_MODEL_REFRESH) { NetworkPolicy.currentCaller() } }
            val result = pool.submit<String> {
                NetworkPolicy.withCaller(caller) { runCatching { NetworkPolicy.resolve(openRouter) }.exceptionOrNull()?.let { (it as NetworkBlockedException).reason.name } ?: "allowed" }
            }.get()
            assertEquals(BlockReason.BACKGROUND_DISABLED.name, result)
        } finally { pool.shutdownNow() }
    }

    @Test fun inFlightConnectionIsCutWhenPrivacyModeTurnsOn() {
        val before = NetworkPolicy.inFlightCount()
        val connection = NetworkPolicy.open(neshan) // object only; no socket is opened here
        assertEquals(before + 1, NetworkPolicy.inFlightCount())
        assertFalse(connection.instanceFollowRedirects)
        NetworkPolicy.setPrivacyMode(true)
        NetworkPolicy.finish(connection, null, IOException("socket closed"))
        assertEquals(before, NetworkPolicy.inFlightCount())
        assertEquals("cancelled:policy", NetworkPolicy.state.value.lastAttempt(NetService.NESHAN)!!.outcome)
    }

    @Test fun historyIsBoundedAndHoldsNoUrlsOrSecrets() {
        repeat(60) {
            val c = NetworkPolicy.open(fastOcr)
            NetworkPolicy.finish(c, if (it % 2 == 0) 200 else 401, null)
        }
        val c = NetworkPolicy.open(presigned, explicit = NetService.FASTOCR)
        NetworkPolicy.finish(c, 403, null)
        val history = NetworkPolicy.state.value.history
        assertEquals(40, history.size)
        val serialized = history.joinToString { it.toJson().toString() }
        assertFalse(serialized.contains("://")); assertFalse(serialized.contains("storage")); assertFalse(serialized.contains("secret")); assertFalse(serialized.contains("Signature"))
        assertEquals("http:403", NetworkPolicy.state.value.lastError(NetService.FASTOCR)!!.outcome)
        assertTrue(NetworkPolicy.state.value.lastSuccess(NetService.FASTOCR)!!.ok)
        assertEquals(history.first(), NetEvent.fromJson(JSONObject(history.first().toJson().toString())))
    }

    @Test fun outcomesAreDescribedInPersianWithoutRawErrors() {
        assertTrue(NetworkPolicy.describe("http:401").contains("401"))
        assertTrue(NetworkPolicy.describe("blocked:PRIVACY_MODE").contains("حریم خصوصی"))
        assertEquals("خطا", NetworkPolicy.describe("https://leak.example/secret"))
    }
}
