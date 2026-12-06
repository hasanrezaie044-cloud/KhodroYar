package com.khodroyar.app.traffic

import com.khodroyar.app.ai.AiHttpRequest
import com.khodroyar.app.ai.AiHttpTransport
import com.khodroyar.app.ai.UrlConnectionAiTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

data class TrafficCorridor(val id: String, val title: String, val originLat: Double, val originLng: Double,
    val destLat: Double, val destLng: Double, val referenceSec: Double, val coverageFa: String = "")
enum class TrafficLevel { SMOOTH, MODERATE, HEAVY }
data class RouteStatus(val level: TrafficLevel, val labelFa: String, val detail: String? = null)
data class TrafficSnapshot(val checkedAt: Instant, val statuses: Map<String, RouteStatus>)

/** One source for tab, worker and agent. No screen scraping, hidden AI call or made-up live data. */
class TrafficRepository(private val transport: AiHttpTransport = UrlConnectionAiTransport()) {
    /**
     * Checks exactly [routes] — the caller passes the routes that currently exist, so a deleted route is never
     * requested. All-or-nothing: one failed route fails the snapshot, so no caller stores a half-updated state.
     */
    suspend fun fetch(key: String, routes: List<TrafficCorridor> = CORRIDORS): TrafficSnapshot = coroutineScope {
        val k = usableKey(key)
        val result = routes.distinctBy { it.id }.associate { c -> c.id to async { fetchRoute(k, c) } }.mapValues { it.value.await() }
        TrafficSnapshot(Instant.now(), result)
    }

    /**
     * Screen only (6.4.1): every route on its own, so one route Neshan cannot answer no longer hides the others.
     * Nothing is stored from here; the background worker keeps the all-or-nothing [fetch].
     */
    suspend fun fetchEach(key: String, routes: List<TrafficCorridor>): Map<String, Result<RouteStatus>> = coroutineScope {
        val k = usableKey(key)
        routes.distinctBy { it.id }.associate { c ->
            c.id to async {
                try { Result.success(fetchRoute(k, c)) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: com.khodroyar.app.core.net.NetworkBlockedException) { throw e }
                catch (e: Exception) { Result.failure(e) }
            }
        }.mapValues { it.value.await() }
    }

    private fun usableKey(key: String): String {
        // Saved keys from before 6.4.1 may carry invisible characters from copy/paste; they are dropped here too.
        val k = com.khodroyar.app.security.NeshanApiKey.normalize(key) ?: key.trim()
        require(k.isNotBlank() && k.length <= 2048 && k.all { it.code in 33..126 }) { "کلید API نشان را در تب ترافیک تنظیم کنید؛ آن را در چت نفرستید." }
        return k
    }

    private suspend fun fetchRoute(key: String, c: TrafficCorridor): RouteStatus = withContext(Dispatchers.IO) {
        val url = directionUrl(c)
        val response = transport.execute(AiHttpRequest(url, "GET", mapOf("Api-Key" to key)))
        check(response.status == 200) { httpMessageFa(response.status, response.body) }
        try {
            parse(response.body, c.referenceSec)
        } catch (_: Exception) {
            throw IllegalStateException("اطلاعات معتبر مسیر دریافت نشد؛ وضعیت ترافیک را حدس نمی‌زنم.")
        }
    }

    companion object {
        /**
         * Neshan's documented error codes (HTTP status and/or `code` in the JSON body), in Persian with the code,
         * so the user can tell a key problem from a quota or network problem.
         */
        fun httpMessageFa(status: Int, body: String?): String {
            val code = runCatching { JSONObject(body.orEmpty()).optInt("code", status) }.getOrDefault(status).takeIf { it > 0 } ?: status
            return when (code) {
                480 -> "کلید نشان پیدا نشد یا نامعتبر است (خطای 480). کلید را دوباره از پنل نشان کپی و ذخیره کنید."
                481 -> "سهمیه/اعتبار کلید نشان تمام شده است (خطای 481). در پنل نشان اعتبار را بررسی کنید."
                482 -> "تعداد درخواست‌ها از حد کلید بیشتر شده است (خطای 482)؛ کمی بعد دوباره امتحان کنید."
                483 -> "این کلید برای «مسیریابی» نیست (خطای 483). در پنل نشان یک کلید نوع «سرویس» با دسترسی Direction بسازید."
                484 -> "دسترسی این کلید محدود به برنامه/دامنهٔ دیگری است (خطای 484)."
                485 -> "سرویس مسیریابی برای این کلید فعال نیست (خطای 485)."
                401, 403 -> "نشان کلید را نپذیرفت (خطای $code). اگر فیلترشکن روشن است خاموشش کنید؛ وگرنه کلید را بررسی کنید."
                429 -> "درخواست زیاد است (429)؛ کمی بعد دوباره امتحان کنید."
                470 -> "مختصات این مسیر برای نشان معتبر نیست (خطای 470)."
                in 500..599 -> "سرور نشان موقتاً پاسخ نمی‌دهد (HTTP $code)."
                else -> "نشان پاسخ معتبر نداد (HTTP $status${if (code != status) " / کد $code" else ""})."
            }
        }

        /** One honest Persian line for any failure of a traffic request (screen and diagnostics). */
        fun errorMessageFa(e: Throwable): String = when (e) {
            is com.khodroyar.app.core.net.NetworkBlockedException -> e.reason.messageFa
            is java.net.UnknownHostException -> "نام api.neshan.org پیدا نشد؛ اینترنت گوشی وصل نیست یا DNS/فیلترشکن مشکل دارد."
            is java.net.SocketTimeoutException -> "پاسخ نشان دیر رسید (timeout)؛ اینترنت ضعیف است یا فیلترشکن مسیر را کند کرده است."
            is javax.net.ssl.SSLException -> "اتصال امن به نشان برقرار نشد؛ فیلترشکن/پروکسی یا ساعت نادرست گوشی را بررسی کنید."
            is java.net.ConnectException, is java.net.NoRouteToHostException -> "به سرور نشان وصل نشد؛ اینترنت را بررسی کنید."
            is IllegalStateException, is IllegalArgumentException -> e.message?.takeIf { it.isNotBlank() } ?: "پاسخ نشان معتبر نبود."
            is java.io.IOException -> "خطای شبکه هنگام اتصال به نشان (${e.javaClass.simpleName})."
            else -> "خطای پیش‌بینی‌نشده (${e.javaClass.simpleName})."
        }

        /** Built-in catalogue: seeds a new/upgraded database once and backs «بازگردانی پیش‌فرض‌ها». */
        val CORRIDORS = listOf(
            TrafficCorridor("shiraz", "اتوبان اصفهان–شیراز (مبارکه ← اصفهان)", 32.3100, 51.5600, 32.6200, 51.6600, 45.0 * 60),
            TrafficCorridor("zobahan", "اتوبان ذوب‌آهن (مبارکه ← اصفهان)", 32.3461, 51.5211, 32.6539, 51.6660, 50.0 * 60),
            TrafficCorridor("kharrazi", "اتوبان شهید خرازی (ابتدا ← انتها)", 32.6150, 51.5750, 32.6550, 51.7450, 25.0 * 60),
            // New entries use the very same origin/destination request and
            // duration/distance parser as the three working pre-5.5.7 routes.
            // Endpoint sources and provider-selected-route limits: docs/TRAFFIC-ROUTES.md.
            TrafficCorridor("keshvari", "اتوبان شهید کشوری", 32.6144146, 51.7266836, 32.5910471, 51.6675926, 6.4 * 60,
                "میدان قوچانی تا پل دفاع مقدس (شرق به غرب)"),
            TrafficCorridor("meysami", "بزرگراه شهید میثمی", 32.6235237, 51.6172508, 32.6043362, 51.6241549, 3.0 * 60,
                "حبیب‌اللهی تا اتصال آقارب‌پرست (شمال به جنوب)"),
            TrafficCorridor("habibollahi", "بزرگراه شهید حبیب‌اللهی", 32.6350839, 51.6271786, 32.6235237, 51.6172508, 2.0 * 60,
                "میرزا کوچک‌خان تا میثمی (شمال به جنوب)"),
        )

        /** The working 5.5.6 query contract; no waypoint/alternative parameters. */
        fun directionUrl(c: TrafficCorridor): String =
            "https://api.neshan.org/v4/direction?type=car&origin=${c.originLat},${c.originLng}&destination=${c.destLat},${c.destLng}"

        // Keep the 5.5.6 parser: usable leg durations/distances do not depend on
        // overview_polyline, its encoding, snapping or an app-defined road trace.
        /**
         * Normal travel time for routes the user added without one (`referenceSec` 0 = automatic), from the route
         * length Neshan returns: city streets ~35 km/h, ring roads ~50 km/h, intercity ~75 km/h (no traffic).
         */
        fun autoReferenceSec(meters: Double): Double {
            val kmh = when { meters <= 10_000 -> 35.0; meters <= 30_000 -> 50.0; else -> 75.0 }
            return (meters / (kmh / 3.6)).coerceAtLeast(60.0)
        }

        fun parse(body: String, referenceSec: Double): RouteStatus {
            require(body.length <= 128 * 1024 && referenceSec >= 0 && referenceSec.isFinite())
            val legs = JSONObject(body).getJSONArray("routes").getJSONObject(0).getJSONArray("legs")
            require(legs.length() in 1..100)
            var seconds = 0.0
            var meters = 0.0
            for (i in 0 until legs.length()) {
                val leg = legs.getJSONObject(i)
                seconds += leg.getJSONObject("duration").getDouble("value")
                meters += leg.getJSONObject("distance").getDouble("value")
            }
            require(seconds.isFinite() && seconds > 0 && meters.isFinite() && meters >= 0)
            val reference = if (referenceSec > 0) referenceSec else {
                require(meters > 0)
                autoReferenceSec(meters)
            }
            val ratio = seconds / reference
            val level = when { ratio < 1.25 -> TrafficLevel.SMOOTH; ratio < 1.7 -> TrafficLevel.MODERATE; else -> TrafficLevel.HEAVY }
            val label = when (level) { TrafficLevel.SMOOTH -> "روان"; TrafficLevel.MODERATE -> "نیمه‌سنگین"; TrafficLevel.HEAVY -> "سنگین" }
            return RouteStatus(level, label, "حدود ${(seconds / 60).toInt()} دقیقه · ${String.format(Locale.US, "%.1f", meters / 1000)} کیلومتر")
        }
    }
}
