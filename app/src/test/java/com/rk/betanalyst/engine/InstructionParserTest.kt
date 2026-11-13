package com.rk.betanalyst.engine

import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.TournamentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class InstructionParserTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val parser = DefaultInstructionParser(utc)
    private val rules = TournamentRules()

    /** 2026-11-11T10:00Z, a Wednesday. */
    private val now = EngineTestData.NOW

    private fun at(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, utc).toInstant().toEpochMilli()

    private fun endOf(y: Int, mo: Int, d: Int): Long = at(y, mo, d) + EngineTestData.DAY - 1L

    @Test
    fun nowIsWednesday() {
        assertEquals(at(2026, 11, 11, 10), now)
    }

    @Test
    fun nationsLeagueThisWeekend() {
        val r = parser.parse("Nations League this weekend, safe picks", 5L, now, rules)
        assertEquals(listOf("UEFA Nations League"), r.competitions)
        assertEquals(at(2026, 11, 14), r.fromTime)
        assertEquals(endOf(2026, 11, 15), r.toTime)
        assertTrue(r.wantSingle && r.wantSameGameBuilder && r.wantMultiBuilders && r.useAi)
        assertEquals(5L, r.tournamentId)
        assertEquals("Nations League this weekend, safe picks", r.instruction)
    }

    @Test
    fun aliasesTomorrowOnlySingles() {
        val r = parser.parse("UCL and Europa tomorrow, only singles", 1L, now, rules)
        assertEquals(listOf("UEFA Champions League", "UEFA Europa League"), r.competitions)
        assertEquals(at(2026, 11, 12), r.fromTime)
        assertEquals(endOf(2026, 11, 12), r.toTime)
        assertTrue(r.wantSingle)
        assertFalse(r.wantSameGameBuilder)
        assertFalse(r.wantMultiBuilders)
    }

    @Test
    fun conferenceIsNotEuropa() {
        val r = parser.parse("Europa Conference League on 14 Nov", 1L, now, rules)
        assertEquals(listOf("UEFA Conference League"), r.competitions)
        assertEquals(at(2026, 11, 14), r.fromTime)
        assertEquals(endOf(2026, 11, 14), r.toTime)
        assertEquals(listOf("UEFA Conference League"), parser.parse("UECL", 1L, now, rules).competitions)
    }

    @Test
    fun isoDateAndNoBuilders() {
        val r = parser.parse("EPL 2026-11-20 no builders", 1L, now, rules)
        assertEquals(listOf("Premier League"), r.competitions)
        assertEquals(at(2026, 11, 20), r.fromTime)
        assertTrue(r.wantSingle)
        assertFalse(r.wantSameGameBuilder)
        assertFalse(r.wantMultiBuilders)
    }

    @Test
    fun nextThreeDaysDomesticLeagues() {
        val r = parser.parse("next 3 days serie a, Bundesliga, ligue 1, Primeira Liga and LaLiga", 1L, now, rules)
        assertEquals(listOf("LaLiga", "Serie A", "Bundesliga", "Ligue 1", "Primeira Liga"), r.competitions)
        assertEquals(now, r.fromTime)
        assertEquals(now + 3 * EngineTestData.DAY, r.toTime)
        val words = parser.parse("Eredivisie next three days", 1L, now, rules)
        assertEquals(listOf("Eredivisie"), words.competitions)
        assertEquals(now + 3 * EngineTestData.DAY, words.toTime)
    }

    @Test
    fun tonightAndNoAi() {
        val r = parser.parse("UEL tonight, no AI", 1L, now, rules)
        assertEquals(listOf("UEFA Europa League"), r.competitions)
        assertEquals(at(2026, 11, 11, 17), r.fromTime)
        assertEquals(endOf(2026, 11, 11), r.toTime)
        assertFalse(r.useAi)
    }

    @Test
    fun todayStartsNow() {
        val r = parser.parse("champions league today", 1L, now, rules)
        assertEquals(now, r.fromTime)
        assertEquals(endOf(2026, 11, 11), r.toTime)
    }

    @Test
    fun defaults() {
        val r = parser.parse("give me the best picks, top 3 decent ones", 9L, now, rules)
        assertEquals(rules.allowedCompetitions, r.competitions)
        assertEquals(now, r.fromTime)
        assertEquals(now + 2 * EngineTestData.DAY, r.toTime)
        assertTrue(r.wantSingle && r.wantSameGameBuilder && r.wantMultiBuilders && r.useAi)
        val custom = rules.copy(allowedCompetitions = listOf("Premier League"))
        assertEquals(listOf("Premier League"), parser.parse("anything", 1L, now, custom).competitions)
        assertEquals(DEFAULT_COMPETITIONS, parser.parse("x", 1L, now, rules.copy(allowedCompetitions = emptyList())).competitions)
    }

    @Test
    fun pastDateWithoutYearRollsToNextYear() {
        val r = parser.parse("CL 3 March", 1L, now, rules)
        assertEquals(at(2027, 3, 3), r.fromTime)
        val slash = parser.parse("UCL 25/11", 1L, now, rules)
        assertEquals(at(2026, 11, 25), slash.fromTime)
    }

    @Test
    fun allUefaAndOnlyBuilders() {
        val r = parser.parse("all UEFA competitions, only builders", 1L, now, rules)
        assertEquals(
            listOf("UEFA Champions League", "UEFA Europa League", "UEFA Conference League", "UEFA Nations League"),
            r.competitions,
        )
        assertFalse(r.wantSingle)
        assertTrue(r.wantSameGameBuilder && r.wantMultiBuilders)
    }

    /** User bug report: the first time word ("tomorrow") used to win, so Thursday's games were never searched. */
    @Test
    fun severalTimeWordsGiveTheirUnion() {
        val monday = at(2026, 11, 9, 19)
        val r = parser.parse("Nations League, tomorrow, this weekend, this week", 1L, monday, rules)
        assertEquals(listOf("UEFA Nations League"), r.competitions)
        assertEquals(monday, r.fromTime)
        assertEquals(endOf(2026, 11, 15), r.toTime)
        val thursdayGame = at(2026, 11, 12, 19, 45)
        assertTrue(thursdayGame in r.fromTime..r.toTime)
    }

    @Test
    fun windowIsCappedAtFourteenDaysAndNeverInThePast() {
        val r = parser.parse("CL today and 2026-12-31", 1L, now, rules)
        assertEquals(now, r.fromTime)
        assertEquals(now + 14 * EngineTestData.DAY, r.toTime)
        val past = parser.parse("CL 2026-11-01", 1L, now, rules)
        assertEquals(now, past.fromTime)
        assertEquals(now + 2 * EngineTestData.DAY, past.toTime)
    }

    @Test
    fun riskWordsAreReadByTheEngine() {
        val b = SuggestionBuilder()
        assertEquals("safe", b.riskPreference("Nations League this weekend, safe picks"))
        assertEquals("high", b.riskPreference("something high risk please"))
        assertEquals("", b.riskPreference("CL tomorrow"))
    }
}
