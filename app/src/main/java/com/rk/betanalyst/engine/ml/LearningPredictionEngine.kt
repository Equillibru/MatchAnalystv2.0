package com.rk.betanalyst.engine.ml

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.ModelView
import com.rk.betanalyst.core.PredictionEngine
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.TournamentRules
import kotlin.math.abs

/**
 * v1.3: wraps the existing engine with the learning ratings model ([MlEngine]).
 *
 * For each match the learning model's probabilities are stored on the analysis ([MatchAnalysis.model]) and on every
 * selection it covers ([Selection.learnedProbability]: 1X2, double chance, total goals 2.5, BTTS). For those markets
 * the engine's estimate is blended with the learning model:
 *  - match has bookmaker 1X2 prices: 50% engine + 50% learning model (its `final`, which already includes the market);
 *  - no prices: 30% engine + 70% learning model (`modelOnly`; the engine's form model shrinks to 50/50 without data).
 * Linear blends of two consistent probability sets stay consistent (1X2 sums to 1, 1X = 1 + X).
 * Everything else (news nudges on other markets, flags, exclusions, builders, staking) is the existing engine's.
 *
 * Pure Kotlin: no Android imports. [ml] returns null when the model could not be loaded; the wrapper then passes
 * the base engine's output through unchanged.
 */
class LearningPredictionEngine(
    private val base: PredictionEngine,
    private val ml: () -> MlEngine?,
) : PredictionEngine {

    override fun analyse(input: MatchInput, params: LearnedParams, rules: TournamentRules, now: Long): MatchAnalysis {
        val a = base.analyse(input, params, rules, now)
        val engine = try { ml() } catch (e: Exception) { null } ?: return withCompetition(a)
        val p = try {
            engine.predict(
                home = a.fixture.home.name,
                away = a.fixture.away.name,
                competition = mlCompetition(a.fixture.competition),
                odds = toMlOdds(input.odds),
                epochDay = Math.floorDiv(a.fixture.kickoff, DAY_MS),
                neutral = isNeutral(a.fixture),
            )
        } catch (e: Exception) {
            return withCompetition(a)
        }
        return blend(a, p)
    }

    override fun suggest(
        request: ScanRequest,
        analyses: List<MatchAnalysis>,
        rules: TournamentRules,
        balance: Double,
        now: Long,
    ): SuggestionSet {
        val set = base.suggest(request, analyses, rules, balance, now)
        val views = LinkedHashMap<String, ModelView>()
        val comps = LinkedHashMap<String, String>()
        for (a in analyses) {
            val m = a.model
            if (m != null) views[a.fixture.id] = m
            if (a.fixture.competition.isNotBlank()) comps[a.fixture.id] = a.fixture.competition
        }
        return set.copy(modelViews = views, competitions = comps)
    }

    // ------------------------------------------------------------------ blending

    private fun withCompetition(a: MatchAnalysis): MatchAnalysis {
        val c = a.fixture.competition.takeIf { it.isNotBlank() } ?: return a
        return a.copy(selections = a.selections.map { if (it.competition == null) it.copy(competition = c) else it })
    }

    internal fun blend(a: MatchAnalysis, p: MlPrediction): MatchAnalysis {
        val priced = p.market1x2 != null
        val src = if (priced) p.final else p.modelOnly
        val w = if (priced) WEIGHT_PRICED else WEIGHT_UNPRICED
        val comp = a.fixture.competition.takeIf { it.isNotBlank() }

        val sels = a.selections.map { s ->
            val learned = learnedFor(s, src)
            val withComp = if (s.competition == null && comp != null) s.copy(competition = comp) else s
            if (learned == null) {
                withComp
            } else {
                val mixed = ((1.0 - w) * s.modelProbability + w * learned).coerceIn(0.001, 0.999)
                val mp = s.marketProbability
                // Keep an existing edge only while it still holds after blending (>= 3 points over the market).
                val edge = s.edge && mp != null && mixed - mp >= EDGE_POINTS
                withComp.copy(
                    modelProbability = mixed,
                    fairOdds = 1.0 / mixed,
                    learnedProbability = learned,
                    edge = edge,
                )
            }
        }

        val pH = (1.0 - w) * a.pHome + w * src.home
        val pD = (1.0 - w) * a.pDraw + w * src.draw
        val pA = (1.0 - w) * a.pAway + w * src.away
        val m1 = p.market1x2
        val view = ModelView(
            modelVersion = MODEL_LABEL,
            expectedHomeGoals = p.lambdaHome,
            expectedAwayGoals = p.lambdaAway,
            pHome = src.home, pDraw = src.draw, pAway = src.away,
            pOver25 = src.over25,
            pBtts = src.bttsYes,
            marketHome = m1?.getOrNull(0), marketDraw = m1?.getOrNull(1), marketAway = m1?.getOrNull(2),
            homeRating = null,
            awayRating = null,
            confidence = confidence(p),
            reasons = viewReasons(p),
            homeTeam = a.fixture.home.name,
            awayTeam = a.fixture.away.name,
            competition = a.fixture.competition,
            kickoff = a.fixture.kickoff,
        )
        return a.copy(selections = sels, pHome = pH, pDraw = pD, pAway = pA, model = view)
    }

    /** The learning model's probability for this selection, or null when it does not cover the market. */
    internal fun learnedFor(s: Selection, src: MlProbs): Double? = when (s.market) {
        Market.MATCH_RESULT -> when (s.pick) {
            "1" -> src.home
            "X" -> src.draw
            "2" -> src.away
            else -> null
        }
        Market.DOUBLE_CHANCE -> when (s.pick) {
            "1X" -> src.dc1X
            "X2" -> src.dcX2
            "12" -> src.dc12
            else -> null
        }
        Market.TOTAL_GOALS -> {
            val line = s.line
            if (line == null || abs(line - 2.5) > 1e-6) null
            else if (s.pick.startsWith("Over")) src.over25
            else if (s.pick.startsWith("Under")) src.under25
            else null
        }
        Market.BTTS -> when (s.pick) {
            "BTTS Yes" -> src.bttsYes
            "BTTS No" -> src.bttsNo
            else -> null
        }
        else -> null
    }

    private fun confidence(p: MlPrediction): String = when {
        p.homeKnown && p.awayKnown && p.competition != "UNK" -> if (p.market1x2 != null) "HIGH" else "MEDIUM"
        p.homeKnown || p.awayKnown -> "LOW"
        else -> "LOW"
    }

    private fun viewReasons(p: MlPrediction): List<String> {
        val out = ArrayList<String>()
        if (!p.homeKnown || !p.awayKnown) {
            val who = listOfNotNull(
                if (!p.homeKnown) "home team" else null,
                if (!p.awayKnown) "away team" else null,
            ).joinToString(" and ")
            out.add("Learning model has no rating history for the $who: it uses a league-average prior (low confidence).")
        }
        out.addAll(p.reasons)
        out.add("Most likely score: ${p.mostLikelyScore}.")
        return out
    }

    companion object {
        const val WEIGHT_PRICED = 0.5
        const val WEIGHT_UNPRICED = 0.7
        const val EDGE_POINTS = 0.03
        const val MODEL_LABEL = "Ratings model (learning)"
        private const val DAY_MS = 86_400_000L

        /** Bookmaker prices in the learning model's format (1X2 and the 2.5 goal line only). */
        fun toMlOdds(o: MarketOdds?): MlOdds? {
            if (o == null) return null
            val r = o.matchResult
            var ou: com.rk.betanalyst.core.OverUnder? = null
            for ((line, v) in o.totals) if (abs(line - 2.5) < 1e-6) ou = v
            if (r == null && ou == null) return null
            return MlOdds(home = r?.a, draw = r?.b, away = r?.c, over25 = ou?.over, under25 = ou?.under)
        }

        /** Same neutral-venue rule as the existing engine (NOTES_ENGINE gap #4): only finals are neutral. */
        fun isNeutral(f: Fixture): Boolean = f.stage?.equals("FINAL", ignoreCase = true) == true

        /** App competition names -> the learning model's competition codes (unknown names pass through). */
        fun mlCompetition(name: String): String = when (name.trim()) {
            "UEFA Champions League" -> "UCL"
            "UEFA Europa League" -> "UEL"
            "UEFA Conference League" -> "UECL"
            "UEFA Nations League" -> "INT_NL"
            "Premier League" -> "E0"
            "LaLiga" -> "SP1"
            "Serie A" -> "I1"
            "Bundesliga" -> "D1"
            "Ligue 1" -> "F1"
            "Primeira Liga" -> "P1"
            "Eredivisie" -> "N1"
            "Belgian Pro League" -> "B1"
            "Romanian SuperLiga" -> "RO1"
            "Turkish Super Lig" -> "T1"
            "Greek Super League" -> "G1"
            else -> name
        }

        /** A finished fixture as a learning example (null when the score is unknown). */
        fun settledMatch(f: Fixture, odds: MarketOdds? = null): MlSettledMatch? {
            if (f.status != FixtureStatus.FINISHED) return null
            val h = f.homeGoals ?: return null
            val a = f.awayGoals ?: return null
            if (f.home.name.isBlank() || f.away.name.isBlank()) return null
            return MlSettledMatch(
                home = f.home.name, away = f.away.name,
                competition = mlCompetition(f.competition),
                epochDay = Math.floorDiv(f.kickoff, DAY_MS),
                homeGoals = h, awayGoals = a,
                neutral = isNeutral(f),
                odds = toMlOdds(odds),
                matchId = f.id,
            )
        }
    }
}
