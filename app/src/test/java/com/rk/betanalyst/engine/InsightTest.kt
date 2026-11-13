package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Calibration
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.NewsInsight
import com.rk.betanalyst.core.ProviderPrediction
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.StandingsContext
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.TournamentRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** News nudges, provider blend and standings context. Triplet values from tools/engine_reference.py. */
class InsightTest {

    private val engine = DefaultPredictionEngine()
    private val rules = TournamentRules()
    private val now = EngineTestData.NOW

    private fun analyse(input: MatchInput, params: LearnedParams = LearnedParams()): MatchAnalysis =
        engine.analyse(input, params, rules, now)

    private fun pick(a: MatchAnalysis, market: Market, pick: String): Selection =
        a.selections.first { it.market == market && it.pick == pick }

    private fun insight(
        adjustments: Map<String, Double> = emptyMap(),
        confidence: Double = 1.0,
        homeNews: TeamNews? = null,
        motivation: String? = null,
    ) = NewsInsight(
        fixtureId = "t:2",
        researchedAt = now,
        homeNews = homeNews,
        awayNews = null,
        motivation = motivation,
        adjustments = adjustments,
        adjustmentReasons = adjustments.keys.associateWith { "Key striker ruled out ($it)" },
        sources = listOf("https://example.org/news"),
        summary = "test",
        confidence = confidence,
    )

    @Test
    fun tripletNudgeMatchesReference() {
        val a = NewsAdjuster.nudgeTriplet(doubleArrayOf(0.5, 0.3, 0.2), doubleArrayOf(-0.04, 0.0, 0.0))
        assertEquals(0.46, a[0], 1e-9)
        assertEquals(0.324, a[1], 1e-9)
        assertEquals(0.216, a[2], 1e-9)
        val b = NewsAdjuster.nudgeTriplet(doubleArrayOf(0.5, 0.3, 0.2), doubleArrayOf(0.05, 0.0, -0.05))
        assertEquals(0.55, b[0], 1e-6)
        assertEquals(0.291898, b[1], 1e-6)
        assertEquals(0.158102, b[2], 1e-6)
        assertEquals(1.0, b[0] + b[1] + b[2], 1e-12)
        for (i in 0 until 3) assertTrue(abs(b[i] - doubleArrayOf(0.5, 0.3, 0.2)[i]) <= 0.05 + 1e-12)
    }

    @Test
    fun adjusterScalesAndClamps() {
        val adj = NewsAdjuster(insight(mapOf("DOUBLE_CHANCE|X2" to 0.05, "TOTAL_GOALS|Over 2.5" to 0.30), confidence = 0.8), 1.0)
        assertEquals(0.04, adj.raw(Market.DOUBLE_CHANCE, "X2"), 1e-12)
        assertEquals(0.05, adj.raw(Market.TOTAL_GOALS, "Over 2.5"), 1e-12) // 0.30 * 0.8 clamped to 0.05
        assertEquals(-0.04, adj.tripletDeltas()[0], 1e-12)                  // X2 up == home down
        assertEquals(0.05, adj.pair(Market.TOTAL_GOALS, "Over 2.5", "Under 2.5"), 1e-12)
        assertEquals(-0.05, adj.pair(Market.TOTAL_GOALS, "Under 2.5", "Over 2.5"), 1e-12)
        val none = NewsAdjuster(null, 1.0)
        assertTrue(none.isEmpty)
        assertEquals(0.0, none.raw(Market.DOUBLE_CHANCE, "X2"), 0.0)
        // case-insensitive keys
        val lower = NewsAdjuster(insight(mapOf("double_chance|x2" to 0.02)), 1.0)
        assertEquals(0.02, lower.raw(Market.DOUBLE_CHANCE, "X2"), 1e-12)
    }

    @Test
    fun newsNudgesKeepMarketsConsistent() {
        val base = analyse(EngineTestData.input(2))
        val ins = insight(mapOf("DOUBLE_CHANCE|X2" to 0.05, "TOTAL_GOALS|Under 2.5" to 0.03))
        val a = analyse(EngineTestData.input(2).copy(insight = ins))
        assertTrue(a.flags.contains(EngineFlags.AI_ADJ))
        assertFalse(base.flags.contains(EngineFlags.AI_ADJ))
        val p1 = pick(a, Market.MATCH_RESULT, "1").modelProbability
        val px = pick(a, Market.MATCH_RESULT, "X").modelProbability
        val p2 = pick(a, Market.MATCH_RESULT, "2").modelProbability
        assertEquals(1.0, p1 + px + p2, 1e-9)
        assertEquals(p1 + px, pick(a, Market.DOUBLE_CHANCE, "1X").modelProbability, 1e-9)
        assertEquals(px + p2, pick(a, Market.DOUBLE_CHANCE, "X2").modelProbability, 1e-9)
        assertEquals(p1 + p2, pick(a, Market.DOUBLE_CHANCE, "12").modelProbability, 1e-9)
        // X2 +5 points == home -5 points exactly; no 1X2 selection moves more than 5 points
        assertEquals(pick(base, Market.DOUBLE_CHANCE, "X2").modelProbability + 0.05, pick(a, Market.DOUBLE_CHANCE, "X2").modelProbability, 1e-9)
        for (p in listOf("1", "X", "2")) {
            val d = pick(a, Market.MATCH_RESULT, p).modelProbability - pick(base, Market.MATCH_RESULT, p).modelProbability
            assertTrue("$p moved $d", abs(d) <= 0.05 + 1e-9)
        }
        assertEquals(1.0, a.pHome + a.pDraw + a.pAway, 1e-9)
        // two-way pair: under +3, over -3
        assertEquals(pick(base, Market.TOTAL_GOALS, "Under 2.5").modelProbability + 0.03, pick(a, Market.TOTAL_GOALS, "Under 2.5").modelProbability, 1e-9)
        assertEquals(pick(base, Market.TOTAL_GOALS, "Over 2.5").modelProbability - 0.03, pick(a, Market.TOTAL_GOALS, "Over 2.5").modelProbability, 1e-9)
        // reasons and settlement flags
        val x2 = pick(a, Market.DOUBLE_CHANCE, "X2")
        assertTrue(x2.reasons.any { it.startsWith("News: ") && it.contains("AI_ADJ") })
        assertEquals(listOf(EngineFlags.AI_ADJ), EngineFlags.selectionFlags(x2))
        assertTrue(EngineFlags.selectionFlags(pick(a, Market.TOTAL_GOALS, "Over 4.5")).isEmpty())
        // untouched market stays identical
        assertEquals(pick(base, Market.BTTS, "BTTS Yes").modelProbability, pick(a, Market.BTTS, "BTTS Yes").modelProbability, 1e-12)
    }

    @Test
    fun learnedTrustScalesNudges() {
        // AI-adjusted picks hit 21 of 40 vs 28 predicted -> ratio 0.75
        val cal = Calibration(
            predicted = listOf(0.0, 0.0, 0.0, 28.0, 0.0, 0.0),
            actual = listOf(0.0, 0.0, 0.0, 21.0, 0.0, 0.0),
            count = listOf(0, 0, 0, 40, 0, 0),
        )
        val params = LearnedParams(calibration = mapOf(EngineFlags.AI_CAL_ALL to cal))
        assertEquals(0.75, NewsAdjuster.trustScale(params), 1e-12)
        assertEquals(1.0, NewsAdjuster.trustScale(LearnedParams()), 0.0)
        val base = analyse(EngineTestData.input(2), params)
        val a = analyse(EngineTestData.input(2).copy(insight = insight(mapOf("DOUBLE_CHANCE|X2" to 0.05))), params)
        assertEquals(
            pick(base, Market.DOUBLE_CHANCE, "X2").modelProbability + 0.0375,
            pick(a, Market.DOUBLE_CHANCE, "X2").modelProbability, 1e-9,
        )
        assertTrue(pick(a, Market.DOUBLE_CHANCE, "X2").risks.any { it.startsWith("AI_ADJ:") })
    }

    @Test
    fun coachChangeAndAbsencesFromInsightCount() {
        val coach = insight(homeNews = TeamNews("h2", coachChangedAt = now - 3 * EngineTestData.DAY))
        val a = analyse(EngineTestData.input(2).copy(insight = coach))
        assertTrue(a.excluded)
        assertTrue(a.flags.contains(EngineFlags.COACH_CHANGE))
        val absent = insight(homeNews = TeamNews("h2", missingPlayers = listOf("A. One", "B. Two", "C. Three")))
        val b = analyse(EngineTestData.input(2).copy(insight = absent))
        assertFalse(b.excluded)
        assertTrue(b.flags.contains(EngineFlags.MISSING_KEY_PLAYERS))
        assertTrue(pick(b, Market.MATCH_RESULT, "1").risks.any { it.startsWith("MISSING_KEY_PLAYERS:") })
        // merging keeps the base list and removes duplicates
        val merged = MatchContext.mergeNews(TeamNews("h", listOf("A. One")), TeamNews("h", listOf("a. one", "D. Four")))!!
        assertEquals(listOf("A. One", "D. Four"), merged.missingPlayers)
    }

    @Test
    fun providerPredictionIsATenPercentOpinion() {
        val base = analyse(EngineTestData.input(2))
        val prov = ProviderPrediction(source = "API-Football", pHome = 0.60, pDraw = 0.25, pAway = 0.15, advice = "Double chance : home or draw")
        val a = analyse(EngineTestData.input(2).copy(providerPrediction = prov))
        assertEquals(0.9 * base.pHome + 0.1 * 0.60, a.pHome, 1e-12)
        assertEquals(0.9 * base.pDraw + 0.1 * 0.25, a.pDraw, 1e-12)
        assertEquals(1.0, a.pHome + a.pDraw + a.pAway, 1e-9)
        assertFalse(a.flags.contains(EngineFlags.AI_ADJ))
        assertTrue(pick(a, Market.MATCH_RESULT, "1").reasons.any { it.startsWith("API-Football prediction 60%/25%/15%") })
        // incomplete provider data is ignored
        val partial = analyse(EngineTestData.input(2).copy(providerPrediction = prov.copy(pDraw = null)))
        assertEquals(base.pHome, partial.pHome, 1e-12)
    }

    @Test
    fun standingsGiveFlagsButNoNumbers() {
        val base = analyse(EngineTestData.input(2))
        val st = StandingsContext(homePosition = 2, awayPosition = 10, groupSize = 20, homePoints = 31, awayPoints = 18)
        val a = analyse(EngineTestData.input(2).copy(standings = st))
        assertTrue(a.flags.contains(EngineFlags.MOTIVATION_HOME))
        assertFalse(a.flags.contains(EngineFlags.MOTIVATION_AWAY))
        assertEquals(base.pHome, a.pHome, 1e-12)
        assertTrue(pick(a, Market.MATCH_RESULT, "1").reasons.any { it.startsWith("MOTIVATION_HOME: Cedar are 2nd of 20, 31 pts") })
        val dead = analyse(EngineTestData.input(2).copy(standings = st.copy(note = "Dead rubber: both teams already decided")))
        assertTrue(dead.flags.contains(EngineFlags.DEAD_RUBBER))
        assertFalse(dead.flags.contains(EngineFlags.MOTIVATION_HOME))
        assertTrue(pick(dead, Market.MATCH_RESULT, "1").risks.any { it.startsWith("DEAD_RUBBER:") })
        val text = analyse(EngineTestData.input(2).copy(insight = insight(motivation = "Kapok need a win to avoid relegation")))
        assertTrue(text.flags.contains(EngineFlags.MOTIVATION_AWAY))
        assertEquals("1st", MatchContext.ordinal(1))
        assertEquals("12th", MatchContext.ordinal(12))
        assertEquals("23rd", MatchContext.ordinal(23))
    }
}
