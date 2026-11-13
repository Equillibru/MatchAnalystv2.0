package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.OverUnder
import com.rk.betanalyst.core.PlayerStats
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.TeamStats
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Concrete, data-backed sentences, sorted by which selections they support. */
internal class Evidence {
    val home = mutableListOf<String>()        // supports 1 / 1X
    val away = mutableListOf<String>()        // supports 2 / X2
    val overs = mutableListOf<String>()
    val unders = mutableListOf<String>()
    val bttsYes = mutableListOf<String>()
    val bttsNo = mutableListOf<String>()
    val homeScoring = mutableListOf<String>()
    val homeBlank = mutableListOf<String>()
    val awayScoring = mutableListOf<String>()
    val awayBlank = mutableListOf<String>()

    fun side(home: Boolean): MutableList<String> = if (home) this.home else this.away
    fun scoring(home: Boolean): MutableList<String> = if (home) homeScoring else awayScoring
    fun blank(home: Boolean): MutableList<String> = if (home) homeBlank else awayBlank
}

/** Per-fixture context shared by the selection builders. */
internal class Ctx(
    val fixture: Fixture,
    val label: String,
    val params: LearnedParams,
    val commonRisks: List<String>,
    val homeRisks: List<String>,
    val awayRisks: List<String>,
    val news: NewsAdjuster,
)

/**
 * Turns one MatchInput into a MatchAnalysis: goals model, market blend, prop markets, flags, reasons.
 * See DefaultPredictionEngine for the overall method.
 */
internal class MatchAnalyser(private val derbies: DerbyDetector) {

    companion object {
        val GOAL_LINES = listOf(0.5, 1.5, 2.5, 3.5, 4.5)
        val TEAM_GOAL_LINES = listOf(0.5, 1.5, 2.5)
        const val NB_K = 8.0
        const val CORNERS_PRIOR = 5.0
        const val CARDS_PRIOR = 2.0
        const val FOULS_WON_PRIOR = 11.0
        const val SOT_PRIOR = 4.0
        const val PLAYER_MINUTES = 80.0
        const val MIN_PLAYER_MINUTES = 270
        const val DRAW_RISK_LEVEL = 0.28
        const val WEAK_FAVOURITE_LEVEL = 0.45
        const val EDGE_POINTS = 0.03
        const val DAY_MS = 86_400_000L
        const val WEAK_MARKET_RISK = "Weak market: corners and player props are the weakest markets — use only as a small add-on."
        const val NO_PRICE_RISK = "No bookmaker price — odds shown are fair odds, the real price is unknown."
    }

    fun analyse(input: MatchInput, params: LearnedParams, now: Long): MatchAnalysis {
        val f = input.fixture
        val homeName = f.home.name
        val awayName = f.away.name
        val label = "$homeName v $awayName"

        // ---- goals model
        val homeRecent = GoalModel.recentForm(input.homeForm, params.formWindow)
        val awayRecent = GoalModel.recentForm(input.awayForm, params.formWindow)
        val neutral = GoalModel.isNeutralVenue(f)
        val ha = params.homeAdvantage
        val homeRates = GoalModel.teamRates(homeRecent, input.homeStats, ha)
        val awayRates = GoalModel.teamRates(awayRecent, input.awayStats, ha)
        // AI-researched news counts for the hard rules too (missing players, coach change)
        val homeNewsAll = MatchContext.homeNews(input.homeNews, input.insight)
        val awayNewsAll = MatchContext.awayNews(input.awayNews, input.insight)
        val homeMissing = homeNewsAll?.missingPlayers ?: emptyList()
        val awayMissing = awayNewsAll?.missingPlayers ?: emptyList()
        val xg = GoalModel.expectedGoals(homeRates, awayRates, ha, neutral, homeMissing.size, awayMissing.size)
        val lh = xg.first
        val la = xg.second
        val matrix = ScoreMatrix.build(lh, la, ScoreMatrix.DEFAULT_RHO, params.drawInflation)

        // ---- 1X2 blend
        val odds = input.odds
        val mrOdds = odds?.matchResult
        val mr: DoubleArray? = if (mrOdds != null) OddsMath.marginFree3(mrOdds.a, mrOdds.b, mrOdds.c) else null
        val w = params.marketWeight.coerceIn(0.0, 1.0)
        val modelH = matrix.homeWin()
        val modelD = matrix.draw()
        val modelA = matrix.awayWin()
        val bH = if (mr != null) w * mr[0] + (1.0 - w) * modelH else modelH
        val bD = if (mr != null) w * mr[1] + (1.0 - w) * modelD else modelD
        val bA = if (mr != null) w * mr[2] + (1.0 - w) * modelA else modelA

        // ---- third opinion: provider prediction at a fixed 10% weight
        val providerLines = mutableListOf<String>()
        var fH = bH
        var fD = bD
        var fA = bA
        val prov = MatchContext.providerTriplet(input.providerPrediction)
        val pw = MatchContext.PROVIDER_WEIGHT
        if (prov != null) {
            fH = (1.0 - pw) * bH + pw * prov[0]
            fD = (1.0 - pw) * bD + pw * prov[1]
            fA = (1.0 - pw) * bA + pw * prov[2]
            val src = input.providerPrediction?.source ?: "Provider"
            providerLines.add("$src prediction ${Fmt.pct(prov[0])}/${Fmt.pct(prov[1])}/${Fmt.pct(prov[2])} blended in at ${Fmt.pct(pw)} (fixed weight).")
            val advice = input.providerPrediction?.advice?.trim().orEmpty()
            if (advice.isNotEmpty()) providerLines.add("$src advice: $advice")
        }

        // ---- AI news nudges on the 1/X/2 triplet (double chance derived from it below)
        val news = NewsAdjuster(input.insight, NewsAdjuster.trustScale(params))
        val nudged = NewsAdjuster.nudgeTriplet(doubleArrayOf(fH, fD, fA), news.tripletDeltas())
        val pH = nudged[0]
        val pD = nudged[1]
        val pA = nudged[2]

        // ---- flags and hard rules
        val flags = mutableListOf<String>()
        val commonRisks = mutableListOf<String>()
        var excluded = false
        val homeCoach = coachChangeDays(homeNewsAll, now)
        val awayCoach = coachChangeDays(awayNewsAll, now)
        if (homeCoach != null || awayCoach != null) {
            flags.add(EngineFlags.COACH_CHANGE)
            excluded = true
            if (homeCoach != null) commonRisks.add("COACH_CHANGE: $homeName changed coach $homeCoach days ago — rule: skip matches within 14 days of a coach change.")
            if (awayCoach != null) commonRisks.add("COACH_CHANGE: $awayName changed coach $awayCoach days ago — rule: skip matches within 14 days of a coach change.")
        }
        val derbyReason = derbies.derbyReason(f)
        if (derbyReason != null) {
            flags.add(EngineFlags.DERBY)
            excluded = true
            commonRisks.add("DERBY: $derbyReason — rule: skip derbies, form is less predictive.")
        }
        val lowInfo = homeRecent.size < 4 || awayRecent.size < 4 || mr == null
        if (lowInfo) {
            flags.add(EngineFlags.LOW_INFO)
            if (homeRecent.size < 4) commonRisks.add("LOW_INFO: only ${homeRecent.size} recent competitive matches for $homeName — estimate is less reliable.")
            if (awayRecent.size < 4) commonRisks.add("LOW_INFO: only ${awayRecent.size} recent competitive matches for $awayName — estimate is less reliable.")
            if (mr == null) commonRisks.add("LOW_INFO: no bookmaker 1X2 odds for this match — probabilities are model-only.")
        }
        if (max(pH, pA) < WEAK_FAVOURITE_LEVEL) flags.add(EngineFlags.WEAK_FAVOURITE)
        if (pD > DRAW_RISK_LEVEL) flags.add(EngineFlags.DRAW_RISK)
        if (homeMissing.size >= 3 || awayMissing.size >= 3) flags.add(EngineFlags.MISSING_KEY_PLAYERS)
        if (neutral) flags.add(EngineFlags.NEUTRAL_VENUE)
        val motivation = MatchContext.motivation(f, input.standings, input.insight)
        flags.addAll(motivation.flags)
        commonRisks.addAll(motivation.risks)

        val homeRisks = mutableListOf<String>()
        val awayRisks = mutableListOf<String>()
        if (homeMissing.size >= 3) homeRisks.add("MISSING_KEY_PLAYERS: $homeName are missing ${homeMissing.size} players (${homeMissing.take(4).joinToString(", ")}).")
        if (awayMissing.size >= 3) awayRisks.add("MISSING_KEY_PLAYERS: $awayName are missing ${awayMissing.size} players (${awayMissing.take(4).joinToString(", ")}).")

        // ---- evidence
        val ev = Evidence()
        formEvidence(homeName, homeRecent, true, ev)
        formEvidence(awayName, awayRecent, false, ev)
        if (homeMissing.size >= 3) ev.away.add("$homeName are missing ${homeMissing.size} players (${homeMissing.take(3).joinToString(", ")})")
        if (awayMissing.size >= 3) ev.home.add("$awayName are missing ${awayMissing.size} players (${awayMissing.take(3).joinToString(", ")})")
        statsEvidence(homeName, awayName, input.homeStats, input.awayStats, ev)
        if (abs(lh - la) >= 0.8) {
            val s = "Goals model expects $homeName ${Fmt.dec(lh, 1)} – ${Fmt.dec(la, 1)} $awayName"
            ev.side(lh > la).add(s)
        }
        if (lh + la >= 3.2) ev.overs.add("Goals model expects ${Fmt.dec(lh + la, 1)} total goals")
        if (lh + la <= 2.0) ev.unders.add("Goals model expects only ${Fmt.dec(lh + la, 1)} total goals")
        h2hEvidence(homeName, awayName, input.headToHead, ev)

        val ctx = Ctx(f, label, params, commonRisks, homeRisks, awayRisks, news)
        val sels = mutableListOf<Selection>()

        // ---- 1X2
        val drawRisk = "DRAW_RISK: draw chance is ${Fmt.pct(pD)} — draws are the main risk for straight-win picks."
        val weakFav = "WEAK_FAVOURITE: no clear favourite (best win chance ${Fmt.pct(max(pH, pA))})."
        val straightRisks = mutableListOf<String>()
        if (pD > DRAW_RISK_LEVEL) straightRisks.add(drawRisk)
        if (max(pH, pA) < WEAK_FAVOURITE_LEVEL) straightRisks.add(weakFav)
        val homeCtx = motivation.homeLines
        val awayCtx = motivation.awayLines
        fun resultExtras(delta: Double): List<String> = providerLines + news.resultFamilyLines(delta)
        sels.add(sel(ctx, Market.MATCH_RESULT, "1", null, mrOdds?.a, mr?.get(0), modelH, w, ev.home, straightRisks + homeRisks,
            pH - bH, resultExtras(pH - fH), homeCtx))
        sels.add(sel(ctx, Market.MATCH_RESULT, "X", null, mrOdds?.b, mr?.get(1), modelD, w, emptyList(), emptyList(),
            pD - bD, resultExtras(pD - fD), emptyList()))
        sels.add(sel(ctx, Market.MATCH_RESULT, "2", null, mrOdds?.c, mr?.get(2), modelA, w, ev.away, straightRisks + awayRisks,
            pA - bA, resultExtras(pA - fA), awayCtx))

        // ---- double chance (own prices when available, otherwise derived from the margin-free 1X2)
        val dcOdds = odds?.doubleChance
        val dcMarket: DoubleArray? = if (dcOdds != null) OddsMath.marginFreeDoubleChance(dcOdds.a, dcOdds.b, dcOdds.c) else null
        val dc1x: Double? = dcMarket?.get(0) ?: (if (mr != null) mr[0] + mr[1] else null)
        val dc12: Double? = dcMarket?.get(1) ?: (if (mr != null) mr[0] + mr[2] else null)
        val dcx2: Double? = dcMarket?.get(2) ?: (if (mr != null) mr[1] + mr[2] else null)
        // shift = change of the underlying outcomes, so 1X stays equal to 1 + X after provider/news adjustments
        val s1x = (pH + pD) - (bH + bD)
        val s12 = (pH + pA) - (bH + bA)
        val sx2 = (pD + pA) - (bD + bA)
        sels.add(sel(ctx, Market.DOUBLE_CHANCE, "1X", null, dcOdds?.a, dc1x, modelH + modelD, w, ev.home, homeRisks,
            s1x, resultExtras((pH + pD) - (fH + fD)), homeCtx))
        sels.add(sel(ctx, Market.DOUBLE_CHANCE, "12", null, dcOdds?.b, dc12, modelH + modelA, w, emptyList(), emptyList(),
            s12, resultExtras((pH + pA) - (fH + fA)), emptyList()))
        sels.add(sel(ctx, Market.DOUBLE_CHANCE, "X2", null, dcOdds?.c, dcx2, modelD + modelA, w, ev.away, awayRisks,
            sx2, resultExtras((pD + pA) - (fD + fA)), awayCtx))

        // ---- total goals
        val totals: Map<Double, OverUnder> = odds?.totals ?: emptyMap()
        for (line in GOAL_LINES) {
            val ou = lineOdds(totals, line)
            val mp = if (ou != null) OddsMath.marginFree2(ou.over, ou.under) else null
            val overPick = "Over ${Fmt.line(line)}"
            val underPick = "Under ${Fmt.line(line)}"
            val d = news.pair(Market.TOTAL_GOALS, overPick, underPick)
            val newsLines = news.reasonLines(Market.TOTAL_GOALS, listOf(overPick, underPick), d)
            sels.add(sel(ctx, Market.TOTAL_GOALS, overPick, line, ou?.over, mp?.get(0), matrix.totalOver(line), w, ev.overs, emptyList(), d, newsLines))
            sels.add(sel(ctx, Market.TOTAL_GOALS, underPick, line, ou?.under, mp?.get(1), matrix.totalUnder(line), w, ev.unders, emptyList(), -d, newsLines))
        }

        // ---- BTTS
        val bttsOdds = odds?.btts
        val bttsMp = if (bttsOdds != null) OddsMath.marginFree2(bttsOdds.over, bttsOdds.under) else null
        val pBtts = matrix.btts()
        val bd = news.pair(Market.BTTS, "BTTS Yes", "BTTS No")
        val bLines = news.reasonLines(Market.BTTS, listOf("BTTS Yes", "BTTS No"), bd)
        sels.add(sel(ctx, Market.BTTS, "BTTS Yes", null, bttsOdds?.over, bttsMp?.get(0), pBtts, w, ev.bttsYes, emptyList(), bd, bLines))
        sels.add(sel(ctx, Market.BTTS, "BTTS No", null, bttsOdds?.under, bttsMp?.get(1), 1.0 - pBtts, w, ev.bttsNo, emptyList(), -bd, bLines))

        // ---- team goals (model only: no team-goal prices in MarketOdds)
        for (isHome in listOf(true, false)) {
            val name = if (isHome) homeName else awayName
            val sideRisks = if (isHome) homeRisks else awayRisks
            for (line in TEAM_GOAL_LINES) {
                val overPick = "$name Over ${Fmt.line(line)} goals"
                val underPick = "$name Under ${Fmt.line(line)} goals"
                val d = news.pair(Market.TEAM_GOALS, overPick, underPick)
                val newsLines = news.reasonLines(Market.TEAM_GOALS, listOf(overPick, underPick), d)
                sels.add(sel(ctx, Market.TEAM_GOALS, overPick, line, null, null,
                    matrix.teamOver(isHome, line), w, ev.scoring(isHome), sideRisks, d, newsLines))
                sels.add(sel(ctx, Market.TEAM_GOALS, underPick, line, null, null,
                    matrix.teamUnder(isHome, line), w, ev.blank(isHome), emptyList(), -d, newsLines))
            }
        }

        // ---- stat-based markets (omitted when the stats are missing)
        addCorners(ctx, input, sels)
        addCards(ctx, input, sels)
        val homeSot = teamSotMean(input.homeStats, input.awayStats)
        val awaySot = teamSotMean(input.awayStats, input.homeStats)
        addFoulsWon(ctx, true, input.homeStats, input.awayStats, sels)
        addFoulsWon(ctx, false, input.awayStats, input.homeStats, sels)
        if (homeSot != null) addPoissonLines(ctx, sels, Market.TEAM_SHOTS_ON_TARGET, "$homeName", "SOT", homeSot, 1.5,
            listOf("$homeName expected ${Fmt.dec(homeSot, 1)} shots on target (own average blended with $awayName's concessions)"))
        if (awaySot != null) addPoissonLines(ctx, sels, Market.TEAM_SHOTS_ON_TARGET, "$awayName", "SOT", awaySot, 1.5,
            listOf("$awayName expected ${Fmt.dec(awaySot, 1)} shots on target (own average blended with $homeName's concessions)"))
        // Goalkeeper saves = opponent shots on target minus goals the opponent is expected to score.
        if (awaySot != null) addSaves(ctx, sels, homeName, awayName, awaySot, la, input.homeStats)
        if (homeSot != null) addSaves(ctx, sels, awayName, homeName, homeSot, lh, input.awayStats)
        addPlayers(ctx, input, homeMissing, awayMissing, sels)
        if (news.used) flags.add(EngineFlags.AI_ADJ)

        return MatchAnalysis(
            fixture = f,
            expectedHomeGoals = lh,
            expectedAwayGoals = la,
            pHome = pH,
            pDraw = pD,
            pAway = pA,
            selections = sels,
            flags = flags,
            excluded = excluded,
        )
    }

    // ------------------------------------------------------------------ selection factory

    /**
     * final = w * market + (1 - w) * model when a margin-free market probability exists, model otherwise;
     * then per-market calibration. Edge only when final - market >= 3 points AND a concrete reason exists.
     */
    private fun sel(
        ctx: Ctx,
        market: Market,
        pick: String,
        line: Double?,
        odds: Double?,
        marketP: Double?,
        modelP: Double,
        weight: Double,
        concrete: List<String>,
        extraRisks: List<String>,
        adjust: Double = 0.0,
        extraReasons: List<String> = emptyList(),
        context: List<String> = emptyList(),
    ): Selection {
        val model = modelP.coerceIn(0.0, 1.0)
        val mixed = if (marketP != null) weight * marketP + (1.0 - weight) * model else model
        val blended = if (adjust == 0.0) mixed else (mixed + adjust).coerceIn(0.005, 0.995)
        val calibrated = Calibrator.adjust(blended, ctx.params.calibration[market.name])
        val p = calibrated.coerceIn(0.001, 0.999)
        val reasons = mutableListOf<String>()
        if (marketP != null) {
            reasons.add("Model ${Fmt.pct(model)} vs bookmaker ${Fmt.pct(marketP)} (margin removed) → blended ${Fmt.pct(mixed)}.")
        } else {
            reasons.add("Model only (no bookmaker price for this market): ${Fmt.pct(model)}.")
        }
        if (calibrated != blended) {
            reasons.add("Calibrated from your settled results: ${Fmt.pct(blended)} → ${Fmt.pct(calibrated)}.")
        }
        reasons.addAll(extraReasons.distinct())
        if (abs(blended - mixed) >= 0.0005) reasons.add("Adjusted ${Fmt.pct(mixed)} → ${Fmt.pct(blended)} by the inputs above.")
        val conc = concrete.distinct().take(3)
        reasons.addAll(conc)
        reasons.addAll(context.distinct())
        val newsEvidence = extraReasons.any { it.startsWith(EngineFlags.NEWS_PREFIX) }
        val risks = mutableListOf<String>()
        risks.addAll(extraRisks)
        risks.addAll(ctx.commonRisks)
        val validOdds = if (odds != null && odds > 1.0) odds else null
        if (validOdds == null) risks.add(NO_PRICE_RISK)
        if (newsEvidence && ctx.params.calibration[EngineFlags.AI_CAL_ALL] != null) {
            val trust = NewsAdjuster.trustScale(ctx.params)
            if (trust < 0.999) risks.add("AI_ADJ: news nudges scaled to ${Fmt.pct(trust)} after past AI-adjusted picks underperformed.")
        }
        if (isWeakMarket(market)) risks.add(WEAK_MARKET_RISK)
        // AI news lines are sourced (URLs in NewsInsight.sources), so they count as concrete evidence
        val edge = marketP != null && p - marketP >= EDGE_POINTS && (conc.isNotEmpty() || newsEvidence)
        return Selection(
            fixtureId = ctx.fixture.id,
            matchLabel = ctx.label,
            kickoff = ctx.fixture.kickoff,
            market = market,
            pick = pick,
            line = line,
            odds = validOdds,
            fairOdds = OddsMath.fairOdds(p),
            marketProbability = marketP,
            modelProbability = p,
            reasons = reasons,
            risks = risks.distinct(),
            edge = edge,
        )
    }

    private fun isWeakMarket(m: Market): Boolean =
        m == Market.CORNERS_TOTAL || m == Market.TEAM_CORNERS ||
            m == Market.PLAYER_SHOTS_ON_TARGET || m == Market.PLAYER_SCORE_OR_ASSIST

    private fun lineOdds(map: Map<Double, OverUnder>, line: Double): OverUnder? {
        for (e in map.entries) if (abs(e.key - line) < 1e-6) return e.value
        return null
    }

    // ------------------------------------------------------------------ evidence

    private fun coachChangeDays(news: TeamNews?, now: Long): Long? {
        val t = news?.coachChangedAt ?: return null
        val diff = now - t
        if (diff <= EngineFlags.COACH_CHANGE_DAYS * DAY_MS) return max(0L, diff / DAY_MS)
        return null
    }

    private fun formEvidence(name: String, recent: List<TeamMatch>, isHome: Boolean, ev: Evidence) {
        val n = recent.size
        if (n >= 4) {
            val last4 = recent.take(4)
            val gf4 = last4.sumOf { it.goalsFor }
            val ga4 = last4.sumOf { it.goalsAgainst }
            if (gf4 <= 1) {
                val s = if (gf4 == 0) "$name scored 0 goals in their last 4 matches" else "$name scored only 1 goal in their last 4 matches"
                ev.side(!isHome).add(s)
                ev.unders.add(s)
                ev.bttsNo.add(s)
                ev.blank(isHome).add(s)
            }
            if (ga4 == 0) {
                val s = "$name conceded 0 goals in their last 4 matches"
                ev.side(isHome).add(s)
                ev.unders.add(s)
                ev.bttsNo.add(s)
                ev.blank(!isHome).add(s)
            }
        }
        if (n >= 5) {
            val wins = recent.count { it.goalsFor > it.goalsAgainst }
            val losses = recent.count { it.goalsFor < it.goalsAgainst }
            if (losses == 0) ev.side(isHome).add("$name are unbeaten in their last $n matches ($wins wins)")
            if (wins == 0) ev.side(!isHome).add("$name have not won any of their last $n matches")
            if (wins >= n - 1 && wins >= 5) ev.side(isHome).add("$name won $wins of their last $n matches")
            if (recent.all { it.goalsFor > 0 }) {
                val s = "$name scored in each of their last $n matches"
                ev.scoring(isHome).add(s)
                ev.bttsYes.add(s)
            }
            if (recent.all { it.goalsAgainst > 0 }) {
                val s = "$name conceded in each of their last $n matches"
                ev.scoring(!isHome).add(s)
                ev.bttsYes.add(s)
            }
            var total = 0.0
            for (m in recent) total += (m.goalsFor + m.goalsAgainst).toDouble()
            val avg = total / n.toDouble()
            if (avg >= 3.0) ev.overs.add("$name's last $n matches averaged ${Fmt.dec(avg, 1)} goals")
            if (avg <= 1.8) ev.unders.add("$name's last $n matches averaged only ${Fmt.dec(avg, 1)} goals")
        }
    }

    private fun statsEvidence(homeName: String, awayName: String, hs: TeamStats?, aws: TeamStats?, ev: Evidence) {
        val hSot = hs?.shotsOnTargetFor
        val aSot = aws?.shotsOnTargetFor
        if (hSot != null && aSot != null && abs(hSot - aSot) >= 2.0) {
            val homeBetter = hSot > aSot
            val s = if (homeBetter) {
                "$homeName average ${Fmt.dec(hSot, 1)} shots on target per match vs ${Fmt.dec(aSot, 1)} for $awayName"
            } else {
                "$awayName average ${Fmt.dec(aSot, 1)} shots on target per match vs ${Fmt.dec(hSot, 1)} for $homeName"
            }
            ev.side(homeBetter).add(s)
            ev.scoring(homeBetter).add(s)
        }
    }

    private fun h2hEvidence(homeName: String, awayName: String, h2h: List<TeamMatch>, ev: Evidence) {
        val recent = h2h.filter { !it.friendly }.sortedByDescending { it.date }.take(6)
        if (recent.size < 3) return
        val homeWins = recent.count { it.goalsFor > it.goalsAgainst }
        val awayWins = recent.count { it.goalsFor < it.goalsAgainst }
        if (homeWins == 0) ev.away.add("$homeName have not beaten $awayName in the last ${recent.size} meetings")
        if (awayWins == 0) ev.home.add("$awayName have not beaten $homeName in the last ${recent.size} meetings")
    }

    // ------------------------------------------------------------------ stat markets

    private fun avgOf(a: Double?, b: Double?): Double? {
        if (a != null && b != null) return (a + b) / 2.0
        return a ?: b
    }

    private fun sampleSize(a: TeamStats?, b: TeamStats?): Double {
        val na = a?.matches ?: 0
        val nb = b?.matches ?: 0
        if (a == null) return nb.toDouble()
        if (b == null) return na.toDouble()
        return min(na, nb).toDouble()
    }

    /** Lines with the top one at floor(mean)+1.5 going down `count` steps, never below minLine. */
    private fun linesAround(mean: Double, minLine: Double, count: Int): List<Double> {
        val top = floor(mean) + 1.5
        val out = mutableListOf<Double>()
        for (i in (count - 1) downTo 0) {
            val l = top - i.toDouble()
            if (l >= minLine - 1e-9) out.add(l)
        }
        return out
    }

    private fun addDistLines(
        ctx: Ctx,
        out: MutableList<Selection>,
        market: Market,
        subject: String,
        unit: String,
        dist: DoubleArray,
        lines: List<Double>,
        priced: Map<Double, OverUnder>,
        weight: Double,
        reasons: List<String>,
    ) {
        val prefix = if (subject.isEmpty()) "" else "$subject "
        val suffix = if (unit.isEmpty()) "" else " $unit"
        for (line in lines) {
            val ou = lineOdds(priced, line)
            val mp = if (ou != null) OddsMath.marginFree2(ou.over, ou.under) else null
            val overPick = "${prefix}Over ${Fmt.line(line)}$suffix"
            val underPick = "${prefix}Under ${Fmt.line(line)}$suffix"
            val d = ctx.news.pair(market, overPick, underPick)
            val newsLines = ctx.news.reasonLines(market, listOf(overPick, underPick), d)
            out.add(sel(ctx, market, overPick, line, ou?.over, mp?.get(0),
                Distributions.pOver(dist, line), weight, reasons, emptyList(), d, newsLines))
            out.add(sel(ctx, market, underPick, line, ou?.under, mp?.get(1),
                Distributions.pUnder(dist, line), weight, reasons, emptyList(), -d, newsLines))
        }
    }

    private fun addPoissonLines(
        ctx: Ctx,
        out: MutableList<Selection>,
        market: Market,
        subject: String,
        unit: String,
        mean: Double,
        minLine: Double,
        reasons: List<String>,
    ) {
        val dist = Distributions.poissonPmf(mean, 40)
        addDistLines(ctx, out, market, subject, unit, dist, linesAround(mean, minLine, 4), emptyMap(),
            ctx.params.marketWeight, reasons)
    }

    /** Corners: per team NB(k=8) on (own corners for + opponent corners against)/2, shrunk toward 5 by n/(n+6). */
    private fun addCorners(ctx: Ctx, input: MatchInput, out: MutableList<Selection>) {
        val hs = input.homeStats ?: return
        val aws = input.awayStats ?: return
        val rawH = avgOf(hs.cornersFor, aws.cornersAgainst) ?: return
        val rawA = avgOf(aws.cornersFor, hs.cornersAgainst) ?: return
        val n = sampleSize(hs, aws)
        val mH = GoalModel.shrink(rawH, CORNERS_PRIOR, n)
        val mA = GoalModel.shrink(rawA, CORNERS_PRIOR, n)
        val distH = Distributions.negBinPmf(mH, NB_K, 40)
        val distA = Distributions.negBinPmf(mA, NB_K, 40)
        val total = Distributions.convolve(distH, distA)
        val priced: Map<Double, OverUnder> = input.odds?.cornersTotals ?: emptyMap()
        val lines = mutableListOf<Double>()
        lines.addAll(linesAround(mH + mA, 4.5, 5))
        for (k in priced.keys) if (lines.none { abs(it - k) < 1e-6 }) lines.add(k)
        lines.sort()
        val reason = listOf(
            "Expected corners ${ctx.fixture.home.name} ${Fmt.dec(mH, 1)}, ${ctx.fixture.away.name} ${Fmt.dec(mA, 1)} " +
                "(team averages shrunk toward 5 per team, ${n.toInt()} matches)"
        )
        addDistLines(ctx, out, Market.CORNERS_TOTAL, "", "corners", total, lines, priced, ctx.params.cornersMarketWeight, reason)
        addDistLines(ctx, out, Market.TEAM_CORNERS, ctx.fixture.home.name, "corners", distH, linesAround(mH, 1.5, 3),
            emptyMap(), ctx.params.cornersMarketWeight, reason)
        addDistLines(ctx, out, Market.TEAM_CORNERS, ctx.fixture.away.name, "corners", distA, linesAround(mA, 1.5, 3),
            emptyMap(), ctx.params.cornersMarketWeight, reason)
    }

    /** Cards: yellow cards per match per team shrunk toward 2.0, NB(k=8) for over-dispersion. */
    private fun addCards(ctx: Ctx, input: MatchInput, out: MutableList<Selection>) {
        val hs = input.homeStats
        val aws = input.awayStats
        val ycH = hs?.yellowCards
        val ycA = aws?.yellowCards
        val mH = if (hs != null && ycH != null) GoalModel.shrink(ycH, CARDS_PRIOR, hs.matches.toDouble()) else null
        val mA = if (aws != null && ycA != null) GoalModel.shrink(ycA, CARDS_PRIOR, aws.matches.toDouble()) else null
        val home = ctx.fixture.home.name
        val away = ctx.fixture.away.name
        if (mH != null && mA != null) {
            val total = Distributions.convolve(Distributions.negBinPmf(mH, NB_K, 30), Distributions.negBinPmf(mA, NB_K, 30))
            val priced: Map<Double, OverUnder> = input.odds?.cardsTotals ?: emptyMap()
            val lines = mutableListOf<Double>()
            lines.addAll(linesAround(mH + mA, 1.5, 4))
            for (k in priced.keys) if (lines.none { abs(it - k) < 1e-6 }) lines.add(k)
            lines.sort()
            val reason = listOf("Expected yellow cards $home ${Fmt.dec(mH, 1)}, $away ${Fmt.dec(mA, 1)} (season averages, shrunk toward 2)")
            addDistLines(ctx, out, Market.CARDS_TOTAL, "", "cards", total, lines, priced, ctx.params.cornersMarketWeight, reason)
        }
        if (mH != null) {
            addDistLines(ctx, out, Market.TEAM_CARDS, home, "cards", Distributions.negBinPmf(mH, NB_K, 30),
                linesAround(mH, 0.5, 3), emptyMap(), ctx.params.cornersMarketWeight,
                listOf("$home average ${Fmt.dec(ycH ?: mH, 1)} yellow cards per match"))
        }
        if (mA != null) {
            addDistLines(ctx, out, Market.TEAM_CARDS, away, "cards", Distributions.negBinPmf(mA, NB_K, 30),
                linesAround(mA, 0.5, 3), emptyMap(), ctx.params.cornersMarketWeight,
                listOf("$away average ${Fmt.dec(ycA ?: mA, 1)} yellow cards per match"))
        }
    }

    /** Fouls won by a team: own fouls won and opponent fouls committed, shrunk toward 11, Poisson. */
    private fun addFoulsWon(ctx: Ctx, isHome: Boolean, own: TeamStats?, opp: TeamStats?, out: MutableList<Selection>) {
        val raw = avgOf(own?.foulsWon, opp?.fouls) ?: return
        val n = sampleSize(own, opp)
        val mean = GoalModel.shrink(raw, FOULS_WON_PRIOR, n)
        val name = if (isHome) ctx.fixture.home.name else ctx.fixture.away.name
        addPoissonLines(ctx, out, Market.TEAM_FOULS, name, "fouls won", mean, 3.5,
            listOf("$name expected to win ${Fmt.dec(mean, 1)} fouls (own fouls won and opponent's fouls committed)"))
    }

    /** Expected SOT for a team: own SOT for and the opponent's SOT against, shrunk toward 4. */
    private fun teamSotMean(own: TeamStats?, opp: TeamStats?): Double? {
        val raw = avgOf(own?.shotsOnTargetFor, opp?.shotsOnTargetAgainst) ?: return null
        return GoalModel.shrink(raw, SOT_PRIOR, sampleSize(own, opp))
    }

    private fun addSaves(
        ctx: Ctx,
        out: MutableList<Selection>,
        keeperTeam: String,
        shootingTeam: String,
        shootingSot: Double,
        shootingLambda: Double,
        keeperStats: TeamStats?,
    ) {
        var mean = max(0.3, shootingSot - shootingLambda)
        val seasonSaves = keeperStats?.saves
        if (seasonSaves != null) mean = (mean + seasonSaves) / 2.0
        addPoissonLines(ctx, out, Market.GOALKEEPER_SAVES, "$keeperTeam GK", "saves", mean, 0.5,
            listOf("$keeperTeam keeper expected ${Fmt.dec(mean, 1)} saves ($shootingTeam ${Fmt.dec(shootingSot, 1)} SOT minus ${Fmt.dec(shootingLambda, 1)} expected goals)"))
    }

    /** Player props: per-90 rates over 80 assumed minutes, Poisson P(>=1). Top 3 per team per market. */
    private fun addPlayers(ctx: Ctx, input: MatchInput, homeMissing: List<String>, awayMissing: List<String>, out: MutableList<Selection>) {
        val f = ctx.fixture
        for (isHome in listOf(true, false)) {
            val teamId = if (isHome) f.home.id else f.away.id
            val missing = if (isHome) homeMissing else awayMissing
            val pool = input.players.filter {
                it.teamId == teamId && it.minutes >= MIN_PLAYER_MINUTES && it.expectedStarter != false && !isMissing(it, missing)
            }
            val sot = pool.filter { it.shotsOnTarget > 0 }
                .sortedByDescending { it.shotsOnTarget.toDouble() / it.minutes.toDouble() }
                .take(3)
            for (pl in sot) {
                val mean = pl.shotsOnTarget.toDouble() / pl.minutes.toDouble() * PLAYER_MINUTES
                val per90 = pl.shotsOnTarget.toDouble() / pl.minutes.toDouble() * 90.0
                val pick = "${pl.name} 1+ SOT"
                val d = ctx.news.raw(Market.PLAYER_SHOTS_ON_TARGET, pick)
                out.add(sel(ctx, Market.PLAYER_SHOTS_ON_TARGET, pick, 0.5, null, null,
                    Distributions.poissonAtLeast(mean, 1), ctx.params.marketWeight,
                    listOf("${pl.name} averages ${Fmt.dec(per90, 2)} shots on target per 90 (${pl.minutes} minutes)"),
                    listOf("Assumes ${PLAYER_MINUTES.toInt()} minutes played; lineups not confirmed."),
                    d, ctx.news.reasonLines(Market.PLAYER_SHOTS_ON_TARGET, listOf(pick), d)))
            }
            val ga = pool.filter { it.goals + it.assists > 0 }
                .sortedByDescending { (it.goals + it.assists).toDouble() / it.minutes.toDouble() }
                .take(3)
            for (pl in ga) {
                val mean = (pl.goals + pl.assists).toDouble() / pl.minutes.toDouble() * PLAYER_MINUTES
                val pick = "${pl.name} to score or assist"
                val d = ctx.news.raw(Market.PLAYER_SCORE_OR_ASSIST, pick)
                out.add(sel(ctx, Market.PLAYER_SCORE_OR_ASSIST, pick, 0.5, null, null,
                    Distributions.poissonAtLeast(mean, 1), ctx.params.marketWeight,
                    listOf("${pl.name}: ${pl.goals} goals + ${pl.assists} assists in ${pl.minutes} minutes"),
                    listOf("Assumes ${PLAYER_MINUTES.toInt()} minutes played; lineups not confirmed."),
                    d, ctx.news.reasonLines(Market.PLAYER_SCORE_OR_ASSIST, listOf(pick), d)))
            }
        }
    }

    private fun isMissing(p: PlayerStats, missing: List<String>): Boolean {
        val name = p.name.trim()
        if (name.isEmpty()) return false
        for (m in missing) {
            val mm = m.trim()
            if (mm.isEmpty()) continue
            if (mm.equals(name, ignoreCase = true) || name.contains(mm, ignoreCase = true) || mm.contains(name, ignoreCase = true)) return true
        }
        return false
    }
}
