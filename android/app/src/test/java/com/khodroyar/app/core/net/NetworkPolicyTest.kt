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
    // 7.2.0: the removed online AI providers and online OCR must be unreachable.
    private val groq = "https://api.groq.com/openai/v1/chat/completions"
    private val openRouter = "https://openrouter.ai/api/v1/models"
    private val fastOcr = "https://api.fastocr.org/v1/documents"
    private val presigned = "https://storage.example-bucket.com/upload/abc?X-Signature=secret"
    private val model = "https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/resolve/52d6c8ffea26cc873ac5ad116f8631268d7eb503/x.gguf"
    private val cdn = "https://cas-bridge.xethub.hf.co/xet-bridge-us/abc?X-Amz-Signature=secret"

    @Before fun setUp() { store = InMemoryNetPolicyStore(); NetworkPolicy.install(store) }
    @After fun tearDown() { NetworkPolicy.install(InMemoryNetPolicyStore()) }

    private fun blocked(reason: BlockReason, block: () -> Unit) {
        try { block(); fail("Expected block: $reason") }
        catch (e: NetworkBlockedException) { assertEquals(reason, e.reason); assertTrue(e is IOException) }
    }

    @Test fun eachHostMapsToExactlyItsService() {
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan))
        assertEquals(NetService.VISION_MODEL, NetworkPolicy.resolve(model))
    }

    @Test fun removedOnlineAiAndOcrHostsAreUnreachable() {
        for (url in listOf(groq, openRouter, fastOcr)) {
            blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(url) }
            for (service in NetService.entries) blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(url, explicit = service) }
        }
        assertTrue(NetService.entries.none { it.domain in setOf("api.groq.com", "openrouter.ai", "api.fastocr.org") })
        for (id in listOf("groq", "openrouter", "openrouter_models_bg", "fastocr")) assertEquals(null, NetService.byId(id))
    }

    @Test fun unknownHostsCleartextAndUserInfoAreRefused() {
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://evil.example.com/collect") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(presigned) }
        blocked(BlockReason.NOT_HTTPS) { NetworkPolicy.resolve("http://api.neshan.org/v4/direction") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://user:pw@api.neshan.org/x") }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(model, explicit = NetService.NESHAN) }
    }

    @Test fun neshanIsTheOnlyTrafficOrMapHost() {
        // 6.5.0: the OpenStreetMap map and its library mirrors are gone; none of their hosts is reachable any more.
        val tile = "https://tiles.openfreemap.org/styles/positron"
        val kit = "https://cdn.jsdelivr.net/npm/maplibre-gl@5.24.1/dist/maplibre-gl.js"
        val mirror = "https://unpkg.com/maplibre-gl@5.24.1/dist/maplibre-gl.js"
        val osm = "https://tile.openstreetmap.org/1/1/1.png"
        for (url in listOf(tile, kit, mirror, osm)) {
            blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(url) }
            blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(url, explicit = NetService.NESHAN) }
        }
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan))
        assertEquals(null, NetService.byId("osm_map"))
        assertTrue(NetService.entries.none { it.domain.contains("openfreemap") || it.domain.contains("openstreetmap") })
    }

    @Test fun privacyModeBlocksEveryServiceAndPersists() {
        NetworkPolicy.setPrivacyMode(true)
        for (url in listOf(neshan, model)) blocked(BlockReason.PRIVACY_MODE) { NetworkPolicy.resolve(url) }
        blocked(BlockReason.PRIVACY_MODE) { NetworkPolicy.resolve(cdn, explicit = NetService.VISION_MODEL) }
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
        assertEquals(NetService.VISION_MODEL, NetworkPolicy.resolve(model))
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
        blocked(BlockReason.HOST_NOT_ALLOWED) { runBlocking { NetworkPolicy.background(NetService.NESHAN_BACKGROUND) { NetworkPolicy.resolve(model) } } }
    }

    @Test fun backgroundMarkerSurvivesTheTransportThreadHop() {
        NetworkPolicy.setEnabled(NetService.NESHAN_BACKGROUND, false)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val caller = runBlocking { NetworkPolicy.background(NetService.NESHAN_BACKGROUND) { NetworkPolicy.currentCaller() } }
            val result = pool.submit<String> {
                NetworkPolicy.withCaller(caller) { runCatching { NetworkPolicy.resolve(neshan) }.exceptionOrNull()?.let { (it as NetworkBlockedException).reason.name } ?: "allowed" }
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
            val c = NetworkPolicy.open(model)
            NetworkPolicy.finish(c, if (it % 2 == 0) 200 else 401, null)
        }
        val c = NetworkPolicy.open(cdn, explicit = NetService.VISION_MODEL)
        NetworkPolicy.finish(c, 403, null)
        val history = NetworkPolicy.state.value.history
        assertEquals(40, history.size)
        val serialized = history.joinToString { it.toJson().toString() }
        assertFalse(serialized.contains("://")); assertFalse(serialized.contains("xethub")); assertFalse(serialized.contains("secret")); assertFalse(serialized.contains("Signature"))
        assertEquals("http:403", NetworkPolicy.state.value.lastError(NetService.VISION_MODEL)!!.outcome)
        assertTrue(NetworkPolicy.state.value.lastSuccess(NetService.VISION_MODEL)!!.ok)
        assertEquals(history.first(), NetEvent.fromJson(JSONObject(history.first().toJson().toString())))
    }

    @Test fun visionModelDownloadReachesOnlyHuggingFaceAndOnlyWhenExplicit() {
        // Big round PART B: the pinned model URL and its CDN redirect; nothing else, and the CDN only for this download.
        assertEquals(NetService.VISION_MODEL, NetworkPolicy.resolve(model))
        assertEquals(NetService.VISION_MODEL, NetworkPolicy.resolve(model, explicit = NetService.VISION_MODEL))
        assertEquals(NetService.VISION_MODEL, NetworkPolicy.resolve(cdn, explicit = NetService.VISION_MODEL))
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(cdn) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(cdn, explicit = NetService.NESHAN) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://evil.example.com/x.gguf", explicit = NetService.VISION_MODEL) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://huggingface.co.evil.example/x", explicit = NetService.VISION_MODEL) }
        blocked(BlockReason.NOT_HTTPS) { NetworkPolicy.resolve("http://huggingface.co/x", explicit = NetService.VISION_MODEL) }
        // The other services keep their exact hosts.
        assertEquals(NetService.NESHAN, NetworkPolicy.resolve(neshan))
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(model, explicit = NetService.NESHAN) }
        // Switchable like every other service.
        NetworkPolicy.setEnabled(NetService.VISION_MODEL, false)
        blocked(BlockReason.SERVICE_DISABLED) { NetworkPolicy.resolve(model, explicit = NetService.VISION_MODEL) }
    }

    @Test fun uvdocModelDownloadReachesOnlyGitHubAndOnlyWhenExplicit() {
        // 7.1.0: the scanner's «صاف‌کن هوشمند» weights from this app's own GitHub release and its asset redirect.
        val asset = "https://github.com/hasanrezaie044-cloud/KhodroYar/releases/download/uvdoc-model-v1/uvdoc-fp16-v1.kyuv"
        val storage = "https://release-assets.githubusercontent.com/github-production-release-asset/1/x?sig=secret"
        assertEquals(NetService.UVDOC_MODEL, NetworkPolicy.resolve(asset))
        assertEquals(NetService.UVDOC_MODEL, NetworkPolicy.resolve(asset, explicit = NetService.UVDOC_MODEL))
        assertEquals(NetService.UVDOC_MODEL, NetworkPolicy.resolve(storage, explicit = NetService.UVDOC_MODEL))
        assertEquals(NetService.UVDOC_MODEL, NetworkPolicy.resolve("https://objects.githubusercontent.com/x", explicit = NetService.UVDOC_MODEL))
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(storage) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve(storage, explicit = NetService.VISION_MODEL) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://raw.githubusercontent.com/x", explicit = NetService.UVDOC_MODEL) }
        blocked(BlockReason.HOST_NOT_ALLOWED) { NetworkPolicy.resolve("https://huggingface.co/x", explicit = NetService.UVDOC_MODEL) }
        blocked(BlockReason.NOT_HTTPS) { NetworkPolicy.resolve("http://github.com/x", explicit = NetService.UVDOC_MODEL) }
        NetworkPolicy.setEnabled(NetService.UVDOC_MODEL, false)
        blocked(BlockReason.SERVICE_DISABLED) { NetworkPolicy.resolve(asset, explicit = NetService.UVDOC_MODEL) }
    }

    @Test fun outcomesAreDescribedInPersianWithoutRawErrors() {
        assertTrue(NetworkPolicy.describe("http:401").contains("401"))
        assertTrue(NetworkPolicy.describe("blocked:PRIVACY_MODE").contains("حریم خصوصی"))
        assertEquals("خطا", NetworkPolicy.describe("https://leak.example/secret"))
    }
}
