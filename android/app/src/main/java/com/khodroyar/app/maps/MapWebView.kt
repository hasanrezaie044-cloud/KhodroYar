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
import com.khodroyar.app.core.net.NetService
import com.khodroyar.app.core.net.NetworkPolicy
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** What the page reports through `khodroyarState()` (polled with evaluateJavascript; there is no JS bridge). */
data class MapPageState(
    val phase: String = "loading",
    val error: String = "",
    val status: Int = 0,
    val trafficLayer: String = "unknown",
    val trafficTiles: String = "unknown",
) {
    companion object {
        /** evaluateJavascript returns the page's JSON string as a JSON-encoded string literal. */
        fun fromJsResult(raw: String?): MapPageState? = runCatching {
            val inner = org.json.JSONTokener(raw ?: return null).nextValue() as? String ?: return null
            val o = JSONObject(inner)
            MapPageState(o.optString("phase"), o.optString("error"), o.optInt("status"), o.optString("trafficLayer"), o.optString("trafficTiles"))
        }.getOrNull()
    }
}

/**
 * Serves the map page from the APK and the verified kit from app storage on the reserved
 * `https://appassets.androidplatform.net` origin (no androidx.webkit dependency), and lets the page reach only
 * Neshan's hosts through [NetworkPolicy] (`NetService.NESHAN_MAP`). Every other request gets a local 403.
 */
open class MapWebClient(private val context: Context, private val runtime: MapRuntimeInstaller) : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.scheme == "https" && url.host == ASSET_HOST) return local(url.path.orEmpty())
        // In-memory URLs MapLibre creates itself (its worker, decoded images); they never leave the device.
        if (url.scheme == "blob" || url.scheme == "data") return null
        // Not intercepted (null) = WebView loads it itself, only after the same gate as every other connection.
        return if (NetworkPolicy.permits(url.toString(), NetService.NESHAN_MAP)) null else blocked()
    }

    /** No navigation away from the map. Attribution links (© Neshan / OpenStreetMap) open in the browser. */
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
        else -> notFound()
    }

    private fun asset(name: String, mime: String, csp: Boolean = false): WebResourceResponse =
        runCatching { context.assets.open(name).use { it.readBytes() } }.getOrNull()?.let { response(mime, it, csp) } ?: notFound()

    private fun response(mime: String, bytes: ByteArray, csp: Boolean = false) =
        WebResourceResponse(mime, "utf-8", 200, "OK", headers(csp), ByteArrayInputStream(bytes))

    private fun headers(csp: Boolean) = buildMap {
        put("Cache-Control", "no-store")
        put("X-Content-Type-Options", "nosniff")
        if (csp) put("Content-Security-Policy", CSP)
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers(false), ByteArrayInputStream(ByteArray(0)))
    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", headers(false), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val PAGE_URL = "https://$ASSET_HOST/map/index.html"
        /** Scripts only from the app origin; network only to Neshan; MapLibre's blob worker. */
        const val CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data: blob: https://*.neshan.org; connect-src https://*.neshan.org data: blob:; " +
            "font-src 'self' data: https://*.neshan.org; worker-src blob:; child-src blob:; " +
            "base-uri 'none'; form-action 'none'; frame-src 'none'; object-src 'none'"
    }
}

object MapWebViews {
    /** Chrome major version of the system WebView, or null when there is none (or it cannot start). */
    fun chromeMajor(context: Context): Int? = runCatching {
        Regex("Chrome/(\\d+)").find(WebSettings.getDefaultUserAgent(context))?.groupValues?.get(1)?.toInt()
    }.getOrNull()

    const val MIN_CHROME = 80

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, runtime: MapRuntimeInstaller): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true // the map kit is JavaScript; there is deliberately NO addJavascriptInterface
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
        }
        isLongClickable = false
        webViewClient = MapWebClient(context.applicationContext, runtime)
    }

    /** No tile or style data stays on the device after the map closes (Neshan ToS 4-1-18: no unauthorised caching). */
    fun dispose(view: WebView) {
        runCatching {
            view.stopLoading()
            view.clearCache(true)
            view.clearHistory()
            view.destroy()
        }
    }

    /** Clears the WebView HTTP cache without a visible view (used by «حذف نقشه»). Main thread only. */
    fun clearCache(context: Context) {
        runCatching { WebView(context).apply { clearCache(true); destroy() } }
    }

    fun startScript(key: String, dark: Boolean): String =
        "window.khodroyarStart && window.khodroyarStart(${JSONObject.quote(key)}, $dark);"

    const val STATE_SCRIPT = "window.khodroyarState ? window.khodroyarState() : null"

    fun openExternal(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
