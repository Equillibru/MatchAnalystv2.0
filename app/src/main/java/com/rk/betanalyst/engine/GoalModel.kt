package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamStats
import kotlin.math.max
import kotlin.math.min

/** Attack = goals scored per match, defence = goals conceded per match (venue-neutral, shrunk). */
data class TeamRates(
    val attack: Double,
    val defence: Double,
    val effectiveSample: Double,
    val formMatches: Int,
)

/**
 * Expected goals per team. Mirrors team_rates / expected_goals in tools/engine_reference.py.
 *
 * 1. Recent form: last `formWindow` non-friendly matches, newest first.
 * 2. Light opponent adjustment: goals per match are capped at 4, so a 7-0 against a minnow counts as 4-0.
 * 3. Venue neutralisation: half the home advantage is taken off goals scored at home (and added to
 *    goals conceded at home), the reverse for away matches.
 * 4. Season stats (goals per match), when present, are blended in with weight 0.5 * min(matches, 10).
 * 5. Shrinkage toward the base rate 1.35 with a prior worth 3 matches.
 * 6. lambdaHome = attackH * defenceA / 1.35 + ha/2, lambdaAway = attackA * defenceH / 1.35 - ha/2
 *    (ha = 0 at a neutral venue); a team with 3+ missing players gets its lambda * 0.94.
 */
object GoalModel {
    const val BASE_GOALS = 1.35
    const val GOAL_CAP = 4
    const val PRIOR_MATCHES = 3.0
    const val MISSING_PLAYERS_FACTOR = 0.94
    const val MIN_LAMBDA = 0.15
    const val MAX_LAMBDA = 4.5

    fun recentForm(form: List<TeamMatch>, window: Int): List<TeamMatch> {
        val w = if (window > 0) window else 7
        return form.filter { !it.friendly }.sortedByDescending { it.date }.take(w)
    }

    fun teamRates(recent: List<TeamMatch>, stats: TeamStats?, homeAdvantage: Double): TeamRates {
        val half = homeAdvantage / 2.0
        var sumFor = 0.0
        var sumAgainst = 0.0
        for (m in recent) {
            var gf = min(m.goalsFor, GOAL_CAP).toDouble()
            var ga = min(m.goalsAgainst, GOAL_CAP).toDouble()
            if (m.home) {
                gf -= half
                ga += half
            } else {
                gf += half
                ga -= half
            }
            sumFor += max(0.0, gf)
            sumAgainst += max(0.0, ga)
        }
        val n = recent.size.toDouble()
        val statsFor = stats?.goalsFor
        val statsAgainst = stats?.goalsAgainst
        val ws = if (stats != null && statsFor != null && statsAgainst != null) 0.5 * min(stats.matches, 10).toDouble() else 0.0
        if (n + ws <= 0.0) return TeamRates(BASE_GOALS, BASE_GOALS, 0.0, 0)
        val rawAttack = (sumFor + ws * (statsFor ?: 0.0)) / (n + ws)
        val rawDefence = (sumAgainst + ws * (statsAgainst ?: 0.0)) / (n + ws)
        val neff = n + ws
        val attack = (neff * rawAttack + PRIOR_MATCHES * BASE_GOALS) / (neff + PRIOR_MATCHES)
        val defence = (neff * rawDefence + PRIOR_MATCHES * BASE_GOALS) / (neff + PRIOR_MATCHES)
        return TeamRates(attack, defence, neff, recent.size)
    }

    /** Returns (lambdaHome, lambdaAway). */
    fun expectedGoals(
        home: TeamRates,
        away: TeamRates,
        homeAdvantage: Double,
        neutral: Boolean,
        homeMissing: Int,
        awayMissing: Int,
    ): Pair<Double, Double> {
        val hAdv = if (neutral) 0.0 else homeAdvantage / 2.0
        var lh = home.attack * away.defence / BASE_GOALS + hAdv
        var la = away.attack * home.defence / BASE_GOALS - hAdv
        if (homeMissing >= 3) lh *= MISSING_PLAYERS_FACTOR
        if (awayMissing >= 3) la *= MISSING_PLAYERS_FACTOR
        return Pair(lh.coerceIn(MIN_LAMBDA, MAX_LAMBDA), la.coerceIn(MIN_LAMBDA, MAX_LAMBDA))
    }

    /**
     * We cannot see the venue, so only a one-off final (stage "FINAL"/"Final") is treated as neutral.
     * International home games keep the home advantage.
     */
    fun isNeutralVenue(f: Fixture): Boolean {
        val stage = f.stage ?: return false
        return stage.trim().uppercase() == "FINAL"
    }

    /** prior + (raw - prior) * n / (n + k). */
    fun shrink(raw: Double, prior: Double, n: Double, k: Double = 6.0): Double {
        if (n <= 0.0) return prior
        return prior + (raw - prior) * n / (n + k)
    }
}
