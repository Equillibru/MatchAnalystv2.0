package com.rk.betanalyst.core

import kotlinx.serialization.Serializable

/*
 * SHARED CONTRACT — owned by the project manager. Agents must not change these
 * types; if something is missing, add it in your own package or report it.
 * All money is Double in the tournament's currency unit. All times are epoch millis UTC.
 */

// ---------- Tournaments & tracking ----------

@Serializable
data class Tournament(
    val id: Long = 0,
    val name: String,
    val startBalance: Double,
    val goalBalance: Double,
    val createdAt: Long,
    val active: Boolean = true,
    val rules: TournamentRules = TournamentRules(),
)

@Serializable
data class TournamentRules(
    val minSingleOdds: Double = 1.35,
    val maxSingleOdds: Double? = null,                 // null = no ceiling
    val minStakeFraction: Double = 0.50,              // user rule: at least 50% until threshold
    val stakeThreshold: Double = 100.0,               // above this, stakeFractionAbove applies
    val stakeFractionAbove: Double? = null,           // null = ask user
    val allowedCompetitions: List<String> = DEFAULT_COMPETITIONS,
    val preferDoubleChance: Boolean = true,
    val oneBetAtATime: Boolean = true,
)

val DEFAULT_COMPETITIONS = listOf(
    "UEFA Champions League", "UEFA Europa League", "UEFA Conference League", "UEFA Nations League",
    "Premier League", "LaLiga", "Serie A", "Bundesliga", "Ligue 1", "Primeira Liga", "Eredivisie",
    "Belgian Pro League", "Romanian SuperLiga", "Turkish Super Lig", "Greek Super League",
)

enum class BetStatus { PENDING, WON, LOST, VOID, CASHED_OUT }

@Serializable
data class Bet(
    val id: Long = 0,
    val tournamentId: Long,
    val placedAt: Long,
    val description: String,          // e.g. "Georgia v Hungary — X2" or builder summary
    val legs: List<BetLeg>,
    val odds: Double,                 // total decimal odds
    val modelProbability: Double?,    // 0..1 at time of placing
    val stake: Double,
    val status: BetStatus = BetStatus.PENDING,
    val returnAmount: Double? = null, // payout incl. stake when settled
    val balanceAfter: Double? = null, // user-reported or computed balance after settlement
    val suggestionId: Long? = null,   // link to the suggestion it came from
    val note: String = "",
)

@Serializable
data class BetLeg(
    val fixtureId: String,
    val matchLabel: String,           // "Georgia v Hungary"
    val kickoff: Long,
    val market: Market,
    val selection: String,            // e.g. "X2", "Over 2.5", "Haaland 1+ SOT"
    val line: Double? = null,
    val odds: Double?,                // null if price unknown (fair price used)
    val probability: Double?,
    val result: LegResult = LegResult.PENDING,
)

enum class LegResult { PENDING, WON, LOST, VOID }

// ---------- Scanning ----------

/** What the user asked the app to scan. Created from the instruction screen or a schedule. */
@Serializable
data class ScanRequest(
    val id: Long = 0,
    val tournamentId: Long,
    val instruction: String,                  // free text, e.g. "Nations League this weekend, safe picks"
    val competitions: List<String>,           // resolved competition names
    val fromTime: Long,
    val toTime: Long,
    val wantSingle: Boolean = true,
    val wantSameGameBuilder: Boolean = true,
    val wantMultiBuilders: Boolean = true,
    val useAi: Boolean = true,
    /** When non-empty, only these fixtures are analysed (chosen by the user in the calendar). */
    val fixtureIds: List<String> = emptyList(),
    val builderPreferences: BuilderPreferences = BuilderPreferences(),
    /** Use Claude web research for team news on the analysed fixtures (costs extra). */
    val useAiResearch: Boolean = true,
)

@Serializable
data class ScanSchedule(
    val id: Long = 0,
    val tournamentId: Long,
    val name: String,
    val instructionTemplate: String,
    val competitions: List<String>,
    val hourLocal: Int,                // 0..23, Europe/Berlin by default (device zone)
    val minuteLocal: Int,
    val daysAhead: Int = 2,
    val alertThreshold: Double = 0.70, // notify when a suggestion's probability >= this
    val enabled: Boolean = true,
)

// ---------- Football data ----------

@Serializable
data class Team(val id: String, val name: String, val country: String? = null)

@Serializable
data class Fixture(
    val id: String,                 // provider-prefixed, e.g. "fd:12345" or "af:678"
    val competition: String,
    val stage: String? = null,
    val home: Team,
    val away: Team,
    val kickoff: Long,
    val status: FixtureStatus = FixtureStatus.SCHEDULED,
    val homeGoals: Int? = null,
    val awayGoals: Int? = null,
    val providerIds: Map<String, String> = emptyMap(), // cross-provider ids: "fd","af","odds"
)

enum class FixtureStatus { SCHEDULED, LIVE, FINISHED, POSTPONED, CANCELLED }

enum class Market {
    MATCH_RESULT,      // 1 / X / 2
    DOUBLE_CHANCE,     // 1X / X2 / 12
    TOTAL_GOALS,       // over/under line
    BTTS,
    TEAM_GOALS,
    CORNERS_TOTAL,
    TEAM_CORNERS,
    CARDS_TOTAL,
    TEAM_CARDS,
    TEAM_SHOTS_ON_TARGET,
    PLAYER_SHOTS_ON_TARGET,
    PLAYER_SCORE_OR_ASSIST,
    TEAM_FOULS,
    GOALKEEPER_SAVES,
}

/** Bookmaker prices for one fixture. Keys use the selection strings below. */
@Serializable
data class MarketOdds(
    val fixtureId: String,
    val bookmaker: String,
    val fetchedAt: Long,
    val matchResult: Triple3? = null,              // home, draw, away decimal odds
    val doubleChance: Triple3? = null,             // 1X, 12, X2
    val totals: Map<Double, OverUnder> = emptyMap(),        // goal line -> prices
    val btts: OverUnder? = null,                   // over = yes, under = no
    val cornersTotals: Map<Double, OverUnder> = emptyMap(),
    val cardsTotals: Map<Double, OverUnder> = emptyMap(),
)

@Serializable data class Triple3(val a: Double, val b: Double, val c: Double)
@Serializable data class OverUnder(val over: Double, val under: Double)

/** Recent finished match of a team, from that team's perspective. */
@Serializable
data class TeamMatch(
    val date: Long,
    val competition: String,
    val opponent: String,
    val home: Boolean,
    val goalsFor: Int,
    val goalsAgainst: Int,
    val friendly: Boolean = false,
)

/** Per-team aggregates over a season or recent window (any field may be null when unknown). */
@Serializable
data class TeamStats(
    val teamId: String,
    val matches: Int,
    val goalsFor: Double? = null, val goalsAgainst: Double? = null,           // per match
    val shotsOnTargetFor: Double? = null, val shotsOnTargetAgainst: Double? = null,
    val cornersFor: Double? = null, val cornersAgainst: Double? = null,
    val yellowCards: Double? = null, val fouls: Double? = null, val foulsWon: Double? = null,
    val saves: Double? = null,
)

@Serializable
data class PlayerStats(
    val playerId: String, val name: String, val teamId: String,
    val minutes: Int, val goals: Int, val assists: Int, val shotsOnTarget: Int,
    val expectedStarter: Boolean? = null,
)

@Serializable
data class TeamNews(
    val teamId: String,
    val missingPlayers: List<String> = emptyList(),
    val coachChangedAt: Long? = null,     // when the current coach was appointed, if recent
    val notes: List<String> = emptyList(),
)

/** Everything the engine needs for one fixture. Built by the data layer. */
@Serializable
data class MatchInput(
    val fixture: Fixture,
    val odds: MarketOdds?,
    val homeForm: List<TeamMatch>,
    val awayForm: List<TeamMatch>,
    val homeStats: TeamStats?,
    val awayStats: TeamStats?,
    val homeNews: TeamNews?,
    val awayNews: TeamNews?,
    val players: List<PlayerStats> = emptyList(),
    val headToHead: List<TeamMatch> = emptyList(),   // from home team's perspective
    /** Extra context gathered by AI web research / extra stats. Null when not available. */
    val insight: NewsInsight? = null,
    /** Provider prediction (e.g. API-Football /predictions), kept separate from bookmaker odds. */
    val providerPrediction: ProviderPrediction? = null,
    /** League position context, when known. */
    val standings: StandingsContext? = null,
)

/** AI-researched news for one fixture. Every claim must carry a source URL. */
@Serializable
data class NewsInsight(
    val fixtureId: String,
    val researchedAt: Long,
    val homeNews: TeamNews?,
    val awayNews: TeamNews?,
    val expectedLineupsConfirmed: Boolean = false,
    val motivation: String? = null,              // e.g. "Hungary need a point to top the group"
    /** Suggested probability nudges keyed by "MARKET|pick" (e.g. "DOUBLE_CHANCE|X2"), each within ±0.05. */
    val adjustments: Map<String, Double> = emptyMap(),
    val adjustmentReasons: Map<String, String> = emptyMap(),
    val sources: List<String> = emptyList(),     // URLs actually read
    val summary: String = "",
    val confidence: Double = 0.5,                // 0..1, AI self-rated, used to scale adjustments
)

@Serializable
data class ProviderPrediction(
    val source: String,                          // "API-Football"
    val pHome: Double?, val pDraw: Double?, val pAway: Double?,
    val advice: String? = null,
    val underOver: String? = null,
)

@Serializable
data class StandingsContext(
    val homePosition: Int?, val awayPosition: Int?, val groupSize: Int?,
    val homePoints: Int?, val awayPoints: Int?, val note: String? = null,
)

/** User preferences for the builder optimiser. */
@Serializable
data class BuilderPreferences(
    val lowTargetOdds: Double = 2.0,
    val mediumTargetOdds: Double = 5.0,
    val highTargetOdds: Double = 20.0,
    val maxLegs: Int = 8,
    val allowCornersAndProps: Boolean = false,   // weakest markets; off by default
    val onePerMatchInMulti: Boolean = true,
)

// ---------- Engine output ----------

@Serializable
data class Selection(
    val fixtureId: String,
    val matchLabel: String,
    val kickoff: Long,
    val market: Market,
    val pick: String,             // "1","X","2","1X","X2","Over 2.5","SUI 3+ SOT", ...
    val line: Double? = null,
    val odds: Double?,            // bookmaker price if known
    val fairOdds: Double,         // 1 / probability
    val marketProbability: Double?, // margin-free from bookmaker, if priced
    val modelProbability: Double,   // final blended estimate
    val reasons: List<String>,
    val risks: List<String>,
    val edge: Boolean,              // true only with concrete evidence (>= 3 pts over market)
    // v1.3 additive fields (defaults keep old stored JSON decodable)
    val flags: List<String> = emptyList(),      // engine flag codes for this pick (DRAW_RISK, LOW_INFO, ...)
    val competition: String? = null,            // competition display name
    val learnedProbability: Double? = null,     // learning model (engine.ml) estimate for this pick, if it covers the market
)

@Serializable
data class MatchAnalysis(
    val fixture: Fixture,
    val expectedHomeGoals: Double,
    val expectedAwayGoals: Double,
    val pHome: Double, val pDraw: Double, val pAway: Double,
    val selections: List<Selection>,      // every market evaluated
    val flags: List<String>,              // rule hits: "COACH_CHANGE", "DERBY", "LOW_INFO", ...
    val excluded: Boolean,                // true if a hard rule says skip
    val model: ModelView? = null,         // v1.3: learning model view of the match
)

/**
 * v1.3: output of the learning prediction model (engine.ml) for one match, shown on the match detail screen.
 * Probabilities are 0..1. market* are margin-free bookmaker probabilities when odds are known.
 */
@Serializable
data class ModelView(
    val modelVersion: String,
    val expectedHomeGoals: Double,
    val expectedAwayGoals: Double,
    val pHome: Double, val pDraw: Double, val pAway: Double,
    val pOver25: Double? = null,
    val pBtts: Double? = null,
    val marketHome: Double? = null, val marketDraw: Double? = null, val marketAway: Double? = null,
    val homeRating: Double? = null,
    val awayRating: Double? = null,
    val confidence: String = "LOW",        // LOW / MEDIUM / HIGH (how much data the model has on both teams)
    val reasons: List<String> = emptyList(), // human-readable, e.g. "Model 54% vs market 47% → value"
    // match identity, so settlement can teach the model from every analysed match (not only picked ones)
    val homeTeam: String = "",
    val awayTeam: String = "",
    val competition: String = "",
    val kickoff: Long = 0L,
)

enum class Tier { LOW, MEDIUM, HIGH }

@Serializable
data class Builder(
    val title: String,
    val tier: Tier?,                       // null for same-game builder
    val legs: List<Selection>,
    val combinedOdds: Double,              // product of known odds or fair odds
    val combinedProbability: Double,       // correlation-adjusted when same game
    val weakestLeg: String,
)

/** The three-part output the user requires for every suggestion request. */
@Serializable
data class SuggestionSet(
    val id: Long = 0,
    val scanRequestId: Long,
    val tournamentId: Long,
    val createdAt: Long,
    val single: Selection?,               // single match outcome (1/2/1X/X2, odds > minSingleOdds)
    val singleAlternatives: List<Selection>,
    val sameGameBuilder: Builder?,
    val multiBuilders: List<Builder>,     // exactly LOW, MEDIUM, HIGH when available
    val stakeSuggestion: Double,          // money, from staking rule and current balance
    val notes: List<String>,              // data gaps, assumptions, honesty notes
    val aiReview: String? = null,         // optional Claude commentary
    val modelViews: Map<String, ModelView> = emptyMap(), // v1.3: fixtureId -> learning model view
    val competitions: Map<String, String> = emptyMap(),  // v1.3: fixtureId -> competition name
)

// ---------- Learning ----------

/** Tunable parameters the learner adjusts from settled results. Persisted as JSON. */
@Serializable
data class LearnedParams(
    val version: Int = 1,
    val marketWeight: Double = 0.70,          // blend weight of bookmaker probability (goals/result)
    val cornersMarketWeight: Double = 0.60,
    val formWindow: Int = 7,
    val homeAdvantage: Double = 0.25,         // goals
    val drawInflation: Double = 1.0,          // multiplier on model draw probability
    val calibration: Map<String, Calibration> = emptyMap(),   // per Market name
    val settledCount: Int = 0,
)

@Serializable
data class Calibration(
    val bins: List<Double> = listOf(0.0, 0.5, 0.6, 0.7, 0.8, 0.9, 1.01),
    val predicted: List<Double> = List(6) { 0.0 },   // sum of predicted p per bin
    val actual: List<Double> = List(6) { 0.0 },      // sum of outcomes per bin
    val count: List<Int> = List(6) { 0 },
)

/** A settled selection fed back into learning. */
@Serializable
data class SettledSelection(
    val market: Market,
    val pick: String,
    val predicted: Double,
    val marketProbability: Double?,
    val won: Boolean,
    val flags: List<String> = emptyList(),
    val settledAt: Long,
    val learnedProbability: Double? = null,   // v1.3: learning model estimate at scan time (for model-accuracy charts)
)
