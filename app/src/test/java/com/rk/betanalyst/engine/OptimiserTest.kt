package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.Selection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.ln

/** Expected values from `python3 tools/engine_reference.py` (optimiser_demo). */
class OptimiserTest {

    companion object {
        /** Same as OPT_STAGES in tools/engine_reference.py: (p, odds) per option. */
        val STAGES: List<List<Pair<Double, Double>>> = listOf(
            listOf(Pair(0.80, 1.22), Pair(0.55, 1.75), Pair(0.30, 3.10)),
            listOf(Pair(0.72, 1.35), Pair(0.50, 1.95), Pair(0.25, 3.80)),
            listOf(Pair(0.85, 1.15), Pair(0.60, 1.60), Pair(0.40, 2.40)),
            listOf(Pair(0.66, 1.45), Pair(0.45, 2.10), Pair(0.33, 2.90)),
            listOf(Pair(0.78, 1.25), Pair(0.52, 1.85), Pair(0.20, 4.60)),
            listOf(Pair(0.70, 1.38), Pair(0.48, 2.00), Pair(0.35, 2.70)),
        )

        fun leg(fixture: String, pick: String, p: Double, odds: Double?, market: Market = Market.MATCH_RESULT, label: String = "Home v Away") =
            Selection(
                fixtureId = fixture, matchLabel = label, kickoff = 0L, market = market, pick = pick, line = null,
                odds = odds, fairOdds = OddsMath.fairOdds(p), marketProbability = null, modelProbability = p,
                reasons = listOf("test"), risks = emptyList(), edge = false,
            )

        fun stagesOf(raw: List<List<Pair<Double, Double>>>): List<List<Selection>> =
            raw.mapIndexed { i, opts -> opts.mapIndexed { k, po -> leg("m$i", "o$k", po.first, po.second) } }

        /** Max sum ln(p * w) with product odds >= target, legs in [minLegs, maxLegs]; NEGATIVE_INFINITY if none. */
        fun bruteForce(stages: List<List<Selection>>, target: Double, minLegs: Int, maxLegs: Int, w: (Selection) -> Double): Double {
            var best = Double.NEGATIVE_INFINITY
            val lnT = ln(target)
            fun rec(i: Int, n: Int, score: Double, logOdds: Double) {
                if (n > maxLegs) return
                if (i == stages.size) {
                    if (n >= minLegs && logOdds >= lnT - 1e-12 && score > best) best = score
                    return
                }
                rec(i + 1, n, score, logOdds)
                for (s in stages[i]) {
                    val o = s.odds ?: s.fairOdds
                    rec(i + 1, n + 1, score + ln(s.modelProbability * w(s)), logOdds + ln(o))
                }
            }
            rec(0, 0, 0.0, 0.0)
            return best
        }
    }

    private val opt = BuilderOptimiser()
    private val one: (Selection) -> Double = { 1.0 }
    private val any: (List<Selection>, Selection) -> Boolean = { _, _ -> true }

    @Test
    fun hitsEachTargetWithMaximumProbability() {
        val stages = stagesOf(STAGES)
        val expected = mapOf(2.0 to 0.468, 5.0 to 0.1815, 20.0 to 0.0429)
        for (e in expected.entries) {
            val r = opt.bestMulti(stages, e.key, 2, 8, one, any)
            assertNotNull(r)
            r!!
            assertTrue(r.odds >= e.key - 1e-9)
            assertEquals(e.value, r.probability, 1e-9)
            assertEquals(bruteForce(stages, e.key, 2, 8, one), ln(r.probability), 1e-9)
            assertEquals(r.legs.size, r.legs.map { it.fixtureId }.distinct().size)
        }
        // LOW target 2.0: legs m2o1 (0.60 @ 1.60) and m4o0 (0.78 @ 1.25)
        val low = opt.bestMulti(stages, 2.0, 2, 8, one, any)!!
        assertEquals(listOf("m2#o1", "m4#o0"), low.legs.map { it.fixtureId + "#" + it.pick }.sorted())
    }

    @Test
    fun matchesBruteForceOnPseudoRandomSets() {
        var seed = 12345L
        fun next(): Double {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 11) % 1_000_000L).toDouble() / 1_000_000.0
        }
        for (set in 0 until 20) {
            val raw = mutableListOf<List<Pair<Double, Double>>>()
            for (i in 0 until 6) {
                val opts = mutableListOf<Pair<Double, Double>>()
                for (k in 0 until 4) {
                    val p = 0.2 + 0.7 * next()
                    val odds = maxOf(1.02, Fmt.round2(1.0 / p * (0.88 + 0.17 * next())))
                    opts.add(Pair(p, odds))
                }
                raw.add(opts)
            }
            val stages = stagesOf(raw)
            for (t in listOf(2.0, 5.0, 20.0)) {
                val r = opt.bestMulti(stages, t, 2, 8, one, any)
                val brute = bruteForce(stages, t, 2, 8, one)
                if (r == null) {
                    assertEquals(Double.NEGATIVE_INFINITY, brute, 0.0)
                } else {
                    assertEquals("set $set target $t", brute, ln(r.probability), 1e-9)
                }
            }
        }
    }

    @Test
    fun weightsPreferEdgeAndRespectMaxLegs() {
        val stages = stagesOf(STAGES)
        assertNull(opt.bestMulti(stages, 20.0, 2, 2, one, any)) // 20.0 needs 3+ legs here
        val r = opt.bestMulti(stages, 2.0, 2, 8, { s -> if (s.fixtureId == "m0" && s.pick == "o1") 1.5 else 1.0 }, any)!!
        assertTrue(r.legs.any { it.fixtureId == "m0" && it.pick == "o1" })
    }

    @Test
    fun correlationJointMatchesReference() {
        val rho3 = arrayOf(doubleArrayOf(0.0, 0.25, 0.0), doubleArrayOf(0.25, 0.0, 0.20), doubleArrayOf(0.0, 0.20, 0.0))
        assertEquals(0.422371, Correlation.joint(listOf(0.80, 0.75, 0.60), rho3), 1e-6)
        val pos = arrayOf(doubleArrayOf(0.0, 0.35), doubleArrayOf(0.35, 0.0))
        assertEquals(0.372992, Correlation.joint(listOf(0.55, 0.52), pos), 1e-6)
        val neg = arrayOf(doubleArrayOf(0.0, -0.15), doubleArrayOf(-0.15, 0.0))
        assertEquals(0.329658, Correlation.joint(listOf(0.70, 0.52), neg), 1e-6)
        val zero = arrayOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, 0.0))
        assertEquals(0.6 * 0.7, Correlation.joint(listOf(0.6, 0.7), zero), 1e-12)
    }

    @Test
    fun correlationStaysWithinFrechetBounds() {
        val strong = arrayOf(doubleArrayOf(0.0, 0.9), doubleArrayOf(0.9, 0.0))
        assertEquals(0.891, Correlation.joint(listOf(0.9, 0.9), strong), 1e-9)
        val anti = arrayOf(doubleArrayOf(0.0, -0.9), doubleArrayOf(-0.9, 0.0))
        assertEquals(0.0, Correlation.joint(listOf(0.3, 0.3), anti), 1e-12)
        val anti3 = arrayOf(doubleArrayOf(0.0, -0.9, -0.9), doubleArrayOf(-0.9, 0.0, -0.9), doubleArrayOf(-0.9, -0.9, 0.0))
        val j3 = Correlation.joint(listOf(0.9, 0.9, 0.9), anti3)
        assertEquals(0.702332, j3, 1e-6)
        assertTrue(j3 >= 0.7 - 1e-12 && j3 <= 0.9)
        // many strongly positive pairs never exceed the weakest leg
        val ps = listOf(0.6, 0.65, 0.7, 0.75, 0.8)
        val all = Array(5) { a -> DoubleArray(5) { b -> if (a == b) 0.0 else 0.9 } }
        val j = Correlation.joint(ps, all)
        assertTrue(j <= 0.6 + 1e-12)
        assertTrue(j >= 0.0)
    }

    @Test
    fun correlationTagsAndTable() {
        val label = "Alder v Ironwood"
        val dc = leg("f", "1X", 0.8, 1.2, Market.DOUBLE_CHANCE, label)
        val awayUnder = leg("f", "Ironwood Under 1.5 goals", 0.75, null, Market.TEAM_GOALS, label)
        val over = leg("f", "Over 2.5", 0.55, 1.9, Market.TOTAL_GOALS, label)
        val btts = leg("f", "BTTS Yes", 0.52, 1.9, Market.BTTS, label)
        assertEquals("HOME_SIDE", Correlation.tag(dc))
        assertEquals("AWAY_BLANK", Correlation.tag(awayUnder))
        assertEquals(0.25, Correlation.rho(Correlation.tag(dc), Correlation.tag(awayUnder)), 1e-12)
        assertEquals(0.35, Correlation.rho(Correlation.tag(over), Correlation.tag(btts)), 1e-12)
        assertEquals(-0.15, Correlation.rho("GOALS_LOW", "BTTS_YES"), 1e-12)
        assertTrue(Correlation.jointForLegs(listOf(dc, awayUnder)) > 0.8 * 0.75)
    }

    @Test
    fun sameGameSearchRespectsRangeAndContradictions() {
        val label = "Alder v Ironwood"
        val cands = listOf(
            leg("f", "1X", 0.82, 1.22, Market.DOUBLE_CHANCE, label),
            leg("f", "1", 0.62, 1.60, Market.MATCH_RESULT, label),
            leg("f", "Under 3.5", 0.80, 1.25, Market.TOTAL_GOALS, label),
            leg("f", "Under 1.5", 0.30, 3.00, Market.TOTAL_GOALS, label),
            leg("f", "BTTS No", 0.58, 1.65, Market.BTTS, label),
            leg("f", "BTTS Yes", 0.42, 2.20, Market.BTTS, label),
            leg("f", "Alder Over 0.5 goals", 0.78, null, Market.TEAM_GOALS, label),
            leg("f", "Ironwood Under 1.5 goals", 0.80, null, Market.TEAM_GOALS, label),
        )
        val r = opt.bestSameGame(cands, 3, 5, 2.0, 4.0, one)
        assertNotNull(r)
        r!!
        val fair = 1.0 / r.probability
        assertTrue("fair $fair", fair >= 2.0 - 1e-9 && fair <= 4.0 + 1e-9)
        assertTrue(r.legs.size in 3..5)
        assertFalse(opt.contradicts(r.legs))
        assertEquals(r.legs.size, r.legs.map { opt.sameGameGroup(it) }.distinct().size)
        assertTrue(opt.contradicts(listOf(cands[3], cands[5]))) // Under 1.5 + BTTS Yes
        assertTrue(opt.contradicts(listOf(cands[1], leg("f", "Alder Under 0.5 goals", 0.2, null, Market.TEAM_GOALS, label))))
        // exhaustive check: no valid in-range combination has a higher joint probability
        var best = 0.0
        val n = cands.size
        for (mask in 1 until (1 shl n)) {
            val legs = (0 until n).filter { ((mask shr it) and 1) == 1 }.map { cands[it] }
            if (legs.size !in 3..5) continue
            if (legs.map { opt.sameGameGroup(it) }.distinct().size != legs.size) continue
            if (opt.contradicts(legs)) continue
            val j = Correlation.jointForLegs(legs)
            if (1.0 / j < 2.0 - 1e-9 || 1.0 / j > 4.0 + 1e-9) continue
            if (j > best) best = j
        }
        assertEquals(best, r.probability, 1e-12)
        // python reference (sgb_demo): Under 3.5 + BTTS No + Ironwood Under 1.5 goals, joint 0.486262
        assertEquals(0.486262, r.probability, 1e-6)
        assertTrue(exp(r.score) > 0.0)
    }
}
