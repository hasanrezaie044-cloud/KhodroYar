package com.khodroyar.app.traffic

import com.khodroyar.app.traffic.TrafficRoutes.toCorridor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Round 9: deletable routes, backup format and alert lines only for routes that still exist. */
class TrafficRoutesTest {
    @Test fun defaultsAreExactlyTheSixBuiltInCorridors() {
        val rows = TrafficRoutes.defaults(now = 7L)
        assertEquals(TrafficRepository.CORRIDORS.map { it.id }, rows.map { it.id })
        assertTrue(rows.all { it.builtin && it.createdAt == 7L })
        assertEquals((0 until 6).toList(), rows.map { it.sortOrder })
        // Round trip to the network model keeps the exact coordinates (the URLs stay the 5.x ones).
        assertEquals(TrafficRepository.CORRIDORS, rows.map { it.toCorridor() })
    }

    @Test fun backupRoundTripIncludingAnEmptyList() {
        val rows = TrafficRoutes.defaults(now = 1L).drop(2).map { if (it.id == "keshvari") it.copy(title = "مسیر خانه (شرق ← غرب)", builtin = false) else it }
        assertEquals(rows, TrafficRoutes.parse(JSONArray(TrafficRoutes.toJson(rows))))
        assertTrue("all routes deleted is a valid state", TrafficRoutes.parse(JSONArray(TrafficRoutes.toJson(emptyList()))).isEmpty())
    }

    @Test fun anyInvalidRowRejectsTheWholeArray() {
        fun row(edit: JSONObject.() -> Unit) = JSONArray(TrafficRoutes.toJson(TrafficRoutes.defaults().take(1))).getJSONObject(0).apply(edit)
        val bad = listOf(
            row { put("id", "../x") }, row { put("title", " ") }, row { put("originLat", 91.0) },
            row { put("destLng", Double.NaN.toString()) }, row { put("referenceSec", 0) }, row { remove("destLat") },
        )
        for (b in bad) {
            val array = JSONArray().put(TrafficRoutes.defaults()[1].let { JSONArray(TrafficRoutes.toJson(listOf(it))).getJSONObject(0) }).put(b)
            try { TrafficRoutes.parse(array); fail("must reject $b") } catch (e: Exception) { }
        }
        val dup = JSONArray(TrafficRoutes.toJson(TrafficRoutes.defaults().take(1) + TrafficRoutes.defaults().take(1)))
        try { TrafficRoutes.parse(dup); fail("duplicate ids") } catch (e: IllegalArgumentException) { }
    }

    @Test fun renameKeepsTheDirectionAndRejectsEmptyOrTooLongNames() {
        val title = "اتوبان ذوب‌آهن (مبارکه ← اصفهان)"
        assertEquals("اتوبان ذوب‌آهن" to "مبارکه ← اصفهان", TrafficRoutes.split(title))
        assertEquals("مسیر کار (مبارکه ← اصفهان)", TrafficRoutes.renamed(title, "  مسیر   کار "))
        assertNull(TrafficRoutes.renamed(title, "   "))
        assertNull(TrafficRoutes.renamed(title, "x".repeat(TrafficRoutes.MAX_TITLE + 1)))
        assertNull(TrafficRoutes.renamed(title, "نام (جهت)"))
        assertEquals("بدون جهت", TrafficRoutes.renamed("قدیمی", "بدون جهت"))
    }

    @Test fun deletingARoutePrunesItsLastLevel() {
        val json = TrafficLevels.toJson(mapOf("shiraz" to "HEAVY", "zobahan" to "SMOOTH"))
        assertEquals(mapOf("shiraz" to "HEAVY"), TrafficLevels.parse(TrafficRoutes.prunedLevels(json, setOf("shiraz", "kharrazi"))))
        assertEquals("", TrafficRoutes.prunedLevels(json, emptySet()))
        assertEquals(emptyMap<String, String>(), TrafficLevels.parse("not json"))
    }

    @Test fun alertLinesOnlyForExistingRoutesThatGotWorse() {
        val routes = TrafficRoutes.defaults().filter { it.id != "zobahan" }.map { it.toCorridor() }
        val previous = mapOf("shiraz" to "SMOOTH", "kharrazi" to "HEAVY", "keshvari" to "SMOOTH")
        val now = mapOf("shiraz" to "HEAVY", "zobahan" to "HEAVY", "kharrazi" to "HEAVY", "keshvari" to "MODERATE")
        val lines = TrafficLevels.worsened(routes, previous, now)
        assertEquals(2, lines.size)
        assertTrue(lines[0].endsWith(": سنگین")); assertTrue(lines[1].endsWith(": نیمه‌سنگین"))
        assertTrue("a deleted route never alerts", lines.none { it.contains("ذوب‌آهن") })
        assertTrue(TrafficLevels.worsened(emptyList(), previous, now).isEmpty())
    }

    @Test fun scheduleIsEveryFourHours() {
        assertEquals(4L, com.khodroyar.app.notifications.TrafficSchedule.INTERVAL_HOURS)
    }
}
