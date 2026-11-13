package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.Selection
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln

/** Result of an optimiser run: legs plus the probability actually achieved. */
data class OptimisedLegs(val legs: List<Selection>, val probability: Double, val odds: Double, val score: Double)

/**
 * Leg-combination search for the builders. Mirrors beam_optimise / brute_force in tools/engine_reference.py.
 *
 * Multi builders ([bestMulti]): stages = matches (or single legs when legs may share a match); pick at most one
 * option per stage. Objective: maximise sum ln(p * weight) subject to product(odds) >= target and
 * minLegs <= legs <= maxLegs. Weight = preference factor (edge bonus / risk penalty, see SuggestionBuilder);
 * with weight 1 this is "maximum combined probability". Beam search over stages:
 *   - every state either skips the stage or adds one compatible option;
 *   - a state that reaches the target with >= minLegs legs is a finished candidate and is not extended
 *     (any extra leg lowers the probability);
 *   - unfinished states are ranked by score - max(0, ln target - ln odds) (one unit of log-probability per unit
 *     of log-odds still missing, which is exact at fair prices) and the best [beamWidth] are kept.
 * Deterministic: ties are broken by a key built from fixture id, market and pick.
 * On random 7-match x 4-option sets it matched brute force in 900 of 900 cases (python reference).
 *
 * Same-game builder ([bestSameGame]): exhaustive over one leg per market group (top 3 per group, best 8 groups),
 * 3..5 legs, joint probability from [Correlation]; maximise weighted joint subject to 1/joint within
 * [minFairOdds, maxFairOdds]; when nothing lands in the range, the combination closest to it (log distance).
 */
class BuilderOptimiser(private val beamWidth: Int = 200) {

    private class State(val legs: List<Selection>, val score: Double, val logOdds: Double, val logP: Double) {
        val key: String by lazy { legs.map { legKey(it) }.sorted().joinToString("|") }
    }

    companion object {
        private val LINE_IN_PICK = Regex("(?:Over|Under)\\s+(\\d+(?:\\.\\d+)?)")
        fun legKey(s: Selection): String = s.fixtureId + "#" + s.market.name + "#" + s.pick

        fun price(s: Selection): Double = s.odds ?: s.fairOdds
    }

    private fun better(a: State, b: State?): Boolean {
        if (b == null) return true
        if (a.score > b.score + 1e-12) return true
        if (a.score < b.score - 1e-12) return false
        if (a.logP > b.logP + 1e-12) return true
        if (a.logP < b.logP - 1e-12) return false
        if (a.legs.size != b.legs.size) return a.legs.size < b.legs.size
        return a.key < b.key
    }

    fun bestMulti(
        stages: List<List<Selection>>,
        targetOdds: Double,
        minLegs: Int,
        maxLegs: Int,
        weight: (Selection) -> Double,
        compatible: (List<Selection>, Selection) -> Boolean,
    ): OptimisedLegs? {
        val lnTarget = ln(maxOf(targetOdds, 1.0001))
        var beam: List<State> = listOf(State(emptyList(), 0.0, 0.0, 0.0))
        var best: State? = null
        for (stage in stages) {
            val next = mutableListOf<State>()
            for (st in beam) {
                next.add(st)
                if (st.legs.size >= maxLegs) continue
                for (c in stage) {
                    val p = c.modelProbability
                    val o = price(c)
                    if (p <= 0.0 || o <= 1.0) continue
                    if (!compatible(st.legs, c)) continue
                    val w = weight(c)
                    val ns = State(st.legs + c, st.score + ln(p * w), st.logOdds + ln(o), st.logP + ln(p))
                    if (ns.legs.size >= minLegs && ns.logOdds >= lnTarget - 1e-12) {
                        if (better(ns, best)) best = ns
                        continue
                    }
                    if (ns.legs.size < maxLegs) next.add(ns)
                }
            }
            beam = next.sortedWith(Comparator<State> { x, y ->
                val px = x.score - maxOf(0.0, lnTarget - x.logOdds)
                val py = y.score - maxOf(0.0, lnTarget - y.logOdds)
                if (px > py + 1e-12) -1 else if (px < py - 1e-12) 1 else x.key.compareTo(y.key)
            }).take(beamWidth)
        }
        val b = best ?: return null
        var odds = 1.0
        var prob = 1.0
        for (l in b.legs) {
            odds *= price(l)
            prob *= l.modelProbability
        }
        return OptimisedLegs(b.legs, prob, odds, b.score)
    }

    // ------------------------------------------------------------------ same-game builder

    /** Market group used to allow at most one leg per group in a same-game builder. */
    fun sameGameGroup(s: Selection): String {
        val home = s.matchLabel.substringBefore(" v ").trim()
        val side = if (home.isNotEmpty() && s.pick.startsWith("$home ")) "H" else "A"
        return when (s.market) {
            Market.MATCH_RESULT, Market.DOUBLE_CHANCE -> "RESULT"
            Market.TOTAL_GOALS -> "TOTAL"
            Market.BTTS -> "BTTS"
            Market.TEAM_GOALS -> "TEAMGOALS_$side"
            Market.TEAM_SHOTS_ON_TARGET -> "SOT_$side"
            Market.GOALKEEPER_SAVES -> "SAVES_$side"
            Market.TEAM_FOULS -> "FOULS_$side"
            Market.CARDS_TOTAL, Market.TEAM_CARDS -> "CARDS"
            Market.CORNERS_TOTAL, Market.TEAM_CORNERS -> "CORNERS"
            Market.PLAYER_SHOTS_ON_TARGET, Market.PLAYER_SCORE_OR_ASSIST -> "PLAYER_" + s.pick.substringBefore(" ")
        }
    }

    /** Hard contradictions inside one match (e.g. Under 1.5 with BTTS Yes, home win with home Under 0.5). */
    /** The goal line of an over/under leg: [Selection.line], else parsed from the pick text ("Over 2.5", "X Under 0.5 goals"). */
    internal fun lineOf(s: Selection): Double? {
        s.line?.let { return it }
        val m = LINE_IN_PICK.find(s.pick) ?: return null
        return m.groupValues[1].toDoubleOrNull()
    }

    fun contradicts(legs: List<Selection>): Boolean {
        var impliedGoals = 0
        var bttsYes = false
        var bttsNo = false
        var homeBlank = false
        var awayBlank = false
        var homeScores = false
        var awayScores = false
        var homeWin = false
        var awayWin = false
        val unders = mutableListOf<Double>()
        for (s in legs) {
            val home = s.matchLabel.substringBefore(" v ").trim()
            val isHome = home.isNotEmpty() && s.pick.startsWith("$home ")
            when (s.market) {
                Market.BTTS -> {
                    if (s.pick.endsWith("Yes")) {
                        bttsYes = true
                    } else {
                        bttsNo = true
                    }
                }
                Market.MATCH_RESULT -> {
                    if (s.pick == "1") homeWin = true
                    if (s.pick == "2") awayWin = true
                    if (s.pick == "1" || s.pick == "2") impliedGoals = maxOf(impliedGoals, 1)
                }
                Market.TOTAL_GOALS -> {
                    val l = lineOf(s)
                    if (l != null) {
                        if (s.pick.startsWith("Under")) {
                            unders.add(l)
                        } else {
                            impliedGoals = maxOf(impliedGoals, floor(l).toInt() + 1)
                        }
                    }
                }
                Market.TEAM_GOALS -> {
                    val l = lineOf(s)
                    if (l != null) {
                        if (s.pick.contains("Over")) {
                            impliedGoals = maxOf(impliedGoals, floor(l).toInt() + 1)
                            if (isHome) {
                                homeScores = true
                            } else {
                                awayScores = true
                            }
                        } else if (l < 1.0) {
                            if (isHome) {
                                homeBlank = true
                            } else {
                                awayBlank = true
                            }
                        }
                    }
                }
                else -> {}
            }
        }
        if (bttsYes) impliedGoals = maxOf(impliedGoals, 2)
        for (u in unders) if (impliedGoals.toDouble() > u) return true
        if (bttsYes && (homeBlank || awayBlank)) return true
        if (bttsNo && homeScores && awayScores) return true
        if (homeWin && homeBlank) return true
        if (awayWin && awayBlank) return true
        if (homeBlank && homeScores) return true
        if (awayBlank && awayScores) return true
        return false
    }

    fun bestSameGame(
        candidates: List<Selection>,
        minLegs: Int,
        maxLegs: Int,
        minFairOdds: Double,
        maxFairOdds: Double,
        weight: (Selection) -> Double,
    ): OptimisedLegs? {
        // top 3 legs per group by weighted probability, then the 8 groups with the best top leg
        val byGroup = candidates.groupBy { sameGameGroup(it) }
        val groups = mutableListOf<List<Selection>>()
        for (e in byGroup.entries.sortedBy { it.key }) {
            val top = e.value.sortedWith(Comparator<Selection> { x, y ->
                val wx = x.modelProbability * weight(x)
                val wy = y.modelProbability * weight(y)
                if (wx > wy + 1e-12) -1 else if (wx < wy - 1e-12) 1 else legKey(x).compareTo(legKey(y))
            }).take(3)
            if (top.isNotEmpty()) groups.add(top)
        }
        val chosenGroups = groups.sortedWith(Comparator<List<Selection>> { x, y ->
            val bx = x[0].modelProbability * weight(x[0])
            val by = y[0].modelProbability * weight(y[0])
            if (bx > by + 1e-12) -1 else if (bx < by - 1e-12) 1 else legKey(x[0]).compareTo(legKey(y[0]))
        }).take(8)

        val lnMin = ln(minFairOdds)
        val lnMax = ln(maxFairOdds)
        var bestIn: OptimisedLegs? = null
        var bestOut: OptimisedLegs? = null
        var bestOutDist = Double.MAX_VALUE
        val current = mutableListOf<Selection>()

        fun evaluate() {
            if (current.size < minLegs || current.size > maxLegs) return
            if (contradicts(current)) return
            val legs = current.toList()
            val joint = Correlation.jointForLegs(legs)
            if (joint <= 0.0) return
            var w = 1.0
            var odds = 1.0
            for (l in legs) {
                w *= weight(l)
                odds *= price(l)
            }
            val score = ln(joint * w)
            val fair = -ln(joint)
            val cand = OptimisedLegs(legs, joint, odds, score)
            if (fair >= lnMin - 1e-12 && fair <= lnMax + 1e-12) {
                val b = bestIn
                if (b == null || score > b.score + 1e-12 ||
                    (abs(score - b.score) <= 1e-12 && keyOf(legs) < keyOf(b.legs))
                ) bestIn = cand
            } else {
                val dist = if (fair < lnMin) lnMin - fair else fair - lnMax
                val b = bestOut
                if (b == null || dist < bestOutDist - 1e-12 ||
                    (abs(dist - bestOutDist) <= 1e-12 && score > b.score)
                ) {
                    bestOut = cand
                    bestOutDist = dist
                }
            }
        }

        fun dfs(g: Int) {
            if (g == chosenGroups.size || current.size == maxLegs) {
                evaluate()
                return
            }
            dfs(g + 1)
            for (s in chosenGroups[g]) {
                current.add(s)
                dfs(g + 1)
                current.removeAt(current.size - 1)
            }
        }
        dfs(0)
        return bestIn ?: bestOut
    }

    private fun keyOf(legs: List<Selection>): String = legs.map { legKey(it) }.sorted().joinToString("|")
}
