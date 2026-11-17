package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MatchDensityTest {
    private val utc = ZoneId.of("UTC")
    private fun fx(id: Long, iso: String, fc: SharedForecast? = null, home: String = "Arsenal", away: String = "Chelsea") =
        FixtureWithForecast(id, iso, "Premier League", home, away, fc)
    private fun sf(h: Double?, d: Double?, a: Double?) = SharedForecast(1, "blend", h, d, a, 0.5, 0.5)

    @Test fun densityDefaultsToCompactAndUnknownFallsBack() {
        assertEquals(MatchDensity.COMPACT, MatchDensity.fromName(null))
        assertEquals(MatchDensity.COMPACT, MatchDensity.fromName("TINY"))
        assertEquals(MatchDensity.COMFORTABLE, MatchDensity.fromName("COMFORTABLE"))
    }

    @Test fun densityPersistsThroughTheKeyValueSeam() {
        val map = HashMap<String, String>()
        val kv = object : StringKv {
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { map[key] = value }
        }
        assertEquals(MatchDensity.COMPACT, MatchDensityPref(kv).load())
        MatchDensityPref(kv).save(MatchDensity.COMFORTABLE)
        assertEquals(MatchDensity.COMFORTABLE, MatchDensityPref(kv).load())
        MatchDensityPref(kv).save(MatchDensity.COMPACT)
        assertEquals(MatchDensity.COMPACT, MatchDensityPref(kv).load())
    }

    @Test fun groupsByLocalDaySortedWithUnreadableLast() {
        val list = listOf(
            fx(3, "2026-11-19T20:00:00+00:00"),
            fx(1, "2026-11-18T15:00:00+00:00"),
            fx(9, "soon"),
            fx(2, "2026-11-18T12:30:00+00:00"),
            fx(4, "2026-11-18T23:30:00-05:00"), // 04:30 UTC on the 19th
        )
        val g = MatchRowText.byDay(list, utc)
        assertEquals(listOf(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 19), null), g.map { it.date })
        assertEquals(listOf(2L, 1L), g[0].items.map { it.id })
        assertEquals(listOf(4L, 3L), g[1].items.map { it.id })
        assertEquals(listOf(9L), g[2].items.map { it.id })
        assertEquals(emptyList<DayGroup>(), MatchRowText.byDay(emptyList(), utc))
    }

    @Test fun dayLabelsAndCounts() {
        val today = LocalDate.of(2026, 11, 18)
        assertEquals("Today", MatchRowText.dayLabel(today, today))
        assertEquals("Tomorrow", MatchRowText.dayLabel(today.plusDays(1), today))
        assertEquals("Sat 21 Nov", MatchRowText.dayLabel(LocalDate.of(2026, 11, 21), today))
        assertEquals("Date to be confirmed", MatchRowText.dayLabel(null, today))
        assertEquals("1 match", MatchRowText.count(1)); assertEquals("7 matches", MatchRowText.count(7))
    }

    @Test fun timeUsesTheGivenZone() {
        assertEquals("15:00", MatchRowText.time("2026-11-18T15:00:00+00:00", utc))
        assertEquals("16:00", MatchRowText.time("2026-11-18T15:00:00+00:00", ZoneId.of("Europe/Berlin")))
        assertEquals("soon", MatchRowText.time("soon", utc))
    }

    @Test fun favouriteIsTheLargestWithOrderedTies() {
        assertEquals(Favourite("Home", 52), MatchRowText.favourite(sf(0.52, 0.26, 0.22)))
        assertEquals(Favourite("Away", 41), MatchRowText.favourite(sf(0.30, 0.29, 0.41)))
        assertEquals(Favourite("Draw", 36), MatchRowText.favourite(sf(0.32, 0.36, 0.32)))
        assertEquals(Favourite("Home", 40), MatchRowText.favourite(sf(0.40, 0.40, 0.20)))
        assertEquals(Favourite("Draw", 30), MatchRowText.favourite(sf(null, 0.30, Double.NaN)))
        assertNull(MatchRowText.favourite(sf(null, null, null)))
        assertNull(MatchRowText.favourite(null))
        assertEquals("Home 52%", MatchRowText.favouriteText(sf(0.52, 0.26, 0.22)))
        assertEquals("No forecast", MatchRowText.favouriteText(null))
    }

    @Test fun spokenRowSentence() {
        assertEquals(
            "Arsenal v Chelsea, kickoff 15:00, Shared forecast: Arsenal to win, 52 percent",
            MatchRowText.spoken(fx(1, "x", sf(0.52, 0.26, 0.22)), "15:00"),
        )
        assertEquals(true, MatchRowText.spoken(fx(1, "x", sf(0.3, 0.4, 0.3)), "15:00").endsWith("draw, 40 percent"))
        assertEquals(true, MatchRowText.spoken(fx(1, "x", null), "15:00").endsWith("No forecast yet"))
    }

    @Test fun largeTextStacksTheForecastUnderTheTeams() {
        assertFalse(MatchRowText.stackedForecast(1.0f, 412))
        assertFalse(MatchRowText.stackedForecast(1.15f, 360))
        assertTrue(MatchRowText.stackedForecast(1.3f, 412))
        assertTrue(MatchRowText.stackedForecast(2.0f, 412))
        assertTrue(MatchRowText.stackedForecast(1.0f, 320))
    }

    @Test fun newWordingIsPlainAndHasNoBannedWords() {
        val all = listOf(
            MatchRowText.NO_FORECAST, MatchRowText.UNDATED, MatchRowText.SHOW_BOTH, MatchRowText.HIDE_BOTH, MatchRowText.OPEN_MATCH,
            MatchRowText.FILTER_LABEL, MatchDensity.COMPACT.blurb, MatchDensity.COMFORTABLE.blurb,
        )
        all.forEach { s ->
            assertTrue(s, s.length <= 160)
            listOf("value", "edge", "tail mass", "blend", "kind").forEach { w -> assertFalse("$s / $w", s.lowercase().split(Regex("\\W+")).contains(w)) }
        }
    }

    @Test fun rowAlwaysCarriesTimeAndBothTeams() {
        listOf(null, sf(0.5, 0.3, 0.2), sf(0.2, 0.3, 0.5), sf(0.3, 0.4, 0.3), sf(null, null, null)).forEach { fc ->
            val t = MatchRowText.rowTexts(fx(1, "2026-11-18T15:00:00+00:00", fc), utc)
            assertEquals("15:00", t.time); assertEquals("Arsenal", t.home); assertEquals("Chelsea", t.away)
            assertTrue(MatchRowText.spoken(fx(1, "2026-11-18T15:00:00+00:00", fc), t.time).startsWith("Arsenal v Chelsea, kickoff 15:00"))
        }
        val t = MatchRowText.rowTexts(fx(1, "2026-11-18T15:00:00+00:00", sf(0.2, 0.3, 0.5)), utc)
        assertEquals("Chelsea", t.favouriteName); assertEquals("50%", t.percent)
        assertEquals("Draw", MatchRowText.rowTexts(fx(1, "x", sf(0.3, 0.4, 0.3)), utc).favouriteName)
        assertNull(MatchRowText.rowTexts(fx(1, "x", null), utc).percent)
    }

    @Test fun teamColumnKeepsRoomOnNarrowPhones() {
        listOf(360, 392, 412, 450).forEach { w ->
            assertTrue("$w", MatchRowText.teamColumnDp(w, false) >= MatchRowText.MIN_TEAM_DP)
        }
        assertTrue(MatchRowText.teamColumnDp(320, true) >= MatchRowText.MIN_TEAM_DP)
    }
}
