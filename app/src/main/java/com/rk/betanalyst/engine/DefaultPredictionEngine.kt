package com.rk.betanalyst.engine

import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.PredictionEngine
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.TournamentRules

/**
 * Rule-based + statistical prediction engine (pure Kotlin, no Android).
 *
 * analyse():
 *  1. Margin-free bookmaker probabilities (OddsMath).
 *  2. Expected goals from recent form + season stats + home advantage (GoalModel), score matrix with a
 *     Dixon-Coles correction (rho -0.1) and draw inflation (ScoreMatrix) -> 1X2, double chance, totals
 *     0.5-4.5, BTTS, team goals.
 *  3. final = marketWeight * market + (1 - marketWeight) * model where a price exists, model only otherwise;
 *     corners/cards use cornersMarketWeight and negative binomial counts; SOT, fouls won, saves and player
 *     props use Poisson rates; all only when stats exist. Calibration per market (Calibrator).
 *  4. Flags: COACH_CHANGE and DERBY exclude the match; LOW_INFO, WEAK_FAVOURITE, DRAW_RISK,
 *     MISSING_KEY_PLAYERS, NEUTRAL_VENUE inform. Edge requires >= 3 points over market AND a data reason.
 * suggest(): see SuggestionBuilder.
 *
 * The no-arg constructor uses the default derby list; pass a DerbyDetector to customise it.
 */
class DefaultPredictionEngine(
    derbyDetector: DerbyDetector = DerbyDetector(),
) : PredictionEngine {

    private val analyser = MatchAnalyser(derbyDetector)
    private val builder = SuggestionBuilder()

    override fun analyse(input: MatchInput, params: LearnedParams, rules: TournamentRules, now: Long): MatchAnalysis =
        analyser.analyse(input, params, now)

    override fun suggest(
        request: ScanRequest,
        analyses: List<MatchAnalysis>,
        rules: TournamentRules,
        balance: Double,
        now: Long,
    ): SuggestionSet = builder.build(request, analyses, rules, balance, now)
}
