package com.khodroyar.app.maps

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.khodroyar.app.BuildConfig
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** What the page reports through `khodroyarState()` (polled with evaluateJavascript; there is no JS bridge). */
data class MapPageState(
    val phase: String = "loading",
    val error: String = "",
    val status: Int = 0,
    /** "unknown" until the first OpenFreeMap tile arrives, then "loaded"; "error" when tiles keep failing. */
    val tiles: String = "unknown",
    /** Pick mode: the point the user tapped, or null. */
    val pickLat: Double? = null,
    val pickLng: Double? = null,
) {
    companion object {
        /** evaluateJavascript returns the page's JSON string as a JSON-encoded string literal. */
        fun fromJsResult(raw: String?): MapPageState? = runCatching {
            val inner = org.json.JSONTokener(raw ?: return null).nextValue() as? String ?: return null
            val o = JSONObject(inner)
            val pick = o.optJSONObject("pick")
            val lat = pick?.optDouble("lat", Double.NaN)?.takeIf { it.isFinite() && it in -90.0..90.0 }
            val lng = pick?.optDouble("lng", Double.NaN)?.takeIf { it.isFinite() && it in -180.0..180.0 }
            MapPageState(o.optString("phase"), o.optString("error"), o.optInt("status"), o.optString("tiles", "unknown"),
                lat?.takeIf { lng != null }, lng?.takeIf { lat != null })
        }.getOrNull()
    }
}

/** One route as the page draws it: straight dashed line between the fixed ends, coloured by the last known level. */
data class MapRoute(val id: String, val title: String, val originLat: Double, val originLng: Double,
    val destLat: Double, val destLng: Double, val level: String?)

/**
 * Serves the map page from the APK and the verified library from app storage on the reserved
 * `https://appassets.androidplatform.net` origin (no androidx.webkit dependency), and lets the page reach only the
 * free OpenFreeMap host through [NetworkPolicy] (`NetService.OSM_MAP`). Every other request gets a local 403.
 */
open class MapWebClient(private val context: Context, private val runtime: MapRuntimeInstaller) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.scheme == "https" && url.host == ASSET_HOST) return local(url.path.orEmpty())
        // In-memory URLs MapLibre creates itself (its worker, decoded images); they never leave the device.
        if (url.scheme == "blob" || url.scheme == "data") return null
        // Not intercepted (null) = WebView loads it itself, only after the same gate as every other connection.
        return if (NetworkPolicy.permits(url.toString(), NetService.OSM_MAP)) null else blocked()
    }

    /** No navigation away from the map. Attribution links (© OpenStreetMap …) open in the browser. */
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url
        if (request.isForMainFrame && url.scheme == "https" && request.hasGesture()) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        return true
    }

    private fun local(path: String): WebResourceResponse = when (path) {
        "/map/index.html" -> asset("map/index.html", "text/html", csp = true)
        "/map/app.js" -> asset("map/app.js", "text/javascript")
        "/map/map.css" -> asset("map/map.css", "text/css")
        "/runtime/${MapRuntimeSpec.JS}" -> runtime.verifiedBytes(MapRuntimeSpec.JS)?.let { response("text/javascript", it) } ?: notFound()
        "/runtime/${MapRuntimeSpec.CSS}" -> runtime.verifiedBytes(MapRuntimeSpec.CSS)?.let { response("text/css", it) } ?: notFound()
        "/runtime/${MapRuntimeSpec.RTL}" -> runtime.verifiedBytes(MapRuntimeSpec.RTL)?.let { response("text/javascript", it) } ?: notFound()
        else -> notFound()
    }

    private fun asset(name: String, mime: String, csp: Boolean = false): WebResourceResponse =
        runCatching { context.assets.open(name).use { it.readBytes() } }.getOrNull()?.let { response(mime, it, csp) } ?: notFound()

    private fun response(mime: String, bytes: ByteArray, csp: Boolean = false) =
        WebResourceResponse(mime, "utf-8", 200, "OK", headers(csp), ByteArrayInputStream(bytes))

    private fun headers(csp: Boolean) = buildMap {
        put("Cache-Control", "no-store")
        put("X-Content-Type-Options", "nosniff")
        // MapLibre's worker loads the RTL plugin from this origin.
        put("Access-Control-Allow-Origin", "https://$ASSET_HOST")
        if (csp) put("Content-Security-Policy", CSP)
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers(false), ByteArrayInputStream(ByteArray(0)))
    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", headers(false), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val PAGE_URL = "https://$ASSET_HOST/map/index.html"
        private const val TILES = "https://${NetService.MAP_TILE_HOST}"
        /** Scripts only from the app origin; network only to OpenFreeMap; MapLibre's blob worker. */
        const val CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data: blob: $TILES; connect-src 'self' $TILES data: blob:; " +
            "font-src 'self' data:; worker-src blob:; child-src blob:; " +
            "base-uri 'none'; form-action 'none'; frame-src 'none'; object-src 'none'"
    }
}

object MapWebViews {
    /** Chrome major version of the system WebView, or null when there is none (or it cannot start). */
    fun chromeMajor(context: Context): Int? = runCatching {
        Regex("Chrome/(\\d+)").find(WebSettings.getDefaultUserAgent(context))?.groupValues?.get(1)?.toInt()
    }.getOrNull()

    const val MIN_CHROME = 80

    /** Identifies the app to the free tile host and the CDN, as their usage policies ask. */
    val APP_AGENT: String get() = "KhodroYar/${BuildConfig.VERSION_NAME} (Android; +https://github.com/hasanrezaie044-cloud)"

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, runtime: MapRuntimeInstaller): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true // the map library is JavaScript; there is deliberately NO JavaScript interface
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
            domStorageEnabled = false
            databaseEnabled = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
            // Normal HTTP caching: repeat views of the same area do not download the tiles again.
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "$userAgentString ${APP_AGENT.substringBefore(' ')}"
        }
        isLongClickable = false
        webViewClient = MapWebClient(context.applicationContext, runtime)
    }

    fun dispose(view: WebView) {
        runCatching {
            view.stopLoading()
            view.clearHistory()
            view.destroy()
        }
    }

    /** Clears the WebView HTTP cache (cached map tiles) without a visible view (used by «حذف نقشه»). Main thread only. */
    fun clearCache(context: Context) {
        runCatching { WebView(context).apply { clearCache(true); destroy() } }
    }

    /** The page configuration: theme, routes with their last level, and the mode ("view" or "pick"). */
    fun config(dark: Boolean, routes: List<MapRoute>, pick: Boolean = false, pickHint: Pair<Double, Double>? = null,
        other: Pair<Double, Double>? = null): String = JSONObject()
        .put("dark", dark)
        .put("mode", if (pick) "pick" else "view")
        .put("routes", JSONArray(routes.map { r ->
            JSONObject().put("id", r.id).put("title", r.title)
                .put("o", JSONArray().put(r.originLat).put(r.originLng))
                .put("d", JSONArray().put(r.destLat).put(r.destLng))
                .put("level", r.level ?: "UNKNOWN")
        }))
        .apply {
            pickHint?.let { put("pick", JSONArray().put(it.first).put(it.second)) }
            other?.let { put("other", JSONArray().put(it.first).put(it.second)) }
        }
        .toString()

    fun startScript(config: String): String =
        "window.khodroyarStart && window.khodroyarStart(${JSONObject.quote(config)});"

    const val STATE_SCRIPT = "window.khodroyarState ? window.khodroyarState() : null"

    fun openExternal(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
