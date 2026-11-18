package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CompetitionOrderTest {
    private val utc = ZoneId.of("UTC")
    private fun info(name: String, code: String? = null, key: String? = null, order: Int? = null) = ServerCompetition(name, code, key, "in", order)
    private fun fx(id: Long, iso: String, comp: String, order: Int? = null, code: String? = null, key: String? = null) =
        FixtureWithForecast(id, iso, comp, "H$id", "A$id", null, competitionInfo = info(comp, code, key, order))
    private fun names(g: List<CompetitionOrder.CompGroup>) = g.map { it.name }

    private val ownerOrder = listOf(
        "LaLiga", "Premier League", "Serie A", "Bundesliga", "Ligue 1", "Primeira Liga", "Eredivisie", "Belgian Pro League",
        "Turkish Super Lig", "Greek Super League", "Romanian SuperLiga",
    )

    @Test fun builtInFallbackFollowsTheOwnerList() {
        assertEquals((1..11).toList(), ownerOrder.map { CompetitionOrder.orderOf(info(it), it) })
        assertEquals(-3, CompetitionOrder.orderOf(info("UEFA Champions League"), "UEFA Champions League"))
        assertEquals(-2, CompetitionOrder.orderOf(info("UEFA Europa League"), "UEFA Europa League"))
        assertEquals(-1, CompetitionOrder.orderOf(info("UEFA Conference League"), "UEFA Conference League"))
        assertEquals(20, CompetitionOrder.orderOf(info("Danish Superliga"), "Danish Superliga"))
        assertEquals(20, CompetitionOrder.orderOf(null, "Something New"))
    }

    @Test fun fallbackAlsoRecognisesCodesOddsKeysAliasesAndAccents() {
        assertEquals(1, CompetitionOrder.orderOf(info("Primera", code = "PD"), "Primera"))
        assertEquals(2, CompetitionOrder.orderOf(info("EPL", key = "soccer_epl"), "EPL"))
        assertEquals(-3, CompetitionOrder.orderOf(info("Champions Cup", code = "CL"), "Champions Cup"))
        assertEquals(8, CompetitionOrder.orderOf(info("Jupiler Pro League"), "Jupiler Pro League"))
        assertEquals(9, CompetitionOrder.orderOf(info("Süper Lig"), "Süper Lig"))
        assertEquals(-1, CompetitionOrder.orderOf(info("x", key = "soccer_uefa_europa_conference_league"), "x"))
        assertEquals(7, CompetitionOrder.orderOf(null, "  EREDIVISIE "))
    }

    @Test fun theServerDisplayOrderWinsWhenPresent() {
        assertEquals(15, CompetitionOrder.orderOf(info("LaLiga", order = 15), "LaLiga"))
        assertEquals(1, CompetitionOrder.orderOf(info("Some League", order = 1), "Some League"))
        assertEquals(-3, CompetitionOrder.orderOf(info("UEFA Champions League", order = -3), "UEFA Champions League"))
    }

    @Test fun defaultOrderInsideADayThenOthersAlphabetically() {
        val day = "2026-11-21T"
        val list = listOf(
            fx(1, day + "20:00:00+00:00", "Zebra League"), fx(2, day + "19:00:00+00:00", "Romanian SuperLiga"),
            fx(3, day + "18:00:00+00:00", "Greek Super League"), fx(4, day + "17:00:00+00:00", "Turkish Super Lig"),
            fx(5, day + "16:00:00+00:00", "Belgian Pro League"), fx(6, day + "15:00:00+00:00", "Eredivisie"),
            fx(7, day + "14:00:00+00:00", "Primeira Liga"), fx(8, day + "13:00:00+00:00", "Ligue 1"),
            fx(9, day + "12:00:00+00:00", "Bundesliga"), fx(10, day + "11:00:00+00:00", "Serie A"),
            fx(11, day + "10:00:00+00:00", "Premier League"), fx(12, day + "09:00:00+00:00", "LaLiga"),
            fx(13, day + "08:00:00+00:00", "Allsvenskan"), fx(14, day + "07:00:00+00:00", "Danish Superliga"),
        )
        val g = CompetitionOrder.byDayAndCompetition(list, utc).single().comps
        assertEquals(ownerOrder + listOf("Allsvenskan", "Danish Superliga", "Zebra League"), names(g))
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 20, 20, 20), g.map { it.order })
    }

    @Test fun europeanCupsAreFirstOnlyOnDaysTheyArePlayed() {
        val tue = "2026-11-24T"; val wed = "2026-11-25T"; val sat = "2026-11-28T"
        val list = listOf(
            fx(1, tue + "20:00:00+00:00", "LaLiga"), fx(2, tue + "20:00:00+00:00", "UEFA Conference League"),
            fx(3, tue + "20:00:00+00:00", "UEFA Champions League"), fx(4, tue + "20:00:00+00:00", "Premier League"),
            fx(5, tue + "18:00:00+00:00", "UEFA Europa League"), fx(6, tue + "18:00:00+00:00", "Allsvenskan"),
            fx(7, wed + "20:00:00+00:00", "Serie A"), fx(8, wed + "20:00:00+00:00", "Bundesliga"),
            fx(9, sat + "15:00:00+00:00", "Premier League"), fx(10, sat + "15:00:00+00:00", "LaLiga"),
        )
        val days = CompetitionOrder.byDayAndCompetition(list, utc)
        assertEquals(listOf(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 28)), days.map { it.date })
        assertEquals(
            listOf("UEFA Champions League", "UEFA Europa League", "UEFA Conference League", "LaLiga", "Premier League", "Allsvenskan"),
            names(days[0].comps),
        )
        assertTrue(days[0].comps.take(3).all { CompetitionOrder.isEuropeanCup(it.order) })
        assertEquals(listOf("Serie A", "Bundesliga"), names(days[1].comps))
        assertEquals(listOf("LaLiga", "Premier League"), names(days[2].comps))
        assertFalse(days[1].comps.any { CompetitionOrder.isEuropeanCup(it.order) })
    }

    @Test fun serverOrderReplacesTheBuiltInOrderAndMissingValuesFallBack() {
        val iso = "2026-11-21T15:00:00+00:00"
        val list = listOf(
            fx(1, iso, "LaLiga", order = 5), fx(2, iso, "Premier League", order = 2), fx(3, iso, "Serie A"), // no server number: built-in 3
            fx(4, iso, "UEFA Champions League", order = -3), fx(5, iso, "Some Cup", order = 1),
        )
        assertEquals(listOf("UEFA Champions League", "Some Cup", "Premier League", "Serie A", "LaLiga"), names(CompetitionOrder.group(list)))
    }

    @Test fun insideACompetitionMatchesAreInKickoffOrderThenId() {
        val list = listOf(
            fx(3, "2026-11-21T20:00:00+00:00", "LaLiga"), fx(2, "2026-11-21T15:00:00+00:00", "LaLiga"),
            fx(5, "2026-11-21T15:00:00+00:00", "LaLiga"), fx(4, "2026-11-21T12:00:00+00:00", "LaLiga"),
        )
        val g = CompetitionOrder.group(list).single()
        assertEquals(listOf(4L, 2L, 5L, 3L), g.items.map { it.id })
    }

    @Test fun namesDifferingOnlyInCaseOrSpacesFormOneGroupAndBlankNamesAreGrouped() {
        val iso = "2026-11-21T15:00:00+00:00"
        val g = CompetitionOrder.group(listOf(fx(1, iso, "LaLiga"), fx(2, iso, "laliga "), fx(3, iso, ""), fx(4, iso, "")))
        assertEquals(2, g.size)
        assertEquals(listOf("LaLiga", GroupText.OTHER), names(g).let { listOf(it[0], it[1]) })
        assertEquals(2, g[0].items.size); assertEquals(2, g[1].items.size)
    }

    @Test fun countsAddUpAndDaysStayInOrderWithUndatedLast() {
        val list = listOf(
            fx(1, "2026-11-22T15:00:00+00:00", "LaLiga"), fx(2, "2026-11-21T15:00:00+00:00", "Serie A"),
            fx(3, "2026-11-21T16:00:00+00:00", "LaLiga"), fx(4, "later", "LaLiga"),
        )
        val d = CompetitionOrder.byDayAndCompetition(list, utc)
        assertEquals(listOf(LocalDate.of(2026, 11, 21), LocalDate.of(2026, 11, 22), null), d.map { it.date })
        assertEquals(listOf(2, 1, 1), d.map { it.count })
        assertEquals(4, d.sumOf { it.count })
        assertEquals(listOf("LaLiga", "Serie A"), names(d[0].comps))
    }

    @Test fun flagsAreTextOnlyAndMissingForUnknownCompetitions() {
        assertEquals("🇪🇸", CompetitionOrder.flag(info("LaLiga"), "LaLiga"))
        assertEquals("🇪🇺", CompetitionOrder.flag(info("UEFA Champions League"), "UEFA Champions League"))
        assertEquals("🇩🇰", CompetitionOrder.flag(null, "Danish Superliga"))
        assertEquals("", CompetitionOrder.flag(null, "Mystery Cup"))
    }

    @Test fun competitionParserReadsDisplayOrderWhenPresentAndNullWhenNot() {
        val withOrder = SupabaseParsers.parseCompetition(kotlinx.serialization.json.Json.parseToJsonElement("""{"name":"LaLiga","display_order":1}"""))
        assertEquals(1, withOrder!!.displayOrder)
        val before = SupabaseParsers.parseCompetition(kotlinx.serialization.json.Json.parseToJsonElement("""{"name":"LaLiga"}"""))
        assertNull(before!!.displayOrder)
        val cups = SupabaseParsers.parseCompetition(kotlinx.serialization.json.Json.parseToJsonElement("""{"name":"UEFA Champions League","display_order":-3}"""))
        assertEquals(-3, cups!!.displayOrder)
    }

    @Test fun groupingIsOnByDefaultAndRemembered() {
        val m = HashMap<String, String>()
        val kv = object : StringKv { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }
        val p = GroupPref(kv)
        assertTrue(p.load())
        p.save(false); assertFalse(GroupPref(kv).load())
        p.save(true); assertTrue(GroupPref(kv).load())
        m[GroupPref.KEY] = "junk"; assertTrue(p.load())
    }

    @Test fun headerWordingKeepsTheHouseRules() {
        assertEquals("LaLiga, 3 matches", GroupText.spoken("LaLiga", 3)); assertEquals("LaLiga, 1 match", GroupText.spoken("LaLiga", 1))
        val banned = listOf("sure thing", "guaranteed", "easy money", "hurry", "boost", "bonus", "jackpot", "lucky", "chase", "value", "edge")
        for (t in listOf(GroupText.SWITCH, GroupText.NOTE, GroupText.OTHER)) banned.forEach { w -> assertFalse("'$w' in: $t", t.lowercase().contains(w)) }
    }
}
