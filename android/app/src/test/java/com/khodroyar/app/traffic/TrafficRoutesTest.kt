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
            row { put("destLng", Double.NaN.toString()) }, row { put("referenceSec", -1) }, row { remove("destLat") },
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
    // ------------------------------------------------------------------ 6.4.0 «مسیر جدید»

    @Test fun pointsAreReadFromTypedPersianAndPastedLinkFormats() {
        val p = 32.6539 to 51.666
        fun near(x: Pair<Double, Double>?) = x != null && Math.abs(x.first - p.first) < 1e-6 && Math.abs(x.second - p.second) < 1e-6
        assertTrue(near(TrafficRoutes.parsePoint("32.6539, 51.666")))
        assertTrue(near(TrafficRoutes.parsePoint(" 32.6539 51.666 ")))
        assertTrue("swapped lng/lat is unambiguous in Iran", near(TrafficRoutes.parsePoint("51.666,32.6539")))
        assertTrue(near(TrafficRoutes.parsePoint("۳۲٫۶۵۳۹، ۵۱٫۶۶۶")))
        assertTrue(near(TrafficRoutes.parsePoint("geo:32.6539,51.666?z=15")))
        assertTrue(near(TrafficRoutes.parsePoint("https://www.google.com/maps/@32.6539,51.666,15z")))
        assertTrue(near(TrafficRoutes.parsePoint("https://www.google.com/maps?q=32.6539%2C51.666")))
        assertTrue(near(TrafficRoutes.parsePoint("https://www.openstreetmap.org/#map=16/32.6539/51.666")))
        assertTrue(near(TrafficRoutes.parsePoint("https://neshan.org/maps/@?lat=32.6539&lng=51.666&zoom=15")))
        for (bad in listOf("", "abc", "48.85, 2.35", "32.6539", "32.6, 51.6, 12", "NaN, NaN", "تهران", "91, 200"))
            assertNull(bad, TrafficRoutes.parsePoint(bad))
    }

    @Test fun aValidNewRouteGetsAUniqueNonBuiltInIdAndGoesLast() {
        val existing = TrafficRoutes.defaults(1L)
        val r = TrafficRoutes.newRoute("  خانه   تا کار ", "خانه ← کار", "32.6539, 51.666", "32.6150, 51.5750", "", existing, now = 5L)
        r as TrafficRoutes.NewRoute.Ok
        val e = r.entity
        assertEquals("خانه تا کار (خانه ← کار)", e.title)
        assertEquals("خانه تا کار" to "خانه ← کار", TrafficRoutes.split(e.title))
        assertTrue(e.id.startsWith("u-") && e.id !in TrafficRepository.CORRIDORS.map { it.id })
        assertEquals(0.0, e.referenceSec, 0.0)
        assertFalse(e.builtin)
        assertEquals(existing.maxOf { it.sortOrder } + 1, e.sortOrder)
        assertEquals(5L, e.createdAt)
        // It survives a backup round trip (referenceSec 0 = automatic).
        assertEquals(listOf(e), TrafficRoutes.parse(JSONArray(TrafficRoutes.toJson(listOf(e)))))
        val timed = TrafficRoutes.newRoute("x", "", "32.6539, 51.666", "32.6150, 51.5750", "۲۵", existing) as TrafficRoutes.NewRoute.Ok
        assertEquals(1500.0, timed.entity.referenceSec, 0.0)
        assertEquals("x", timed.entity.title)
    }

    @Test fun invalidNewRoutesAreRejectedWithAPersianReason() {
        val existing = TrafficRoutes.defaults(1L)
        val a = "32.6539, 51.666"; val b = "32.6150, 51.5750"
        fun bad(r: TrafficRoutes.NewRoute) = assertTrue(r.toString(), r is TrafficRoutes.NewRoute.Invalid && r.messageFa.isNotBlank())
        bad(TrafficRoutes.newRoute(" ", "", a, b, "", existing))
        bad(TrafficRoutes.newRoute("x(y)", "", a, b, "", existing))
        bad(TrafficRoutes.newRoute("x".repeat(TrafficRoutes.MAX_TITLE + 1), "", a, b, "", existing))
        bad(TrafficRoutes.newRoute("x", "", "", b, "", existing))
        bad(TrafficRoutes.newRoute("x", "", a, "48.85, 2.35", "", existing))
        bad(TrafficRoutes.newRoute("x", "", a, "32.6540, 51.6661", "", existing)) // ~15 m apart
        bad(TrafficRoutes.newRoute("x", "", a, "27.18, 56.27", "", existing)) // Bandar Abbas, > 400 km
        assertTrue("Isfahan → Tehran (~340 km) is allowed",
            TrafficRoutes.newRoute("x", "", a, "35.6892, 51.3890", "", existing) is TrafficRoutes.NewRoute.Ok)
        bad(TrafficRoutes.newRoute("x", "", a, b, "0", existing))
        bad(TrafficRoutes.newRoute("x", "", a, b, "abc", existing))
        val zob = TrafficRoutes.split(existing.first { it.id == "zobahan" }.title)
        bad(TrafficRoutes.newRoute(zob.first, zob.second, a, b, "", existing))
        val full = (0 until TrafficRoutes.MAX_ROUTES).map { existing[0].copy(id = "r$it", title = "r$it") }
        bad(TrafficRoutes.newRoute("x", "", a, b, "", full))
    }

    @Test fun theNeshanLinkCarriesOnlyTheTwoFixedEnds() {
        val zob = TrafficRepository.CORRIDORS.first { it.id == "zobahan" }
        assertEquals("https://nshn.ir/?origin=32.3461,51.5211&destination=32.6539,51.666&vehicle=d", TrafficRoutes.neshanLink(zob))
    }
}
