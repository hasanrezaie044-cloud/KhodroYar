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
            val reference = o.getDouble("referenceSec").also { require(it.isFinite() && it > 0 && it <= 24 * 3600) { "زمان مرجع مسیر ترافیک پشتیبان معتبر نیست" } }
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
