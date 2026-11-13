package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Calibration
import com.rk.betanalyst.core.TeamMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Expected values come from `python3 tools/engine_reference.py`. */
class MathTest {

    private val eps = 1e-5

    @Test
    fun marginRemovalThreeWay() {
        val p = OddsMath.marginFree3(2.10, 3.40, 3.60)
        assertNotNull(p)
        p!!
        assertEquals(0.454343, p[0], eps)
        assertEquals(0.280624, p[1], eps)
        assertEquals(0.265033, p[2], eps)
        assertEquals(1.0, p[0] + p[1] + p[2], 1e-12)
    }

    @Test
    fun marginRemovalDoubleChanceSumsToTwo() {
        val p = OddsMath.marginFreeDoubleChance(1.30, 1.33, 1.75)!!
        assertEquals(0.735213, p[0], eps)
        assertEquals(0.718629, p[1], eps)
        assertEquals(0.546158, p[2], eps)
        assertEquals(2.0, p[0] + p[1] + p[2], 1e-12)
    }

    @Test
    fun marginRemovalTwoWay() {
        val even = OddsMath.marginFree2(1.90, 1.90)!!
        assertEquals(0.5, even[0], 1e-12)
        val p = OddsMath.marginFree2(1.80, 2.05)!!
        assertEquals(0.532468, p[0], eps)
        assertEquals(0.467532, p[1], eps)
    }

    @Test
    fun invalidPricesGiveNull() {
        assertNull(OddsMath.marginFree3(1.0, 3.0, 4.0))
        assertNull(OddsMath.marginFree2(0.0, 1.9))
    }

    @Test
    fun scoreMatrixSumsToOneAndMatchesReference() {
        val m = ScoreMatrix.build(1.4, 1.1)
        assertEquals(1.0, m.total(), 1e-9)
        assertEquals(1.0, m.homeWin() + m.draw() + m.awayWin(), 1e-9)
        assertEquals(0.425401, m.homeWin(), eps)
        assertEquals(0.291627, m.draw(), eps)
        assertEquals(0.282971, m.awayWin(), eps)
        assertEquals(0.905274, m.totalOver(0.5), eps)
        assertEquals(0.725344, m.totalOver(1.5), eps)
        assertEquals(0.456187, m.totalOver(2.5), eps)
        assertEquals(0.242424, m.totalOver(3.5), eps)
        assertEquals(0.108822, m.totalOver(4.5), eps)
        assertEquals(1.0, m.totalOver(2.5) + m.totalUnder(2.5), 1e-9)
        assertEquals(0.515258, m.btts(), eps)
        assertEquals(0.753403, m.teamOver(true, 0.5), eps)
        assertEquals(0.667129, m.teamOver(false, 0.5), eps)
    }

    @Test
    fun drawInflationAndRho() {
        val inflated = ScoreMatrix.build(1.4, 1.1, ScoreMatrix.DEFAULT_RHO, 1.15)
        assertEquals(1.0, inflated.total(), 1e-9)
        assertEquals(0.407573, inflated.homeWin(), eps)
        assertEquals(0.321316, inflated.draw(), eps)
        assertEquals(0.271112, inflated.awayWin(), eps)
        val independent = ScoreMatrix.build(1.4, 1.1, 0.0, 1.0)
        assertEquals(0.438043, independent.homeWin(), eps)
        // Dixon-Coles with rho < 0 adds low-score draws
        assertTrue(ScoreMatrix.build(1.4, 1.1).draw() > independent.draw())
    }

    @Test
    fun countDistributions() {
        assertEquals(0.593430, Distributions.poissonAtLeast(0.9, 1), eps)
        val nb = Distributions.negBinPmf(5.0, 8.0, 40)
        var sum = 0.0
        var mean = 0.0
        var sq = 0.0
        for (x in nb.indices) {
            sum += nb[x]
            mean += x * nb[x]
            sq += x.toDouble() * x.toDouble() * nb[x]
        }
        assertEquals(1.0, sum, 1e-6)
        assertEquals(5.0, mean, 1e-4)
        assertEquals(8.125, sq - mean * mean, 1e-3)
        val total = Distributions.convolve(Distributions.negBinPmf(5.5, 8.0, 40), Distributions.negBinPmf(4.5, 8.0, 40))
        assertEquals(0.613870, Distributions.pOver(total, 8.5), eps)
        assertEquals(0.512152, Distributions.pOver(total, 9.5), eps)
        assertEquals(6.0, GoalModel.shrink(7.0, 5.0, 6.0), 1e-12)
    }

    @Test
    fun expectedGoalsMatchReference() {
        val hFor = listOf(2, 1, 3, 0, 2, 1, 2)
        val hAg = listOf(0, 1, 1, 0, 1, 0, 2)
        val aFor = listOf(0, 0, 0, 0, 1, 1, 0)
        val aAg = listOf(1, 2, 0, 3, 1, 2, 1)
        val homeForm = hFor.indices.map { i -> TeamMatch(10L - i, "X", "o", i % 2 == 0, hFor[i], hAg[i]) }
        val awayForm = aFor.indices.map { i -> TeamMatch(10L - i, "X", "o", i % 2 == 0, aFor[i], aAg[i]) }
        val h = GoalModel.teamRates(GoalModel.recentForm(homeForm, 7), null, 0.25)
        val a = GoalModel.teamRates(GoalModel.recentForm(awayForm, 7), null, 0.25)
        assertEquals(1.4925, h.attack, eps)
        assertEquals(0.9425, h.defence, eps)
        assertEquals(0.63, a.attack, eps)
        assertEquals(1.4175, a.defence, eps)
        val xg = GoalModel.expectedGoals(h, a, 0.25, false, 0, 0)
        assertEquals(1.692125, xg.first, eps)
        assertEquals(0.314833, xg.second, eps)
        val m = ScoreMatrix.build(xg.first, xg.second)
        assertEquals(0.713308, m.homeWin(), eps)
    }

    @Test
    fun friendliesAreIgnoredInForm() {
        val form = listOf(
            TeamMatch(3L, "Friendly", "o", true, 9, 0, friendly = true),
            TeamMatch(2L, "X", "o", true, 1, 1),
        )
        val recent = GoalModel.recentForm(form, 7)
        assertEquals(1, recent.size)
        assertEquals(1, recent[0].goalsFor)
    }

    @Test
    fun calibrationNeedsTwentySamplesAndIsCapped() {
        // bin 3 = [0.7, 0.8)
        fun cal(pred: Double, act: Double, n: Int) = Calibration(
            predicted = listOf(0.0, 0.0, 0.0, pred, 0.0, 0.0),
            actual = listOf(0.0, 0.0, 0.0, act, 0.0, 0.0),
            count = listOf(0, 0, 0, n, 0, 0),
        )
        assertEquals(0.70, Calibrator.adjust(0.75, cal(30.0, 27.0, 40)), eps)
        assertEquals(0.65, Calibrator.adjust(0.75, cal(30.0, 21.0, 40)), eps)
        assertEquals(0.65, Calibrator.adjust(0.75, cal(30.0, 10.0, 40)), eps) // capped at -10 points
        assertEquals(0.75, Calibrator.adjust(0.75, cal(15.0, 5.0, 19)), 1e-12) // too few samples
        assertEquals(0.75, Calibrator.adjust(0.75, null), 1e-12)
        val added = Calibrator.add(Calibration(), 0.75, true)
        assertEquals(1, added.count[3])
        assertEquals(0.75, added.predicted[3], 1e-12)
        assertEquals(1.0, added.actual[3], 1e-12)
        assertEquals(5, Calibrator.binIndex(Calibration(), 1.0))
    }

    @Test
    fun formatting() {
        assertEquals("72%", Fmt.pct(0.7249))
        assertEquals("1.50", Fmt.odds(1.5))
        assertEquals("2.5", Fmt.line(2.5))
        assertEquals("0.125", Fmt.dec(0.125, 3))
        assertEquals("-1.5", Fmt.dec(-1.5, 1))
        assertEquals("100", Fmt.dec(100.0, 0))
    }
}
