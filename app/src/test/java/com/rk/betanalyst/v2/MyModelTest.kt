package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlEngine
import com.rk.betanalyst.engine.ml.MlProbs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MyModelTest {
    private fun asset(name: String): String {
        val f = listOf("src/main/assets/ml/$name", "app/src/main/assets/ml/$name").map { File(it) }.firstOrNull { it.exists() }
        assertNotNull("seed asset $name not found", f)
        return f!!.readText(Charsets.UTF_8)
    }

    private fun engine() = MlEngine(asset("model_weights.json"), asset("team_aliases.json"), null)

    private val pl = ServerCompetition("Premier League", "PL", "soccer_epl", "in")
    private fun fx(home: String, away: String, comp: ServerCompetition? = pl, odds: ServerOdds? = null) =
        FixtureWithForecast(1, "2026-11-28T15:00:00+00:00", comp?.name ?: "", home, away, null, comp, null, odds)

    private val now = java.time.Instant.parse("2026-11-27T12:00:00Z").toEpochMilli()

    // ---- competition mapping

    @Test fun knownCompetitionsMapAndLimitedIsTagged() {
        val m = MyModelMapper(engine())
        assertEquals(CompMapping.Covered("E0", false), m.competition(pl))
        assertEquals(CompMapping.Covered("E0", true), m.competition(pl.copy(pilotStatus = "limited")))
        assertEquals(CompMapping.Covered("UCL", false), m.competition(ServerCompetition("UEFA Champions League", "CL", "soccer_uefa_champs_league", "in")))
    }

    @Test fun outUnknownAndRomaniaAreNotCovered() {
        val m = MyModelMapper(engine())
        assertEquals(CompMapping.NotCovered, m.competition(pl.copy(pilotStatus = "out")))
        assertEquals(CompMapping.NotCovered, m.competition(ServerCompetition("Championship", "ELC", "soccer_efl_champ", "limited")))
        assertEquals(CompMapping.NotCovered, m.competition(ServerCompetition("Africa Cup of Nations", null, "soccer_africa_cup_of_nations", "out")))
        assertEquals(CompMapping.NotCovered, m.competition(ServerCompetition("Romanian SuperLiga", null, null, "limited")))
    }

    @Test fun disagreeingProviderIdentifiersAreUncertainNotGuessed() {
        val m = MyModelMapper(engine())
        assertEquals(CompMapping.Uncertain, m.competition(ServerCompetition("Serie A", "PL", "soccer_epl", "in")))
        assertEquals(CompMapping.Uncertain, m.competition(null))
    }

    // ---- team mapping and forecasts

    @Test fun providerSpellingsResolveExactlyOrThroughAliases() {
        val e = engine()
        assertEquals("E0|arsenal", e.resolveTeamExact("Arsenal FC", "E0"))
        assertEquals("E0|man city", e.resolveTeamExact("Manchester City FC", "E0"))
    }

    @Test fun fuzzyOrUnknownNamesAreNotMatched() {
        val e = engine()
        assertNull(e.resolveTeamExact("Arsenall", "E0"))              // a near spelling must not be guessed
        assertNull(e.resolveTeamExact("Totally Unknown Town", "E0"))
        assertNull(e.resolveTeamExact("Arsenal FC", "UNK"))           // no pool, no match
        assertNull(e.resolveTeamExact("Arsenal FC", "Not a competition"))
    }

    @Test fun forecastIsReadyForMatchedTeamsAndSumsToOne() {
        val m = MyModelMapper(engine())
        val r = m.forecast(fx("Manchester City FC", "Arsenal FC"), now)
        assertTrue(r is MyModelResult.Ready)
        val p = (r as MyModelResult.Ready).probs
        assertEquals(1.0, p.home + p.draw + p.away, 1e-6)
        assertFalse(r.usedOdds); assertFalse(r.limited)
    }

    @Test fun forecastUsesFreshMarketOddsOnlyAndStaleOnesAreIgnored() {
        val m = MyModelMapper(engine())
        val fresh = ServerOdds(1.8, 3.6, 4.4, 1.9, 1.95, "2026-11-27T06:00:00+00:00", "2026-11-27T09:00:00+00:00")
        val stale = fresh.copy(fetchedAt = "2026-11-20T06:00:00+00:00", lastSeenAt = "2026-11-20T09:00:00+00:00")
        assertTrue((m.forecast(fx("Manchester City FC", "Arsenal FC", odds = fresh), now) as MyModelResult.Ready).usedOdds)
        assertFalse((m.forecast(fx("Manchester City FC", "Arsenal FC", odds = stale), now) as MyModelResult.Ready).usedOdds)
    }

    @Test fun unmatchedTeamSameTeamAndCompetitionStatesAreExplicit() {
        val m = MyModelMapper(engine())
        assertEquals(MyModelResult.TeamNotMatched, m.forecast(fx("Arsenal FC", "Totally Unknown Town"), now))
        assertEquals(MyModelResult.TeamNotMatched, m.forecast(fx("Arsenal FC", "Arsenal"), now))
        assertEquals(MyModelResult.NotCovered, m.forecast(fx("Arsenal FC", "Chelsea FC", pl.copy(pilotStatus = "out")), now))
        assertEquals(MyModelResult.Unavailable, m.forecast(fx("Arsenal FC", "Chelsea FC", null), now))
        assertEquals(MyModelResult.Unavailable, m.forecast(fx("Arsenal FC", "Chelsea FC").copy(kickoffAt = "soon"), now))
    }

    @Test fun limitedCompetitionIsFlaggedOnTheResult() {
        val m = MyModelMapper(engine())
        val r = m.forecast(fx("Arsenal FC", "Chelsea FC", pl.copy(pilotStatus = "limited")), now) as MyModelResult.Ready
        assertTrue(r.limited)
    }

    // ---- learning feed

    private fun settled(id: Long, home: String, away: String, basis: String? = "regular_time") = SettledFixture(
        id, "2026-11-01T15:00:00+00:00", pl, home, away, 2, 1, null, basis,
    )

    @Test fun settledMappingIsConservative() {
        val m = MyModelMapper(engine())
        val ok = m.settled(settled(7, "Arsenal FC", "Chelsea FC"))!!
        assertEquals("sv:7", ok.matchId); assertEquals("E0", ok.competition)
        assertEquals(Math.floorDiv(java.time.Instant.parse("2026-11-01T15:00:00Z").epochSecond, 86_400L), ok.epochDay)
        assertEquals(2, ok.homeGoals); assertEquals(1, ok.awayGoals)
        assertNull(m.settled(settled(8, "Arsenal FC", "Totally Unknown Town")))
        assertNull(m.settled(settled(9, "Arsenal FC", "Chelsea FC", basis = "unverified")))
        assertNull(m.settled(settled(10, "Arsenal FC", "Chelsea FC").copy(competition = null)))
    }

    @Test fun learningFromServerResultsHappensOnceAndMovesRatings() {
        val e = engine()
        val m = MyModelMapper(e)
        val before = (e.predict("Arsenal FC", "Chelsea FC", "E0") ).modelOnly.home
        val ms = (1L..6L).mapNotNull { m.settled(settled(it, "Arsenal FC", "Chelsea FC").copy(homeGoals = 4, awayGoals = 0)) }
        assertEquals(6, e.updateAll(ms))
        assertTrue(e.hasSeen("sv:3"))
        assertEquals(0, e.updateAll(ms))   // the same results are never counted twice
        val after = e.predict("Arsenal FC", "Chelsea FC", "E0").modelOnly.home
        assertTrue(after > before)
    }

    // ---- server parsers

    @Test fun marketOddsPicksNewestAndPreKickoffRowForFinishedFixtures() {
        val body = """[
          {"fixture_id":5,"fetched_at":"2026-11-02T10:00:00+00:00","last_seen_at":"2026-11-02T10:00:00+00:00","prices":{"match_result":{"1":2.0,"X":3.5,"2":4.0},"total_goals":{"2.5":{"over":1.9,"under":1.9}}}},
          {"fixture_id":5,"fetched_at":"2026-11-01T10:00:00+00:00","last_seen_at":"2026-11-01T12:00:00+00:00","prices":{"match_result":{"1":2.2,"X":3.4,"2":3.6},"total_goals":{"2.5":{"over":1.8,"under":2.0}}}}]"""
        val latest = SupabaseParsers.parseMarketOdds(body)
        assertEquals(2.0, latest[5L]!!.home!!, 1e-9)
        val pre = SupabaseParsers.parseMarketOdds(body, mapOf(5L to "2026-11-01T15:00:00+00:00"))
        assertEquals(2.2, pre[5L]!!.home!!, 1e-9); assertEquals(2.0, pre[5L]!!.under25!!, 1e-9)
    }

    @Test fun settledFixturesParseAndDropRowsWithoutScore() {
        val body = """[{"id":3,"kickoff_at":"2026-11-01T15:00:00+00:00","stage":null,"home_goals":2,"away_goals":1,"score_basis":"regular_time",
              "competition":{"name":"Premier League","football_data_code":"PL","odds_api_sport_key":"soccer_epl","pilot_status":"in"},"home":{"name":"Arsenal FC"},"away":{"name":"Chelsea FC"}},
             {"id":4,"kickoff_at":"2026-11-01T15:00:00+00:00","home_goals":null,"away_goals":null,"competition":null,"home":{"name":"A"},"away":{"name":"B"}}]"""
        val out = SupabaseParsers.parseSettled(body)
        assertEquals(1, out.size)
        assertEquals("PL", out[0].competition!!.footballDataCode); assertEquals(1, out[0].awayGoals)
    }

    // ---- disagreement sentence (C27)

    private val shared = SharedForecast(1, "blend", 0.50, 0.25, 0.25, 0.55, 0.50)

    @Test fun noSentenceBelowFivePoints() {
        val mine = MlProbs(0.54, 0.25, 0.21, 0.59, 0.46)  // each 4 points apart
        assertTrue(MyModelText.disagreements(shared, mine).isEmpty())
    }

    @Test fun sentenceAtFivePointsHigherAndLower() {
        val mine = MlProbs(0.56, 0.25, 0.19, 0.55, 0.45)  // home +6, away -6, btts -5
        val s = MyModelText.disagreements(shared, mine)
        assertEquals(listOf(
            "My model is 6 points higher than the shared forecast for Home win.",
            "My model is 6 points lower than the shared forecast for Away win.",
            "My model is 5 points lower than the shared forecast for Both teams to score.",
        ), s)
    }

    @Test fun sentenceUsesDisplayedRoundedPercentagesAndFixedOrder() {
        // 0.5449 shows as 54% and 0.495 as 50%: a 4 point gap on screen, so no sentence even though raw gap is 4.99
        assertTrue(MyModelText.disagreements(shared, MlProbs(0.5449, 0.25, 0.2051, 0.55, 0.50)).isEmpty())
        val s = MyModelText.disagreements(shared, MlProbs(0.40, 0.25, 0.35, 0.70, 0.50))
        assertEquals(3, s.size)
        assertTrue(s[0].endsWith("Home win.")); assertTrue(s[1].endsWith("Away win.")); assertTrue(s[2].endsWith("Over 2.5 goals."))
    }

    @Test fun copyAvoidsForbiddenWords() {
        val all = MyModelText.disagreements(shared, MlProbs(0.30, 0.20, 0.50, 0.80, 0.20)) +
            listOf(MyModelText.EXPLAINER, MyModelText.UNDER_BOTH, MyModelText.NOT_COVERED, MyModelText.LIMITED,
                MyModelText.TEAM_NOT_MATCHED, MyModelText.NOT_AVAILABLE, MyModelText.NOT_AVAILABLE_FOR_MATCH,
                MyModelText.catchingUp(3), MyModelText.learnedFrom(3))
        for (t in all) for (w in listOf("value", "edge", "bet on", "back ", "take", "better", "is right", "wrong"))
            assertFalse("'$t' contains '$w'", t.lowercase().contains(w))
    }
}
