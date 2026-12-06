package com.khodroyar.app.traffic

import com.khodroyar.app.data.db.TrafficRouteEntity
import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's route list (Room `traffic_routes`, DB v10) and its pure helpers.
 *
 * [TrafficRepository.CORRIDORS] stays the immutable built-in catalogue. It is only read to seed a new or upgraded
 * database once, and by the explicit, confirmed «بازگردانی مسیرهای پیش‌فرض». Everything that checks traffic
 * (screen, background worker, assistant tool, automation rule) works on the routes that currently exist.
 */
object TrafficRoutes {
    const val MAX_ROUTES = 50
    const val MAX_TITLE = 80
    private val ID = Regex("[A-Za-z0-9_-]{1,40}")

    fun defaults(now: Long = System.currentTimeMillis()): List<TrafficRouteEntity> =
        TrafficRepository.CORRIDORS.mapIndexed { index, c ->
            TrafficRouteEntity(c.id, c.title, c.coverageFa, c.originLat, c.originLng, c.destLat, c.destLng, c.referenceSec,
                builtin = true, sortOrder = index, createdAt = now)
        }

    fun TrafficRouteEntity.toCorridor() = TrafficCorridor(id, title, originLat, originLng, destLat, destLng, referenceSec, coverage)

    /** «اتوبان ذوب‌آهن (مبارکه ← اصفهان)» → name and direction. */
    fun split(title: String): Pair<String, String> {
        val open = title.indexOf('(')
        return if (open > 0 && title.endsWith(")")) title.substring(0, open).trim() to title.substring(open + 1, title.length - 1).trim()
        else title.trim() to ""
    }

    /** Rename keeps the direction in parentheses; null when the new name is empty or too long. */
    fun renamed(oldTitle: String, newName: String): String? {
        val name = newName.replace(Regex("\\s+"), " ").trim()
        if (name.isEmpty() || name.length > MAX_TITLE || name.contains('(') || name.contains(')')) return null
        val direction = split(oldTitle).second
        return if (direction.isBlank()) name else "$name ($direction)"
    }

    /** Last known levels without the given routes (used on delete and after a restore). */
    fun prunedLevels(json: String, keep: Set<String>): String {
        val levels = TrafficLevels.parse(json).filterKeys { it in keep }
        return if (levels.isEmpty()) "" else TrafficLevels.toJson(levels)
    }

    // ------------------------------------------------------------------ new route («مسیر جدید»)

    /** Neshan's own coverage is Iran; a point outside this box is almost certainly a typo or swapped lat/lng. */
    private val IRAN_LAT = 24.0..40.5
    private val IRAN_LNG = 43.5..63.5
    const val MIN_DISTANCE_M = 150.0
    const val MAX_DISTANCE_M = 400_000.0

    private val NUMBER = Regex("""[-+]?\d{1,3}(?:\.\d+)?""")

    /**
     * A point typed or pasted by the user: «32.6539, 51.6660», Persian digits («۳۲٫۶۵ ، ۵۱٫۶۶»), `geo:` URIs and links
     * from Neshan (`lat=…&lng=…`), Google Maps (`@lat,lng` / `q=lat,lng`) or OpenStreetMap (`#map=z/lat/lng`).
     * Returns (lat, lng) inside Iran, or null.
     */
    fun parsePoint(raw: String): Pair<Double, Double>? {
        val text = raw.trim().take(2048).map { c ->
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                '٫' -> '.'
                '،', '٬' -> ','
                else -> c
            }
        }.joinToString("")
        if (text.isEmpty()) return null
        fun ok(lat: Double?, lng: Double?) = if (lat != null && lng != null && lat in IRAN_LAT && lng in IRAN_LNG) lat to lng else null
        Regex("""[?&](?:lat|latitude)=([-\d.]+).*?[?&](?:lng|lon|long|longitude)=([-\d.]+)""").find(text)?.let {
            return ok(it.groupValues[1].toDoubleOrNull(), it.groupValues[2].toDoubleOrNull())
        }
        Regex("""#map=\d+(?:\.\d+)?/([-\d.]+)/([-\d.]+)""").find(text)?.let {
            return ok(it.groupValues[1].toDoubleOrNull(), it.groupValues[2].toDoubleOrNull())
        }
        Regex("""(?:@|[?&](?:q|ll|query|destination|origin)=|geo:)\s*([-\d.]+)\s*(?:,|%2C)\s*([-\d.]+)""", RegexOption.IGNORE_CASE).find(text)?.let {
            return ok(it.groupValues[1].toDoubleOrNull(), it.groupValues[2].toDoubleOrNull())
        }
        // Plain «lat, lng» (or «lat lng»); accept «lng, lat» only when it is unambiguous for Iran.
        val numbers = NUMBER.findAll(text).map { it.value.toDouble() }.toList()
        if (numbers.size != 2 || !Regex("""^[\s\d.,+\-()]+$""").matches(text)) return null
        return ok(numbers[0], numbers[1]) ?: ok(numbers[1], numbers[0])
    }

    fun format(point: Pair<Double, Double>): String =
        String.format(java.util.Locale.US, "%.6f, %.6f", point.first, point.second)

    /** Great-circle distance in metres. */
    fun distanceMeters(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.first - a.first)
        val dLng = Math.toRadians(b.second - a.second)
        val h = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(a.first)) * Math.cos(Math.toRadians(b.first)) * Math.sin(dLng / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(h.coerceIn(0.0, 1.0)))
    }

    sealed interface NewRoute {
        data class Ok(val entity: TrafficRouteEntity) : NewRoute
        data class Invalid(val messageFa: String) : NewRoute
    }

    /**
     * Validates the «مسیر جدید» form. [minutes] blank = automatic reference (from the route length Neshan returns).
     * The id is random and never one of the built-in ids, so «بازگردانی پیش‌فرض‌ها» can never overwrite it.
     */
    fun newRoute(name: String, direction: String, origin: String, destination: String, minutes: String,
        existing: List<TrafficRouteEntity>, now: Long = System.currentTimeMillis()): NewRoute {
        val cleanName = name.replace(Regex("\\s+"), " ").trim()
        val cleanDirection = direction.replace(Regex("\\s+"), " ").trim()
        if (cleanName.isEmpty()) return NewRoute.Invalid("نام مسیر را بنویسید")
        if (cleanName.length > MAX_TITLE || cleanName.contains('(') || cleanName.contains(')'))
            return NewRoute.Invalid("نام مسیر حداکثر $MAX_TITLE نویسه و بدون پرانتز باشد")
        if (cleanDirection.length > 60 || cleanDirection.contains('(') || cleanDirection.contains(')'))
            return NewRoute.Invalid("جهت حداکثر ۶۰ نویسه و بدون پرانتز باشد")
        val o = parsePoint(origin) ?: return NewRoute.Invalid("ابتدای مسیر معتبر نیست؛ مختصات داخل ایران مثل 32.6539, 51.6660")
        val d = parsePoint(destination) ?: return NewRoute.Invalid("انتهای مسیر معتبر نیست؛ مختصات داخل ایران مثل 32.6539, 51.6660")
        val distance = distanceMeters(o, d)
        if (distance < MIN_DISTANCE_M) return NewRoute.Invalid("ابتدا و انتهای مسیر خیلی نزدیک‌اند")
        if (distance > MAX_DISTANCE_M) return NewRoute.Invalid("مسیر بیش از ۴۰۰ کیلومتر است")
        val reference = if (minutes.isBlank()) 0.0 else {
            val m = minutes.trim().map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else if (c == '٫') '.' else c }.joinToString("").toDoubleOrNull()
            if (m == null || !m.isFinite() || m < 1 || m > 600) return NewRoute.Invalid("زمان عادی را بین ۱ تا ۶۰۰ دقیقه بنویسید یا خالی بگذارید")
            m * 60
        }
        if (existing.size >= MAX_ROUTES) return NewRoute.Invalid("حداکثر $MAX_ROUTES مسیر")
        val title = if (cleanDirection.isEmpty()) cleanName else "$cleanName ($cleanDirection)"
        if (existing.any { it.title == title }) return NewRoute.Invalid("مسیری با همین نام و جهت وجود دارد")
        val builtin = TrafficRepository.CORRIDORS.map { it.id }.toSet()
        var id: String
        do { id = "u-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12) } while (id in builtin || existing.any { it.id == id })
        return NewRoute.Ok(TrafficRouteEntity(id, title, "", o.first, o.second, d.first, d.second, reference,
            builtin = false, sortOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1, createdAt = now))
    }

    /**
     * Opens the route in the Neshan app (or neshan.org when the app is not installed) with its live traffic —
     * Neshan's documented public link; no key, no request from this app.
     */
    fun neshanLink(c: TrafficCorridor): String =
        "https://nshn.ir/?origin=${c.originLat},${c.originLng}&destination=${c.destLat},${c.destLng}&vehicle=d"

    fun neshanLink(lat1: Double, lng1: Double, lat2: Double, lng2: Double): String =
        "https://nshn.ir/?origin=$lat1,$lng1&destination=$lat2,$lng2&vehicle=d"

    // ------------------------------------------------------------------ backup («trafficRoutes»)

    fun toJson(rows: List<TrafficRouteEntity>): String = JSONArray(rows.map { r ->
        JSONObject().put("id", r.id).put("title", r.title).put("coverage", r.coverage)
            .put("originLat", r.originLat).put("originLng", r.originLng).put("destLat", r.destLat).put("destLng", r.destLng)
            .put("referenceSec", r.referenceSec).put("builtin", r.builtin).put("sortOrder", r.sortOrder).put("createdAt", r.createdAt)
    }).toString()

    /**
     * Strict parse of a backup's `trafficRoutes` array. Any invalid row rejects the whole restore BEFORE anything is
     * cleared. An empty array is valid and means "the user had deleted every route".
     */
    fun parse(array: JSONArray): List<TrafficRouteEntity> {
        require(array.length() <= MAX_ROUTES) { "تعداد مسیرهای ترافیک پشتیبان بیش از حد مجاز است" }
        val rows = (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val id = o.getString("id")
            val title = o.getString("title").trim()
            val coverage = o.optString("coverage", "")
            fun coord(k: String, range: ClosedFloatingPointRange<Double>) = o.getDouble(k).also { require(it.isFinite() && it in range) { "مختصات مسیر ترافیک پشتیبان معتبر نیست" } }
            require(ID.matches(id) && title.isNotEmpty() && title.length <= MAX_TITLE + 64 && coverage.length <= 200) { "مسیر ترافیک پشتیبان معتبر نیست" }
            val reference = o.getDouble("referenceSec").also { require(it.isFinite() && it >= 0 && it <= 24 * 3600) { "زمان مرجع مسیر ترافیک پشتیبان معتبر نیست" } }
            TrafficRouteEntity(id, title, coverage, coord("originLat", -90.0..90.0), coord("originLng", -180.0..180.0),
                coord("destLat", -90.0..90.0), coord("destLng", -180.0..180.0), reference,
                builtin = o.optBoolean("builtin", false), sortOrder = o.optInt("sortOrder", i), createdAt = o.optLong("createdAt", 0L))
        }
        require(rows.map { it.id }.toSet().size == rows.size) { "شناسهٔ تکراری در مسیرهای ترافیک پشتیبان" }
        return rows
    }
}

/** Last stored level per route id («SMOOTH»/«MODERATE»/«HEAVY»), kept in settings as a small JSON object. */
object TrafficLevels {
    fun parse(json: String): Map<String, String> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    fun toJson(levels: Map<String, String>): String = JSONObject(levels).toString()

    /**
     * Alert lines for routes that got worse (into MODERATE or HEAVY) since the last SUCCESSFUL check. Unchanged
     * 5.x rule; [routes] is the current list, so a deleted route can never produce a line.
     */
    fun worsened(routes: List<TrafficCorridor>, previous: Map<String, String>, now: Map<String, String>): List<String> =
        routes.mapNotNull { c ->
            val level = now[c.id] ?: return@mapNotNull null
            val was = previous[c.id]
            when {
                level == "HEAVY" && was != "HEAVY" -> "${c.title}: سنگین"
                level == "MODERATE" && was != "MODERATE" && was != "HEAVY" -> "${c.title}: نیمه‌سنگین"
                else -> null
            }
        }
}
