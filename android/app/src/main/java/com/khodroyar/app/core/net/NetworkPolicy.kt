package com.khodroyar.app.core.net

import android.content.Context
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.Collections
import java.util.WeakHashMap

/**
 * Every internet service the app can reach. Background jobs are separate entries whose
 * [parent] is the foreground service they use, so they can be switched off on their own.
 * No other host is reachable through [NetworkPolicy.open].
 */
enum class NetService(
    val id: String,
    val titleFa: String,
    val domain: String,
    val purposeFa: String,
    val dataFa: String,
    val triggerFa: String,
    val parent: NetService? = null,
) {
    GROQ("groq", "Groq · دستیار هوشمند", "api.groq.com",
        "پاسخ دستیار هوشمند با کلید خودِ شما",
        "متن همین گفتگو، تصویر انتخابی و نتیجهٔ لازم ابزارها (شماره تلفن/ایمیل/کارت پنهان می‌شود)",
        "فقط وقتی پیامی می‌فرستید یا اتصال را آزمایش می‌کنید"),
    OPENROUTER("openrouter", "OpenRouter · دستیار هوشمند", "openrouter.ai",
        "پاسخ دستیار هوشمند و فهرست مدل‌ها با کلید خودِ شما",
        "متن همین گفتگو، تصویر انتخابی و نتیجهٔ لازم ابزارها؛ برای فهرست مدل‌ها هیچ دادهٔ شخصی",
        "فقط وقتی پیامی می‌فرستید، مدل را آزمایش یا فهرست را تازه می‌کنید"),
    OPENROUTER_MODEL_REFRESH("openrouter_models_bg", "به‌روزرسانی خودکار فهرست مدل‌ها", "openrouter.ai",
        "تازه‌کردن فهرست مدل‌های رایگان در پس‌زمینه (هر ۶ ساعت)",
        "فقط کلید API در سربرگ؛ هیچ گفتگو یا دادهٔ برنامه",
        "پس‌زمینه، فقط اگر OpenRouter فعال و تأییدشده باشد", parent = OPENROUTER),
    FASTOCR("fastocr", "FastOCR · خواندن گزارش کار", "api.fastocr.org",
        "تبدیل تصویر صفحه‌های گزارش شرکت به متن",
        "فقط صفحه‌هایی که خودتان انتخاب و تأیید می‌کنید (با نام خنثی page-N.pdf)",
        "فقط با دکمهٔ «ارسال» در پنجرهٔ تأیید"),
    NESHAN("neshan", "نشان · وضعیت ترافیک", "api.neshan.org",
        "وضعیت ترافیک مسیرهای فهرست شما در تب ترافیک",
        "فقط مختصات ثابت ابتدا و انتهای مسیرهای فهرست شما؛ بدون GPS و موقعیت شما",
        "فقط با دکمهٔ «به‌روزرسانی» یا تازه‌سازی خودکاری که خودتان روشن کنید"),
    NESHAN_BACKGROUND("neshan_bg", "هشدار ترافیک و کارهای خودکار", "api.neshan.org",
        "بررسی ترافیک در پس‌زمینه برای هشدار و قوانین خودکار دستیار",
        "همان مختصات ثابت مسیرها؛ بدون GPS",
        "پس‌زمینه (هر ۴ ساعت)، فقط اگر هشدار ترافیک یا قانون خودکار ترافیک را روشن کرده باشید", parent = NESHAN),
    OSM_MAP("osm_map", "نقشهٔ OpenStreetMap · رایگان (اختیاری)", "tiles.openfreemap.org",
        "نمایش نقشهٔ رایگان OpenFreeMap (دادهٔ OpenStreetMap) با مسیرهای شما؛ و دریافت یک‌بارهٔ کتابخانهٔ نقشه با تأیید شما",
        "فقط درخواست کاشی‌ها و فونت‌های ناحیهٔ دیده‌شدهٔ نقشه؛ بدون کلید، حساب، GPS یا موقعیت شما",
        "فقط با دکمهٔ «دریافت» یا وقتی خودتان نقشه را باز کنید");

    val background: Boolean get() = parent != null

    companion object {
        fun byId(id: String): NetService? = entries.firstOrNull { it.id == id }
        /** Foreground service owning a host. Presigned storage hosts are only reachable as an explicit FastOCR step. */
        fun forHost(host: String): NetService? = when (host.lowercase()) {
            "api.groq.com" -> GROQ
            "openrouter.ai" -> OPENROUTER
            "api.fastocr.org" -> FASTOCR
            "api.neshan.org" -> NESHAN
            MAP_TILE_HOST -> OSM_MAP
            else -> null
        }

        /** Map data, style, sprites and fonts of the free OpenFreeMap instance (no key, no account). */
        const val MAP_TILE_HOST = "tiles.openfreemap.org"
        /**
         * npm CDN mirrors for the one-time, user-approved library download (MapLibre GL JS + RTL text plugin).
         * Reachable only as an explicit [OSM_MAP] download; every file is pinned by size and SHA-256.
         */
        val MAP_KIT_HOSTS = setOf("cdn.jsdelivr.net", "unpkg.com")
    }
}

enum class BlockReason(val messageFa: String) {
    PRIVACY_MODE("حالت حریم خصوصی روشن است؛ هیچ اتصال اینترنتی برقرار نمی‌شود."),
    SERVICE_DISABLED("این سرویس در «اتصالات اینترنت و حریم خصوصی» خاموش است."),
    BACKGROUND_DISABLED("اتصال پس‌زمینهٔ این سرویس خاموش است."),
    HOST_NOT_ALLOWED("مقصد شبکه مجاز نیست."),
    NOT_HTTPS("فقط اتصال امن HTTPS مجاز است."),
}

/** Thrown before any socket is opened. A subclass of IOException so existing error paths stay intact. */
class NetworkBlockedException(val service: NetService?, val reason: BlockReason) :
    IOException(reason.messageFa) {
    override fun toString(): String = "NetworkBlockedException(${service?.id}, $reason)"
}

/** One attempt as kept for the dashboard: never a URL, header, key or body. */
data class NetEvent(val at: Long, val service: NetService, val ok: Boolean, val outcome: String) {
    fun toJson(): JSONObject = JSONObject().put("t", at).put("s", service.id).put("ok", ok).put("o", outcome)
    companion object {
        fun fromJson(o: JSONObject): NetEvent? {
            val service = NetService.byId(o.optString("s")) ?: return null
            return NetEvent(o.optLong("t"), service, o.optBoolean("ok"), o.optString("o").take(40))
        }
    }
}

data class NetPolicyState(
    val privacyMode: Boolean = false,
    val disabled: Set<NetService> = emptySet(),
    val history: List<NetEvent> = emptyList(),
) {
    fun lastSuccess(s: NetService): NetEvent? = history.firstOrNull { it.service == s && it.ok }
    fun lastError(s: NetService): NetEvent? = history.firstOrNull { it.service == s && !it.ok }
    fun lastAttempt(s: NetService): NetEvent? = history.firstOrNull { it.service == s }
    fun enabled(s: NetService): Boolean = s !in disabled
    fun blockReason(s: NetService): BlockReason? = when {
        privacyMode -> BlockReason.PRIVACY_MODE
        s.parent != null && s.parent in disabled -> BlockReason.SERVICE_DISABLED
        s in disabled -> if (s.background) BlockReason.BACKGROUND_DISABLED else BlockReason.SERVICE_DISABLED
        else -> null
    }
    fun allows(s: NetService): Boolean = blockReason(s) == null
}

/** Persistence seam: SharedPreferences on the phone, memory in JVM tests. */
interface NetPolicyStore {
    fun load(): NetPolicyState
    fun save(state: NetPolicyState)
}

class InMemoryNetPolicyStore(private var state: NetPolicyState = NetPolicyState()) : NetPolicyStore {
    override fun load() = state
    override fun save(state: NetPolicyState) { this.state = state }
}

private class PrefsNetPolicyStore(context: Context) : NetPolicyStore {
    private val prefs = context.applicationContext.getSharedPreferences("khodroyar_network_policy", Context.MODE_PRIVATE)
    override fun load(): NetPolicyState {
        val disabled = NetService.entries.filter { !prefs.getBoolean("enabled_${it.id}", true) }.toSet()
        val history = runCatching {
            val array = JSONArray(prefs.getString("history", "[]") ?: "[]")
            (0 until array.length()).mapNotNull { NetEvent.fromJson(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())
        return NetPolicyState(prefs.getBoolean("privacy_mode", false), disabled, history)
    }
    override fun save(state: NetPolicyState) {
        val editor = prefs.edit().putBoolean("privacy_mode", state.privacyMode)
        NetService.entries.forEach { editor.putBoolean("enabled_${it.id}", it !in state.disabled) }
        editor.putString("history", JSONArray(state.history.map { it.toJson() }).toString())
        // commit: a Privacy Mode switch must survive an immediate process death.
        editor.commit()
    }
}

/**
 * The single gate for every outbound HTTP connection. The three production transports
 * (Neshan, OpenRouter/Groq, FastOCR) obtain their [HttpURLConnection] only from [open];
 * a source test forbids `openConnection` anywhere else.
 *
 * - Privacy Mode blocks everything and actively disconnects in-flight requests.
 * - Per-service switches; background jobs additionally need their own switch.
 * - HTTPS only, no user-info, host must belong to the service.
 * - Keys are never touched here; turning Privacy Mode on or off deletes nothing.
 */
object NetworkPolicy {
    private const val HISTORY_LIMIT = 40
    private val lock = Any()
    @Volatile private var store: NetPolicyStore = InMemoryNetPolicyStore()
    private val _state = MutableStateFlow(NetPolicyState())
    val state: StateFlow<NetPolicyState> = _state.asStateFlow()
    private val inFlight: MutableMap<HttpURLConnection, NetService> = Collections.synchronizedMap(WeakHashMap())
    private val caller = ThreadLocal<NetService?>()

    fun init(context: Context) = install(PrefsNetPolicyStore(context))

    /** Also used by tests with [InMemoryNetPolicyStore]. */
    fun install(newStore: NetPolicyStore) = synchronized(lock) {
        store = newStore
        _state.value = runCatching { newStore.load() }.getOrDefault(NetPolicyState())
    }

    val privacyMode: Boolean get() = _state.value.privacyMode
    fun allows(service: NetService): Boolean = _state.value.allows(service)

    fun setPrivacyMode(on: Boolean) = update { it.copy(privacyMode = on) }
    fun setEnabled(service: NetService, enabled: Boolean) =
        update { it.copy(disabled = if (enabled) it.disabled - service else it.disabled + service) }

    fun clearHistory() = update { it.copy(history = emptyList()) }

    private fun update(change: (NetPolicyState) -> NetPolicyState) {
        val next = synchronized(lock) {
            val updated = change(_state.value)
            store.save(updated)
            _state.value = updated
            updated
        }
        cancelDisallowed(next)
    }

    /** Disconnecting makes the blocked read/write throw immediately on its own thread. */
    private fun cancelDisallowed(state: NetPolicyState) {
        val victims = synchronized(inFlight) { inFlight.filter { !state.allows(it.value) }.keys.toList() }
        victims.forEach { runCatching { it.disconnect() } }
    }

    fun inFlightCount(): Int = inFlight.size

    // ------------------------------------------------------------ background callers

    /** Marks network use inside [block] as the background job [service]; the gate checks it. */
    suspend fun <T> background(service: NetService, block: suspend () -> T): T {
        require(service.background)
        return withContext(caller.asContextElement(service)) { block() }
    }

    /** Captures the caller so transports that hop to their own thread pool keep the marker. */
    fun currentCaller(): NetService? = caller.get()

    fun <T> withCaller(service: NetService?, block: () -> T): T {
        val previous = caller.get()
        caller.set(service)
        try { return block() } finally { caller.set(previous) }
    }

    // ------------------------------------------------------------------- the gate

    /** Resolves which service a request belongs to, or why it may not happen. Pure: no I/O. */
    fun resolve(url: String, explicit: NetService? = null, background: NetService? = currentCaller()): NetService {
        val uri = runCatching { URI(url) }.getOrNull() ?: throw NetworkBlockedException(explicit, BlockReason.HOST_NOT_ALLOWED)
        if (!"https".equals(uri.scheme, ignoreCase = true)) throw NetworkBlockedException(explicit, BlockReason.NOT_HTTPS)
        val host = uri.host ?: throw NetworkBlockedException(explicit, BlockReason.HOST_NOT_ALLOWED)
        if (uri.userInfo != null) throw NetworkBlockedException(explicit, BlockReason.HOST_NOT_ALLOWED)
        val byHost = NetService.forHost(host)
        val base = when {
            // FastOCR hands out presigned storage URLs on other hosts; reachable only from the FastOCR client.
            explicit == NetService.FASTOCR -> NetService.FASTOCR
            // The optional free map: its tile host, plus the npm CDN mirrors for the one-time verified library download.
            explicit == NetService.OSM_MAP -> if (host.lowercase() == NetService.MAP_TILE_HOST || host.lowercase() in NetService.MAP_KIT_HOSTS) NetService.OSM_MAP
                else throw NetworkBlockedException(explicit, BlockReason.HOST_NOT_ALLOWED)
            explicit != null && byHost != explicit -> throw NetworkBlockedException(explicit, BlockReason.HOST_NOT_ALLOWED)
            else -> byHost ?: throw NetworkBlockedException(null, BlockReason.HOST_NOT_ALLOWED)
        }
        val effective = if (background != null) {
            if (background.parent != base) throw NetworkBlockedException(background, BlockReason.HOST_NOT_ALLOWED)
            background
        } else base
        _state.value.blockReason(effective)?.let { reason ->
            record(effective, false, "blocked:${reason.name}")
            throw NetworkBlockedException(effective, reason)
        }
        return effective
    }

    /**
     * Same decision as [resolve] for requests the map WebView makes by itself (tiles, styles), without writing
     * one history row per tile. Pure: no I/O, nothing recorded.
     */
    fun permits(url: String, explicit: NetService): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true) || uri.userInfo != null) return false
        val host = uri.host ?: return false
        // The map WebView may reach only the tile host; the CDN mirrors are for the verified download alone.
        val owner = NetService.forHost(host)?.takeIf { it == explicit }
        return owner != null && _state.value.allows(owner)
    }

    /**
     * Opens a connection for an allowed service and tracks it so a policy change can cut
     * it. The caller must hand it back through [finish].
     */
    fun open(url: String, explicit: NetService? = null, background: NetService? = currentCaller()): HttpURLConnection {
        val service = resolve(url, explicit, background)
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        inFlight[connection] = service
        // Close the race where the policy changed between resolve() and registration.
        if (!_state.value.allows(service)) {
            inFlight.remove(connection)
            connection.disconnect()
            throw NetworkBlockedException(service, _state.value.blockReason(service) ?: BlockReason.SERVICE_DISABLED)
        }
        return connection
    }

    /** Records the outcome (status code or error class only) and stops tracking. */
    fun finish(connection: HttpURLConnection, status: Int?, error: Throwable?) {
        val service = inFlight.remove(connection) ?: return
        val ok = error == null && status != null && status in 200..299
        val outcome = when {
            error is NetworkBlockedException -> "blocked:${error.reason.name}"
            error != null && !_state.value.allows(service) -> "cancelled:policy"
            error != null -> classify(error)
            status != null -> "http:$status"
            else -> "error"
        }
        record(service, ok, outcome)
    }

    fun classify(error: Throwable): String = when (error) {
        is SocketTimeoutException -> "timeout"
        is InterruptedIOException -> "cancelled"
        is UnknownHostException -> "dns"
        is javax.net.ssl.SSLException -> "tls"
        is IOException -> "network"
        else -> "error"
    }

    private fun record(service: NetService, ok: Boolean, outcome: String) {
        runCatching {
            synchronized(lock) {
                val current = _state.value
                val next = current.copy(history = (listOf(NetEvent(System.currentTimeMillis(), service, ok, outcome)) + current.history).take(HISTORY_LIMIT))
                store.save(next)
                _state.value = next
            }
        }
    }

    /** Persian, URL-free description of an outcome for the dashboard. */
    fun describe(outcome: String): String = when {
        outcome.startsWith("http:") -> outcome.removePrefix("http:").toIntOrNull()?.let { code ->
            when (code) {
                in 200..299 -> "موفق ($code)"
                401, 403 -> "کلید پذیرفته نشد ($code)"
                402, 429 -> "سهمیه یا محدودیت سرویس ($code)"
                in 500..599 -> "خطای سرور ($code)"
                else -> "پاسخ HTTP $code"
            }
        } ?: "پاسخ نامعتبر"
        outcome.startsWith("blocked:") -> "مسدود: " + (runCatching { BlockReason.valueOf(outcome.removePrefix("blocked:")) }.getOrNull()?.messageFa ?: "سیاست شبکه")
        outcome == "cancelled:policy" -> "قطع شد (تغییر تنظیمات حریم خصوصی)"
        outcome == "cancelled" -> "لغو شد"
        outcome == "timeout" -> "پایان مهلت اتصال"
        outcome == "dns" -> "نشانی سرویس پیدا نشد (اینترنت؟)"
        outcome == "tls" -> "اتصال امن برقرار نشد"
        outcome == "network" -> "خطای شبکه"
        else -> "خطا"
    }
}
