package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.Tier
import com.rk.betanalyst.core.TournamentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictionEngineTest {

    private val engine = DefaultPredictionEngine()
    private val params = LearnedParams()
    private val rules = TournamentRules()
    private val now = EngineTestData.NOW

    private fun analyse(i: Int, homeNews: TeamNews? = null): MatchAnalysis =
        engine.analyse(EngineTestData.input(i, homeNews), params, rules, now)

    private fun pick(a: MatchAnalysis, market: Market, pick: String): Selection =
        a.selections.first { it.market == market && it.pick == pick }

    private fun request(): ScanRequest = ScanRequest(
        id = 7L,
        tournamentId = 3L,
        instruction = "Champions League next 2 days",
        competitions = listOf("UEFA Champions League"),
        fromTime = now,
        toTime = now + 2 * EngineTestData.DAY,
    )

    @Test
    fun analysisMatchesPythonReference() {
        val a = analyse(0)
        assertEquals(2.196353, a.expectedHomeGoals, 1e-5)
        assertEquals(0.362334, a.expectedAwayGoals, 1e-5)
        assertEquals(0.668116, a.pHome, 1e-5)
        assertEquals(0.208159, a.pDraw, 1e-5)
        assertEquals(0.123724, a.pAway, 1e-5)
        assertEquals(1.0, a.pHome + a.pDraw + a.pAway, 1e-9)
        assertFalse(a.excluded)
        assertFalse(a.flags.contains(EngineFlags.LOW_INFO))
    }

    @Test
    fun doubleChanceIsConsistentWithMatchResult() {
        val a = analyse(2)
        val p1 = pick(a, Market.MATCH_RESULT, "1").modelProbability
        val px = pick(a, Market.MATCH_RESULT, "X").modelProbability
        val p2 = pick(a, Market.MATCH_RESULT, "2").modelProbability
        assertEquals(p1 + px, pick(a, Market.DOUBLE_CHANCE, "1X").modelProbability, 1e-9)
        assertEquals(px + p2, pick(a, Market.DOUBLE_CHANCE, "X2").modelProbability, 1e-9)
        assertEquals(p1 + p2, pick(a, Market.DOUBLE_CHANCE, "12").modelProbability, 1e-9)
        val dcSum = pick(a, Market.DOUBLE_CHANCE, "1X").modelProbability +
            pick(a, Market.DOUBLE_CHANCE, "X2").modelProbability +
            pick(a, Market.DOUBLE_CHANCE, "12").modelProbability
        assertEquals(2.0, dcSum, 1e-9)
        // no DC prices in the test data: market probability is derived from the margin-free 1X2
        val dc = pick(a, Market.DOUBLE_CHANCE, "1X")
        assertNull(dc.odds)
        assertNotNull(dc.marketProbability)
    }

    @Test
    fun totalsOverAndUnderAreComplementary() {
        val a = analyse(1)
        for (line in listOf(0.5, 1.5, 2.5, 3.5, 4.5)) {
            val over = pick(a, Market.TOTAL_GOALS, "Over ${Fmt.line(line)}").modelProbability
            val under = pick(a, Market.TOTAL_GOALS, "Under ${Fmt.line(line)}").modelProbability
            assertEquals(1.0, over + under, 1e-6)
        }
        val yes = pick(a, Market.BTTS, "BTTS Yes").modelProbability
        val no = pick(a, Market.BTTS, "BTTS No").modelProbability
        assertEquals(1.0, yes + no, 1e-6)
    }

    @Test
    fun statMarketsOmittedWithoutStats() {
        val a = analyse(0)
        assertTrue(a.selections.none { it.market == Market.CORNERS_TOTAL || it.market == Market.GOALKEEPER_SAVES })
        assertTrue(a.selections.none { it.market == Market.PLAYER_SHOTS_ON_TARGET })
    }

    @Test
    fun coachChangeWithin14DaysExcludes() {
        val recent = analyse(0, TeamNews(teamId = "h0", coachChangedAt = now - 5 * EngineTestData.DAY))
        assertTrue(recent.excluded)
        assertTrue(recent.flags.contains(EngineFlags.COACH_CHANGE))
        val old = analyse(0, TeamNews(teamId = "h0", coachChangedAt = now - 20 * EngineTestData.DAY))
        assertFalse(old.excluded)
        assertFalse(old.flags.contains(EngineFlags.COACH_CHANGE))
    }

    @Test
    fun derbiesAreDetectedAndExcluded() {
        val d = DerbyDetector()
        fun fx(h: String, a: String, comp: String = "UEFA Champions League") =
            Fixture(id = "x", competition = comp, home = Team("1", h), away = Team("2", a), kickoff = now)
        assertTrue(d.isDerby(fx("Inter", "AC Milan")))
        assertTrue(d.isDerby(fx("Manchester City", "Manchester United")))
        assertTrue(d.isDerby(fx("Atlético Madrid", "Real Madrid")))
        assertTrue(d.isDerby(fx("Benfica", "Sporting CP")))
        assertFalse(d.isDerby(fx("Real Sociedad", "Real Madrid")))
        assertFalse(d.isDerby(fx("Bayern Munich", "Arsenal")))
        assertFalse(d.isDerby(fx("Georgia", "Hungary", "UEFA Nations League")))
        val custom = DerbyDetector(listOf(Pair(listOf("alder"), listOf("ironwood"))))
        val a = DefaultPredictionEngine(custom).analyse(EngineTestData.input(0), params, rules, now)
        assertTrue(a.excluded)
        assertTrue(a.flags.contains(EngineFlags.DERBY))
    }

    @Test
    fun edgeNeedsAConcreteReason() {
        for (i in 0 until 8) {
            for (s in analyse(i).selections) {
                if (s.edge) {
                    val mp = s.marketProbability
                    assertNotNull(mp)
                    assertTrue(s.modelProbability - mp!! >= 0.03)
                    assertTrue("edge without a data reason: ${s.pick}", s.reasons.size >= 2)
                }
                assertTrue(s.reasons.isNotEmpty())
            }
        }
    }

    @Test
    fun suggestBuildsAllThreeParts() {
        val analyses = mutableListOf<MatchAnalysis>()
        for (i in 0 until 8) analyses.add(analyse(i))
        // fixture 8 = fixture 0's numbers, but the home coach changed 3 days ago -> must never be used
        val excluded = engine.analyse(
            EngineTestData.input(8, TeamNews("h8", coachChangedAt = now - 3 * EngineTestData.DAY)), params, rules, now,
        )
        assertTrue(excluded.excluded)
        analyses.add(excluded)

        val set = engine.suggest(request(), analyses, rules, 50.0, now)
        assertEquals(7L, set.scanRequestId)
        assertEquals(3L, set.tournamentId)
        assertEquals(25.0, set.stakeSuggestion, 1e-9)

        // 1. single
        val single = set.single
        assertNotNull(single)
        single!!
        assertTrue(single.pick == "1" || single.pick == "2" || single.pick == "1X" || single.pick == "X2")
        assertTrue(single.odds!! > rules.minSingleOdds)
        assertTrue(single.fixtureId != "t:8")
        assertTrue(set.singleAlternatives.size <= 2)
        for (alt in set.singleAlternatives) assertTrue(alt.odds!! > rules.minSingleOdds)

        // 2. same-game builder: correlation-adjusted, one leg per group, fair odds 2.0-4.0
        val opt = BuilderOptimiser()
        val sg = set.sameGameBuilder
        assertNotNull(sg)
        sg!!
        assertTrue(sg.legs.size in 3..5)
        assertEquals(1, sg.legs.map { it.fixtureId }.distinct().size)
        assertEquals(sg.legs.size, sg.legs.map { opt.sameGameGroup(it) }.distinct().size)
        assertFalse(opt.contradicts(sg.legs))
        var sum = 0.0
        var minLeg = 1.0
        for (l in sg.legs) {
            sum += l.modelProbability
            if (l.modelProbability < minLeg) minLeg = l.modelProbability
        }
        assertEquals(Correlation.jointForLegs(sg.legs), sg.combinedProbability, 1e-12)
        assertTrue(sg.combinedProbability <= minLeg + 1e-12)
        assertTrue(sg.combinedProbability >= sum - (sg.legs.size - 1) - 1e-12)
        val fair = 1.0 / sg.combinedProbability
        assertTrue("fair $fair", fair >= 2.0 - 1e-9 && fair <= 4.0 + 1e-9)
        assertTrue(sg.weakestLeg.isNotEmpty())
        assertTrue(sg.legs.none { it.fixtureId == "t:8" })
        assertTrue(sg.legs.none { SuggestionBuilder.PROP_MARKETS.contains(it.market) })

        // 3. three multi builders: max probability with odds >= tier target (2 / 5 / 20 by default)
        val prefs = request().builderPreferences
        assertEquals(listOf(Tier.LOW, Tier.MEDIUM, Tier.HIGH), set.multiBuilders.map { it.tier })
        val targets = mapOf(Tier.LOW to prefs.lowTargetOdds, Tier.MEDIUM to prefs.mediumTargetOdds, Tier.HIGH to prefs.highTargetOdds)
        val sb = SuggestionBuilder()
        val usable = analyses.filter { !it.excluded }
        for (b in set.multiBuilders) {
            val tier = b.tier!!
            assertTrue(b.legs.size in 2..prefs.maxLegs)
            assertEquals("one leg per fixture", b.legs.size, b.legs.map { it.fixtureId }.distinct().size)
            assertTrue(b.legs.none { it.fixtureId == "t:8" })
            assertTrue("priced legs only", b.legs.all { it.odds != null })
            var p = 1.0
            var odds = 1.0
            for (l in b.legs) {
                p *= l.modelProbability
                odds *= l.odds!!
            }
            assertTrue("${tier.name} odds $odds", odds >= targets.getValue(tier) - 1e-9)
            assertEquals(p, b.combinedProbability, 1e-9)
            assertEquals(Fmt.round2(odds), b.combinedOdds, 1e-9)
            assertTrue(b.weakestLeg.isNotEmpty())
            assertTrue(set.notes.any { it.startsWith(b.title + " — EV ") && it.contains("rationale:") })
            // same objective by brute force over the same candidates
            val stages = usable.map { sb.multiCandidates(it, prefs) }.filter { it.isNotEmpty() }
            val flags = usable.associate { it.fixture.id to it.flags }
            val w: (Selection) -> Double = { s -> sb.legWeight(s, flags[s.fixtureId] ?: emptyList()) }
            val brute = OptimiserTest.bruteForce(stages, targets.getValue(tier), 2, prefs.maxLegs, w)
            var score = 0.0
            for (l in b.legs) score += kotlin.math.ln(l.modelProbability * w(l))
            assertEquals("${tier.name} beam == brute force", brute, score, 1e-9)
        }
        assertTrue(set.multiBuilders[0].combinedProbability > set.multiBuilders[1].combinedProbability)
        assertTrue(set.multiBuilders[1].combinedProbability > set.multiBuilders[2].combinedProbability)
        assertTrue(set.notes.any { it.startsWith(sg.title + " — EV ") })

        assertTrue(set.notes.any { it.startsWith("Skipped Holly v Quince") })
    }

    @Test
    fun suggestRespectsWantsAndZeroBalance() {
        val analyses = (0 until 3).map { analyse(it) }
        val req = request().copy(wantSameGameBuilder = false, wantMultiBuilders = false)
        val set = engine.suggest(req, analyses, rules, 0.0, now)
        assertNotNull(set.single)
        assertNull(set.sameGameBuilder)
        assertTrue(set.multiBuilders.isEmpty())
        assertEquals(0.0, set.stakeSuggestion, 1e-12)
        assertTrue(set.notes.any { it.contains("starting balance") })
    }

    @Test
    fun noSingleBelowOddsFloor() {
        val strict = TournamentRules(minSingleOdds = 50.0)
        val set = engine.suggest(request(), listOf(analyse(0)), strict, 100.0, now)
        assertNull(set.single)
        assertTrue(set.notes.any { it.startsWith("No single") })
    }

    @Test
    fun stakeRule() {
        assertEquals(0.0, Staking.stake(0.0, rules), 1e-12)
        assertEquals(25.0, Staking.stake(50.0, rules), 1e-12)
        assertEquals(50.0, Staking.stake(100.0, rules), 1e-12)
        assertEquals(75.0, Staking.stake(150.0, rules), 1e-12) // no fraction above threshold set -> minStakeFraction
        assertEquals(37.5, Staking.stake(150.0, rules.copy(stakeFractionAbove = 0.25)), 1e-12)
        assertTrue(Staking.notes(0.0, rules)[0].contains("starting balance"))
        assertTrue(Staking.notes(150.0, rules)[0].contains("no stake fraction"))
    }
}
