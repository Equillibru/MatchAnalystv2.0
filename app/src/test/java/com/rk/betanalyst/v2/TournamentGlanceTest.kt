package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class TournamentGlanceTest {
    private val body = """[
      {"tournament_id":"t1","competition_id":2,"competitions":{"name":"Premier League","is_international":false}},
      {"tournament_id":"t1","competition_id":7,"competitions":{"name":"UEFA Champions League","is_international":false}},
      {"tournament_id":"t1","competition_id":1,"competitions":{"name":"LaLiga","is_international":false}},
      {"tournament_id":"t2","competition_id":9,"competitions":{"name":"UEFA Nations League","is_international":true}},
      {"tournament_id":"t2","competition_id":5,"competitions":null}
    ]"""

    @Test fun parsesAndOrdersLikeTheMatchesList() {
        val m = TournamentGlance.parse(body)
        assertEquals(listOf("UEFA Champions League", "LaLiga", "Premier League"), m["t1"]!!.map { it.name })
        assertEquals(CompetitionFilter.Group.EUROPE, m["t1"]!![0].group)
        assertEquals(CompetitionFilter.Group.INTERNATIONAL, m["t2"]!!.first { it.id == 9 }.group)
        assertTrue(m["t2"]!!.any { it.name == "Competition 5" })
    }

    @Test fun collapsedChipsShowSixAndCountTheRest() {
        val chips = (1..9).map { TournamentGlance.chip(it, "League $it") }
        val (shown, more) = TournamentGlance.visible(chips, expanded = false)
        assertEquals(6, shown.size); assertEquals(3, more)
        assertEquals(9 to 0, TournamentGlance.visible(chips, expanded = true).let { it.first.size to it.second })
    }

    @Test fun groupSelectAllAndClearKeepOtherGroups() {
        val g = listOf(TournamentGlance.chip(1, "LaLiga"), TournamentGlance.chip(2, "Premier League"))
        assertEquals(setOf(1, 2, 99), TournamentGlance.setGroup(setOf(99), g, true))
        assertEquals(setOf(99), TournamentGlance.setGroup(setOf(1, 2, 99), g, false))
        assertEquals("1 of 2", TournamentGlance.groupCount(g, setOf(2)))
    }

    @Test fun factsSummariseTheRules() {
        val t = ServerTournament("t1", "One K", "2026-11-20T00:00:00Z", "2026-12-31T22:59:00Z", 1000.0,
            listOf("match_result", "double_chance"), "min_share_until_threshold", 0.5, 2000.0, 50.0, "open")
        val f = TournamentGlance.facts(t, ZoneId.of("Europe/Madrid")).associate { it.label to it.value }
        assertEquals("20 Nov – 31 Dec", f["Dates"])
        assertEquals("€1,000.00", f["Start balance"])
        assertEquals("Match result, Double chance", f["Bet types"])
        assertEquals("×50", f["Odds limit"])
        assertEquals("At least 50% of balance until €2,000.00", f["Stake"])
        val any = TournamentGlance.facts(t.copy(stakingRule = "none", minStakeShare = null, allowedMarkets = TOURNAMENT_MARKETS.map { it.first }))
            .associate { it.label to it.value }
        assertEquals("Any amount", any["Stake"]); assertEquals("All 4", any["Bet types"])
    }
}
