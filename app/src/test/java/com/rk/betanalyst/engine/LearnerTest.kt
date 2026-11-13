package com.rk.betanalyst.engine

import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.SettledSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnerTest {

    private val learner = DefaultLearner()

    private fun s(
        market: Market,
        pick: String,
        predicted: Double,
        won: Boolean,
        marketP: Double? = null,
        flags: List<String> = emptyList(),
    ) = SettledSelection(market, pick, predicted, marketP, won, flags, settledAt = 0L)

    @Test
    fun calibrationBinsAndSettledCount() {
        val items = (0 until 25).map { s(Market.TOTAL_GOALS, "Over 1.5", 0.75, it < 15) }
        val p = learner.update(LearnedParams(), items)
        val cal = p.calibration.getValue("TOTAL_GOALS")
        assertEquals(25, cal.count[3])
        assertEquals(18.75, cal.predicted[3], 1e-9)
        assertEquals(15.0, cal.actual[3], 1e-9)
        assertEquals(25, p.settledCount)
        // 15/18.75 = 0.8 -> 0.75 shifts toward 0.60 by 25/45 of the gap, i.e. to 0.6667
        assertEquals(0.666667, Calibrator.adjust(0.75, cal), 1e-5)
    }

    @Test
    fun marketWeightMovesOnlyWithThirtySamples() {
        // our estimate (0.8) beat the market (0.6) on picks that all won
        val better = (0 until 30).map { s(Market.MATCH_RESULT, "1X", 0.8, true, 0.6) }
        assertEquals(0.68, learner.update(LearnedParams(), better).marketWeight, 1e-9)
        val worse = (0 until 30).map { s(Market.MATCH_RESULT, "1X", 0.6, true, 0.8) }
        assertEquals(0.72, learner.update(LearnedParams(), worse).marketWeight, 1e-9)
        val few = (0 until 29).map { s(Market.MATCH_RESULT, "1X", 0.8, true, 0.6) }
        assertEquals(0.70, learner.update(LearnedParams(), few).marketWeight, 1e-9)
        // bounded at 0.5
        assertEquals(0.5, learner.update(LearnedParams(marketWeight = 0.5), better).marketWeight, 1e-9)
    }

    @Test
    fun drawInflationRisesWhenDrawsBeatStraightWins() {
        val items = mutableListOf<SettledSelection>()
        for (i in 0 until 6) items.add(s(Market.MATCH_RESULT, "1", 0.6, false, flags = listOf(EngineFlags.RESULT_DRAW)))
        for (i in 0 until 4) items.add(s(Market.MATCH_RESULT, "1", 0.6, true, flags = listOf(EngineFlags.RESULT_HOME)))
        // expected draws = 10 * 0.4 * 0.55 = 2.2, observed 6 -> +0.02
        assertEquals(1.02, learner.update(LearnedParams(), items).drawInflation, 1e-9)
        assertEquals(1.3, learner.update(LearnedParams(drawInflation = 1.3), items).drawInflation, 1e-9)
        // without result flags nothing changes
        val noFlags = (0 until 12).map { s(Market.MATCH_RESULT, "2", 0.6, false) }
        assertEquals(1.0, learner.update(LearnedParams(), noFlags).drawInflation, 1e-9)
    }

    @Test
    fun lessonsAreSentences() {
        val items = mutableListOf<SettledSelection>()
        for (i in 0 until 4) items.add(s(Market.MATCH_RESULT, "1", 0.6, false, flags = listOf(EngineFlags.RESULT_DRAW)))
        for (i in 0 until 5) items.add(s(Market.MATCH_RESULT, "2", 0.6, true, flags = listOf(EngineFlags.RESULT_AWAY)))
        val lessons = learner.lessons(LearnedParams(), items)
        assertTrue(lessons.contains("Draws: draws beat 4 of 9 straight-win picks — double chance preferred."))
        assertTrue(lessons.any { it.startsWith("Calibration: Match result (1/X/2) won 5 of 9") })
        assertTrue(learner.lessons(LearnedParams(), emptyList())[0].startsWith("Calibration: no settled selections yet"))
    }

    @Test
    fun aiAdjustedPicksAreCalibratedSeparately() {
        val ai = listOf(EngineFlags.AI_ADJ)
        val items = (0 until 18).map { s(Market.DOUBLE_CHANCE, "X2", 0.64, it < 12, flags = ai) } +
            (0 until 5).map { s(Market.DOUBLE_CHANCE, "1X", 0.75, true) }
        val p = learner.update(LearnedParams(), items)
        assertEquals(18, p.calibration.getValue("AI_ADJ:DOUBLE_CHANCE").count[2])
        assertEquals(18, p.calibration.getValue(EngineFlags.AI_CAL_ALL).count.sum())
        assertEquals(5, p.calibration.getValue("DOUBLE_CHANCE").count.sum()) // plain key: non-AI picks only
        val lessons = learner.lessons(p, items)
        assertTrue(lessons.contains("AI adjustments: 12 of 18 AI-adjusted picks hit vs 64% predicted."))
        assertEquals(1.0, NewsAdjuster.trustScale(p), 0.0) // < 30 samples: full trust
    }

    @Test
    fun underperformingAiLowersTrust() {
        val items = (0 until 36).map { s(Market.TOTAL_GOALS, "Under 2.5", 0.7, it < 18, flags = listOf(EngineFlags.AI_ADJ)) }
        val p = learner.update(LearnedParams(), items)
        // 18 hits vs 25.2 predicted -> ratio 0.714286
        assertEquals(0.714286, NewsAdjuster.trustScale(p), 1e-6)
        val lessons = learner.lessons(p, items)
        assertTrue(lessons.any { it.startsWith("AI adjustments: AI-adjusted picks hit 50% vs 70% predicted over 36 picks — trust them less") })
        val prefixes = listOf("AI adjustments:", "Calibration:", "Markets:", "Draws:", "Flags:", "Model weights:", "Staking:", "Builders:")
        for (l in lessons) assertTrue(l, prefixes.any { l.startsWith(it) })
    }

    @Test
    fun emptyUpdateKeepsParams() {
        val p = LearnedParams(marketWeight = 0.66)
        assertEquals(p, learner.update(p, emptyList()))
    }
}
