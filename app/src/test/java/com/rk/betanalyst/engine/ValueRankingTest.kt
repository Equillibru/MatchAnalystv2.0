package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.TournamentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3: singles at or above break-even rank first; otherwise the best-value pick is flagged BELOW_BREAK_EVEN. */
class ValueRankingTest {

    private val builder = SuggestionBuilder()
    private val rules = TournamentRules()

    private fun sel(fixture: String, market: Market, pick: String, p: Double, odds: Double): Selection = Selection(
        fixtureId = fixture, matchLabel = "A v B", kickoff = 0L, market = market, pick = pick,
        odds = odds, fairOdds = 1.0 / p, marketProbability = null, modelProbability = p,
        reasons = emptyList(), risks = emptyList(), edge = false,
    )

    private fun analysis(fixtureSel: List<Selection>): MatchAnalysis {
        val fx = EngineTestData.input(0, null).fixture
        return MatchAnalysis(
            fixture = fx, expectedHomeGoals = 1.5, expectedAwayGoals = 1.0,
            pHome = 0.5, pDraw = 0.25, pAway = 0.25, selections = fixtureSel, flags = emptyList(), excluded = false,
        )
    }

    @Test
    fun positiveValueRanksBeforeHigherProbabilityNegativeValue() {
        val negHighP = sel("f1", Market.DOUBLE_CHANCE, "1X", 0.69, 1.36)   // EV -6.2%
        val posLowerP = sel("f2", Market.MATCH_RESULT, "1", 0.55, 1.95)    // EV +7.25%
        val ranked = builder.rankSingles(listOf(analysis(listOf(negHighP)), analysis(listOf(posLowerP))), rules)
        assertEquals(2, ranked.size)
        assertEquals("f2", ranked[0].fixtureId)
    }

    @Test
    fun allNegativeOrdersByBestValueAndFlags() {
        val worse = sel("f1", Market.MATCH_RESULT, "1", 0.62, 1.36)   // EV -15.7%
        val better = sel("f2", Market.DOUBLE_CHANCE, "1X", 0.69, 1.36) // EV -6.2%
        val ranked = builder.rankSingles(listOf(analysis(listOf(worse)), analysis(listOf(better))), rules)
        assertEquals("f2", ranked[0].fixtureId)
        val marked = builder.markBelowBreakEven(ranked[0])
        assertTrue(marked.flags.contains(EngineFlags.BELOW_BREAK_EVEN))
        assertTrue(marked.risks.last().startsWith("BELOW_BREAK_EVEN: odds 1.36 need 73.5% to break even"))
        assertEquals(-0.0616, builder.expectedValue(better), 1e-9)
    }

    @Test
    fun positiveValuePickIsNotFlagged() {
        val ok = sel("f1", Market.MATCH_RESULT, "1", 0.80, 1.40) // EV +12%
        val marked = builder.markBelowBreakEven(ok)
        assertFalse(marked.flags.contains(EngineFlags.BELOW_BREAK_EVEN))
        assertEquals(ok, marked)
    }
}
