package com.rk.betanalyst.engine.ml

import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.engine.DefaultPredictionEngine
import com.rk.betanalyst.engine.EngineTestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3 adapter between the existing engine and the learning ratings model. */
class LearningPredictionEngineTest {

    private val params = LearnedParams()
    private val rules = TournamentRules()
    private val now = EngineTestData.NOW
    private val base = DefaultPredictionEngine()

    private fun fakePrediction(priced: Boolean): MlPrediction {
        val probs = MlProbs(home = 0.60, draw = 0.25, away = 0.15, over25 = 0.55, bttsYes = 0.48)
        return MlPrediction(
            competition = "UCL", homeKey = "h", awayKey = "a", homeKnown = true, awayKnown = true,
            lambdaHome = 1.8, lambdaAway = 0.9, mostLikelyScore = "1-0",
            raw = probs, modelOnly = probs, final = probs,
            market1x2 = if (priced) doubleArrayOf(0.58, 0.26, 0.16) else null,
            marketOver25 = null, values = emptyList(), reasons = listOf("test reason"),
        )
    }

    private fun baseAnalysis(): MatchAnalysis = base.analyse(EngineTestData.input(0), params, rules, now)

    @Test
    fun modelUnavailablePassesBaseThrough() {
        val engine = LearningPredictionEngine(base) { null }
        val a = engine.analyse(EngineTestData.input(0), params, rules, now)
        val b = baseAnalysis()
        assertNull(a.model)
        assertEquals(b.pHome, a.pHome, 1e-12)
        for (i in a.selections.indices) {
            assertEquals(b.selections[i].modelProbability, a.selections[i].modelProbability, 1e-12)
            assertNull(a.selections[i].learnedProbability)
        }
    }

    @Test
    fun blendKeepsSetsConsistentAndFillsLearned() {
        val engine = LearningPredictionEngine(base) { null }
        val b = baseAnalysis()
        val a = engine.blend(b, fakePrediction(priced = true))
        assertNotNull(a.model)
        assertEquals(1.0, a.pHome + a.pDraw + a.pAway, 1e-9)

        fun p(m: Market, pick: String) = a.selections.first { it.market == m && it.pick == pick }
        val h = p(Market.MATCH_RESULT, "1")
        val x = p(Market.MATCH_RESULT, "X")
        val dc = p(Market.DOUBLE_CHANCE, "1X")
        assertEquals(0.60, h.learnedProbability!!, 1e-12)
        assertEquals(0.85, dc.learnedProbability!!, 1e-12)
        // 50/50 blend when priced
        val bh = b.selections.first { it.market == Market.MATCH_RESULT && it.pick == "1" }
        assertEquals(0.5 * bh.modelProbability + 0.5 * 0.60, h.modelProbability, 1e-12)
        assertEquals(1.0 / h.modelProbability, h.fairOdds, 1e-12)
        // 1X stays equal to 1 + X when both sources are consistent
        val bx = b.selections.first { it.market == Market.MATCH_RESULT && it.pick == "X" }
        val bdc = b.selections.first { it.market == Market.DOUBLE_CHANCE && it.pick == "1X" }
        // (the learning set is exactly consistent, so any base inconsistency is scaled by the base weight 1 - 0.5)
        val baseGap = bdc.modelProbability - (bh.modelProbability + bx.modelProbability)
        assertEquals(0.5 * baseGap, dc.modelProbability - (h.modelProbability + x.modelProbability), 1e-9)
        // markets the model does not cover are untouched
        for (s in a.selections) {
            if (s.market != Market.MATCH_RESULT && s.market != Market.DOUBLE_CHANCE &&
                s.market != Market.TOTAL_GOALS && s.market != Market.BTTS
            ) {
                assertNull(s.learnedProbability)
            }
        }
    }

    @Test
    fun unpricedUsesHeavierModelWeight() {
        val engine = LearningPredictionEngine(base) { null }
        val b = baseAnalysis()
        val a = engine.blend(b, fakePrediction(priced = false))
        val bh = b.selections.first { it.market == Market.MATCH_RESULT && it.pick == "1" }
        val h = a.selections.first { it.market == Market.MATCH_RESULT && it.pick == "1" }
        assertEquals(0.3 * bh.modelProbability + 0.7 * 0.60, h.modelProbability, 1e-12)
        assertTrue(a.model!!.reasons.contains("test reason"))
    }

    @Test
    fun suggestFillsModelViewsAndCompetitions() {
        val engine = LearningPredictionEngine(base) { null }
        val a = engine.blend(baseAnalysis(), fakePrediction(priced = true))
        val req = ScanRequest(
            id = 1L, tournamentId = 1L, instruction = "", competitions = listOf(a.fixture.competition),
            fromTime = now, toTime = now + EngineTestData.DAY,
        )
        val set = engine.suggest(req, listOf(a), rules, 50.0, now)
        assertNotNull(set.modelViews[a.fixture.id])
        if (a.fixture.competition.isNotBlank()) assertEquals(a.fixture.competition, set.competitions[a.fixture.id])
    }

    @Test
    fun competitionNamesMapToModelCodes() {
        assertEquals("INT_NL", LearningPredictionEngine.mlCompetition("UEFA Nations League"))
        assertEquals("RO1", LearningPredictionEngine.mlCompetition("Romanian SuperLiga"))
        assertEquals("Something else", LearningPredictionEngine.mlCompetition("Something else"))
    }
}
