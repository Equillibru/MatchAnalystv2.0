package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Calibration
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Learner
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.SettledSelection

/**
 * Learns from settled selections:
 *  - calibration bins per market (predicted vs actual),
 *  - marketWeight / cornersMarketWeight: +-0.02 per update depending on whether our blended estimate or the
 *    margin-free bookmaker probability had the lower Brier score (needs >= 30 priced samples in the batch),
 *  - drawInflation: +-0.02 when straight-win picks lose to draws more/less often than expected (needs >= 10
 *    straight-win picks carrying a RESULT_* flag), bounded 0.9..1.3,
 *  - settledCount.
 * `settled` should be the newly settled items only (each item must be learned once).
 */
class DefaultLearner : Learner {

    companion object {
        const val MIN_WEIGHT_SAMPLES = 30
        const val MIN_DRAW_SAMPLES = 10
        const val STEP = 0.02
        /** Share of a straight-win pick's losing probability that is a draw (typical for favourites). */
        const val DRAW_SHARE_OF_LOSS = 0.55

        val GOALS_MARKETS: Set<Market> = setOf(
            Market.MATCH_RESULT, Market.DOUBLE_CHANCE, Market.TOTAL_GOALS, Market.BTTS, Market.TEAM_GOALS,
        )
        val CORNER_MARKETS: Set<Market> = setOf(
            Market.CORNERS_TOTAL, Market.TEAM_CORNERS, Market.CARDS_TOTAL, Market.TEAM_CARDS,
        )
        val WEAK_MARKETS: Set<Market> = setOf(
            Market.CORNERS_TOTAL, Market.TEAM_CORNERS, Market.PLAYER_SHOTS_ON_TARGET, Market.PLAYER_SCORE_OR_ASSIST,
        )

        fun marketLabel(m: Market): String = when (m) {
            Market.MATCH_RESULT -> "Match result (1/X/2)"
            Market.DOUBLE_CHANCE -> "Double chance"
            Market.TOTAL_GOALS -> "Total goals"
            Market.BTTS -> "Both teams to score"
            Market.TEAM_GOALS -> "Team goals"
            Market.CORNERS_TOTAL -> "Total corners"
            Market.TEAM_CORNERS -> "Team corners"
            Market.CARDS_TOTAL -> "Total cards"
            Market.TEAM_CARDS -> "Team cards"
            Market.TEAM_SHOTS_ON_TARGET -> "Team shots on target"
            Market.PLAYER_SHOTS_ON_TARGET -> "Player shots on target"
            Market.PLAYER_SCORE_OR_ASSIST -> "Player score or assist"
            Market.TEAM_FOULS -> "Fouls won"
            Market.GOALKEEPER_SAVES -> "Goalkeeper saves"
        }
    }

    override fun update(params: LearnedParams, settled: List<SettledSelection>): LearnedParams {
        if (settled.isEmpty()) return params
        val cal = params.calibration.toMutableMap()
        for (s in settled) {
            val p = s.predicted.coerceIn(0.0, 1.0)
            if (s.flags.contains(EngineFlags.AI_ADJ)) {
                // AI-adjusted picks are tracked separately so they cannot distort the plain market calibration
                val k = EngineFlags.aiCalibrationKey(s.market.name)
                cal[k] = Calibrator.add(cal[k] ?: Calibration(), p, s.won)
                cal[EngineFlags.AI_CAL_ALL] = Calibrator.add(cal[EngineFlags.AI_CAL_ALL] ?: Calibration(), p, s.won)
            } else {
                val key = s.market.name
                val current: Calibration = cal[key] ?: Calibration()
                cal[key] = Calibrator.add(current, p, s.won)
            }
        }
        val mw = adjustWeight(params.marketWeight, settled.filter { GOALS_MARKETS.contains(it.market) }, 0.5, 0.85)
        val cmw = adjustWeight(params.cornersMarketWeight, settled.filter { CORNER_MARKETS.contains(it.market) }, 0.4, 0.85)
        val di = adjustDrawInflation(params.drawInflation, settled)
        return params.copy(
            marketWeight = mw,
            cornersMarketWeight = cmw,
            drawInflation = di,
            calibration = cal,
            settledCount = params.settledCount + settled.size,
        )
    }

    /** Brier comparison: if our estimate beat the market, trust the market a little less, and vice versa. */
    fun adjustWeight(current: Double, items: List<SettledSelection>, lo: Double, hi: Double): Double {
        var n = 0
        var brierModel = 0.0
        var brierMarket = 0.0
        for (s in items) {
            val mp = s.marketProbability ?: continue
            val y = if (s.won) 1.0 else 0.0
            brierModel += (s.predicted - y) * (s.predicted - y)
            brierMarket += (mp - y) * (mp - y)
            n++
        }
        if (n < MIN_WEIGHT_SAMPLES) return current
        val diff = (brierMarket - brierModel) / n.toDouble() // > 0: our estimate was better
        val next = when {
            diff > 0.0005 -> current - STEP
            diff < -0.0005 -> current + STEP
            else -> current
        }
        return Fmt.round2(next.coerceIn(lo, hi))
    }

    private fun isStraightWin(s: SettledSelection): Boolean =
        s.market == Market.MATCH_RESULT && (s.pick == "1" || s.pick == "2")

    private fun hasResultFlag(s: SettledSelection): Boolean =
        s.flags.contains(EngineFlags.RESULT_HOME) || s.flags.contains(EngineFlags.RESULT_DRAW) ||
            s.flags.contains(EngineFlags.RESULT_AWAY)

    fun adjustDrawInflation(current: Double, settled: List<SettledSelection>): Double {
        val known = settled.filter { isStraightWin(it) && hasResultFlag(it) }
        if (known.size < MIN_DRAW_SAMPLES) return current
        val draws = known.count { it.flags.contains(EngineFlags.RESULT_DRAW) }
        var expected = 0.0
        for (s in known) expected += (1.0 - s.predicted.coerceIn(0.0, 1.0)) * DRAW_SHARE_OF_LOSS
        if (expected <= 0.0) return current
        val ratio = draws.toDouble() / expected
        val next = when {
            ratio > 1.15 -> current + STEP
            ratio < 0.85 -> current - STEP
            else -> current
        }
        return Fmt.round2(next.coerceIn(0.9, 1.3))
    }

    override fun lessons(params: LearnedParams, settled: List<SettledSelection>): List<String> {
        val out = mutableListOf<String>()
        if (settled.isEmpty()) {
            out.add("Calibration: no settled selections yet — lessons will appear once results are in.")
            out.addAll(aiTrustLessons(params))
            out.add(weightsSentence(params))
            return out
        }

        // Draws vs straight wins
        val straight = settled.filter { isStraightWin(it) && hasResultFlag(it) }
        if (straight.isNotEmpty()) {
            val draws = straight.count { it.flags.contains(EngineFlags.RESULT_DRAW) }
            val n = straight.size
            if (draws >= 2 && draws.toDouble() / n.toDouble() >= 0.25) {
                out.add("Draws: draws beat $draws of $n straight-win picks — double chance preferred.")
            } else if (n >= 5) {
                out.add("Draws: draws beat only $draws of $n straight-win picks — straight wins have held up so far.")
            }
        }
        val dcPicks = settled.filter { it.market == Market.DOUBLE_CHANCE }
        val straightAll = settled.filter { isStraightWin(it) }
        if (dcPicks.size >= 3 && straightAll.size >= 3) {
            out.add(
                "Markets: double chance won ${dcPicks.count { it.won }} of ${dcPicks.size}; straight wins won " +
                    "${straightAll.count { it.won }} of ${straightAll.size}."
            )
        }

        // Per-market calibration in plain words
        val byMarket = settled.groupBy { it.market }
        for (m in Market.values()) {
            val items = byMarket[m] ?: continue
            if (items.size < 5) continue
            val won = items.count { it.won }
            val hit = won.toDouble() / items.size.toDouble()
            var pred = 0.0
            for (s in items) pred += s.predicted
            pred /= items.size.toDouble()
            val verdict = when {
                hit < pred - 0.05 -> "the model was over-confident here"
                hit > pred + 0.05 -> "the model was too cautious here"
                else -> "well calibrated"
            }
            out.add("Calibration: ${marketLabel(m)} won $won of ${items.size} (${Fmt.pct(hit)}) vs ${Fmt.pct(pred)} predicted — $verdict.")
        }

        // Weak markets
        val weak = settled.filter { WEAK_MARKETS.contains(it.market) }
        if (weak.size >= 3) {
            val won = weak.count { it.won }
            var pred = 0.0
            for (s in weak) pred += s.predicted
            pred /= weak.size.toDouble()
            if (won.toDouble() / weak.size.toDouble() < pred) {
                out.add("Markets: corners/player props won $won of ${weak.size}, below the ${Fmt.pct(pred)} expected — keep them as small add-ons only.")
            }
        }

        // Flags
        for (flag in listOf(
            EngineFlags.DRAW_RISK, EngineFlags.WEAK_FAVOURITE, EngineFlags.LOW_INFO, EngineFlags.MISSING_KEY_PLAYERS,
            EngineFlags.DEAD_RUBBER, EngineFlags.MOTIVATION_HOME, EngineFlags.MOTIVATION_AWAY,
        )) {
            val items = settled.filter { it.flags.contains(flag) }
            if (items.size < 4) continue
            val won = items.count { it.won }
            out.add("Flags: picks flagged $flag won $won of ${items.size} (${Fmt.pct(won.toDouble() / items.size.toDouble())}).")
        }

        // Model vs market
        val priced = settled.filter { it.marketProbability != null }
        if (priced.size >= MIN_WEIGHT_SAMPLES) {
            var bm = 0.0
            var bk = 0.0
            for (s in priced) {
                val y = if (s.won) 1.0 else 0.0
                val mp = s.marketProbability ?: 0.0
                bm += (s.predicted - y) * (s.predicted - y)
                bk += (mp - y) * (mp - y)
            }
            out.add(
                if (bm < bk) "Model weights: our blended estimates beat the bookmaker's margin-free prices on ${priced.size} priced picks (Brier ${Fmt.dec(bm / priced.size, 3)} vs ${Fmt.dec(bk / priced.size, 3)})."
                else "Model weights: the bookmaker's prices were at least as accurate as ours on ${priced.size} priced picks — trust the market."
            )
        }
        // AI news adjustments (this batch + cumulative trust)
        val ai = settled.filter { it.flags.contains(EngineFlags.AI_ADJ) }
        if (ai.isNotEmpty()) {
            val won = ai.count { it.won }
            var pred = 0.0
            for (s in ai) pred += s.predicted
            pred /= ai.size.toDouble()
            out.add("AI adjustments: $won of ${ai.size} AI-adjusted picks hit vs ${Fmt.pct(pred)} predicted.")
        }
        out.addAll(aiTrustLessons(params))
        out.add(weightsSentence(params))
        return out
    }

    /** Cumulative AI trust lesson from calibration key "AI_ADJ:ALL" (>= 30 samples). */
    private fun aiTrustLessons(params: LearnedParams): List<String> {
        val c = params.calibration[EngineFlags.AI_CAL_ALL] ?: return emptyList()
        var n = 0
        var pred = 0.0
        var act = 0.0
        for (i in c.count.indices) {
            n += c.count[i]
            if (i < c.predicted.size) pred += c.predicted[i]
            if (i < c.actual.size) act += c.actual[i]
        }
        if (n < NewsAdjuster.MIN_TRUST_SAMPLES || pred <= 0.0) return emptyList()
        val ratio = act / pred
        val hit = act / n.toDouble()
        val expected = pred / n.toDouble()
        return if (ratio < 0.95) {
            listOf(
                "AI adjustments: AI-adjusted picks hit ${Fmt.pct(hit)} vs ${Fmt.pct(expected)} predicted over $n picks — " +
                    "trust them less; news nudges are now scaled to ${Fmt.pct(ratio.coerceIn(0.0, 1.0))} of their size."
            )
        } else {
            listOf("AI adjustments: AI-adjusted picks hit ${Fmt.pct(hit)} vs ${Fmt.pct(expected)} predicted over $n picks — news nudges kept at full size.")
        }
    }

    private fun weightsSentence(p: LearnedParams): String =
        "Model weights: bookmaker prices weigh ${Fmt.pct(p.marketWeight)} in the goals/result blend and ${Fmt.pct(p.cornersMarketWeight)} " +
            "for corners/cards; draw inflation ${Fmt.dec(p.drawInflation, 2)}; ${p.settledCount} selections learned from."
}
