package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.Selection
import kotlin.math.sqrt

/**
 * Same-game correlation model. Mirrors pair_joint / corr_joint in tools/engine_reference.py.
 *
 * Each leg gets a tag (HOME_SIDE, GOALS_LOW, BTTS_YES, AWAY_BLANK, ...). A symmetric table gives the
 * correlation rho between two leg indicators. For a pair, P(both) = pi*pj + rho*sqrt(pi(1-pi)pj(1-pj)),
 * clamped to the pair's Frechet bounds [max(0, pi+pj-1), min(pi, pj)]. For n legs:
 *     joint = prod(p) * prod_{i<j} P(i and j) / (pi*pj)     (pairwise / first-order Bahadur factor model)
 * clamped to [max(0, sum p - (n-1)), min p]. rho = 0 everywhere gives the plain product.
 *
 * Table (rho):
 *   HOME_SIDE (1 or 1X) & AWAY_BLANK (away Under team goals)    +0.25   (and AWAY_SIDE & HOME_BLANK)
 *   HOME_SIDE & HOME_SCORES                                      +0.20   (and AWAY_SIDE & AWAY_SCORES)
 *   HOME_SIDE & AWAY_SCORES                                      -0.15   (and AWAY_SIDE & HOME_SCORES)
 *   GOALS_HIGH (Over) & BTTS_YES +0.35;  GOALS_HIGH & BTTS_NO -0.20
 *   GOALS_LOW (Under) & BTTS_YES -0.15;  GOALS_LOW & BTTS_NO +0.25
 *   GOALS_HIGH & HOME_SCORES / AWAY_SCORES +0.25;  GOALS_LOW & HOME_BLANK / AWAY_BLANK +0.20
 *   GOALS_LOW & HOME_SCORES / AWAY_SCORES -0.10
 *   BTTS_YES & HOME_SCORES / AWAY_SCORES +0.30;  BTTS_NO & HOME_BLANK / AWAY_BLANK +0.30
 *   BTTS_YES & HOME_BLANK / AWAY_BLANK -0.30
 *   HOME_ATTACK (home SOT over / away GK saves over) & HOME_SCORES +0.20, & HOME_SIDE +0.15, & GOALS_HIGH +0.10
 *   (same for AWAY_ATTACK)
 *   DRAW & GOALS_LOW +0.15;  NO_DRAW (12) & GOALS_HIGH +0.10
 *   CARDS_HIGH & FOULS_HIGH +0.20;  CORNERS_HIGH & GOALS_HIGH +0.05
 *   anything else 0.
 */
object Correlation {

    private val TABLE: Map<String, Double> = buildTable()

    private fun pairKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"

    private fun buildTable(): Map<String, Double> {
        val m = mutableMapOf<String, Double>()
        fun put(a: String, b: String, r: Double) {
            m[pairKey(a, b)] = r
        }
        for (side in listOf("HOME", "AWAY")) {
            val other = if (side == "HOME") "AWAY" else "HOME"
            put("${side}_SIDE", "${other}_BLANK", 0.25)
            put("${side}_SIDE", "${side}_SCORES", 0.20)
            put("${side}_SIDE", "${other}_SCORES", -0.15)
            put("GOALS_HIGH", "${side}_SCORES", 0.25)
            put("GOALS_LOW", "${side}_BLANK", 0.20)
            put("GOALS_LOW", "${side}_SCORES", -0.10)
            put("BTTS_YES", "${side}_SCORES", 0.30)
            put("BTTS_NO", "${side}_BLANK", 0.30)
            put("BTTS_YES", "${side}_BLANK", -0.30)
            put("${side}_ATTACK", "${side}_SCORES", 0.20)
            put("${side}_ATTACK", "${side}_SIDE", 0.15)
            put("${side}_ATTACK", "GOALS_HIGH", 0.10)
        }
        put("GOALS_HIGH", "BTTS_YES", 0.35)
        put("GOALS_HIGH", "BTTS_NO", -0.20)
        put("GOALS_LOW", "BTTS_YES", -0.15)
        put("GOALS_LOW", "BTTS_NO", 0.25)
        put("DRAW", "GOALS_LOW", 0.15)
        put("NO_DRAW", "GOALS_HIGH", 0.10)
        put("CARDS_HIGH", "FOULS_HIGH", 0.20)
        put("CORNERS_HIGH", "GOALS_HIGH", 0.05)
        return m
    }

    fun rho(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return TABLE[pairKey(a, b)] ?: 0.0
    }

    private fun homeName(s: Selection): String = s.matchLabel.substringBefore(" v ").trim()

    private fun isHomeSubject(s: Selection): Boolean {
        val h = homeName(s)
        return h.isNotEmpty() && s.pick.startsWith("$h ")
    }

    /** Correlation tag of a leg ("" when it has no modelled correlation). */
    fun tag(s: Selection): String {
        val over = s.pick.contains("Over")
        val under = s.pick.contains("Under")
        val side = if (isHomeSubject(s)) "HOME" else "AWAY"
        return when (s.market) {
            Market.MATCH_RESULT -> when (s.pick) {
                "1" -> "HOME_SIDE"
                "2" -> "AWAY_SIDE"
                "X" -> "DRAW"
                else -> ""
            }
            Market.DOUBLE_CHANCE -> when (s.pick) {
                "1X" -> "HOME_SIDE"
                "X2" -> "AWAY_SIDE"
                "12" -> "NO_DRAW"
                else -> ""
            }
            Market.TOTAL_GOALS -> if (over) "GOALS_HIGH" else if (under) "GOALS_LOW" else ""
            Market.BTTS -> if (s.pick.endsWith("Yes")) "BTTS_YES" else if (s.pick.endsWith("No")) "BTTS_NO" else ""
            Market.TEAM_GOALS -> if (over) "${side}_SCORES" else if (under) "${side}_BLANK" else ""
            Market.TEAM_SHOTS_ON_TARGET -> if (over) "${side}_ATTACK" else ""
            // home keeper making many saves means the AWAY side attacks a lot
            Market.GOALKEEPER_SAVES -> if (over) (if (side == "HOME") "AWAY_ATTACK" else "HOME_ATTACK") else ""
            Market.CARDS_TOTAL, Market.TEAM_CARDS -> if (over) "CARDS_HIGH" else ""
            Market.TEAM_FOULS -> if (over) "FOULS_HIGH" else ""
            Market.CORNERS_TOTAL, Market.TEAM_CORNERS -> if (over) "CORNERS_HIGH" else ""
            else -> ""
        }
    }

    /** P(both) for one pair, clamped to the Frechet bounds. */
    fun pairJoint(pi: Double, pj: Double, rho: Double): Double {
        val v = pi * pj + rho * sqrt(pi * (1.0 - pi) * pj * (1.0 - pj))
        val lo = maxOf(0.0, pi + pj - 1.0)
        val hi = minOf(pi, pj)
        return v.coerceIn(lo, hi)
    }

    /** Joint probability for legs with probabilities [ps] and pairwise correlations rho[i][j]. */
    fun joint(ps: List<Double>, rho: Array<DoubleArray>): Double {
        val n = ps.size
        if (n == 0) return 0.0
        var j = 1.0
        for (p in ps) j *= p
        for (a in 0 until n) {
            for (b in a + 1 until n) {
                val pa = ps[a]
                val pb = ps[b]
                if (pa <= 0.0 || pb <= 0.0) return 0.0
                j *= pairJoint(pa, pb, rho[a][b]) / (pa * pb)
            }
        }
        var sum = 0.0
        var minP = 1.0
        for (p in ps) {
            sum += p
            if (p < minP) minP = p
        }
        val lo = maxOf(0.0, sum - (n - 1).toDouble())
        return j.coerceIn(lo, minP)
    }

    fun rhoMatrix(legs: List<Selection>): Array<DoubleArray> {
        val tags = legs.map { tag(it) }
        val n = legs.size
        val m = Array(n) { DoubleArray(n) }
        for (a in 0 until n) for (b in 0 until n) if (a != b) m[a][b] = rho(tags[a], tags[b])
        return m
    }

    /** Correlation-adjusted joint probability of same-game legs. */
    fun jointForLegs(legs: List<Selection>): Double = joint(legs.map { it.modelProbability }, rhoMatrix(legs))
}
