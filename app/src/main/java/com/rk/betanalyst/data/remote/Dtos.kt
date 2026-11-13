package com.rk.betanalyst.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Provider DTOs. Every field is nullable with a default so partial / changed responses never crash.
 * API-Football responses are wrapped in {get, parameters, errors, results, paging, response};
 * the envelope is read as a JsonObject in ApiFootballClient and only `response` is decoded into these.
 */

// ===================== API-Football v3 =====================

@Serializable
data class AfFixtureItem(
    val fixture: AfFixture? = null,
    val league: AfLeague? = null,
    val teams: AfTeams? = null,
    val goals: AfGoals? = null,
    val score: AfScore? = null,
)

@Serializable
data class AfFixture(
    val id: Long? = null,
    val date: String? = null,
    val timestamp: Long? = null,
    val status: AfStatus? = null,
)

@Serializable
data class AfStatus(val short: String? = null, val long: String? = null, val elapsed: Int? = null)

@Serializable
data class AfLeague(
    val id: Int? = null,
    val name: String? = null,
    val country: String? = null,
    val season: Int? = null,
    val round: String? = null,
)

@Serializable
data class AfTeams(val home: AfTeam? = null, val away: AfTeam? = null)

@Serializable
data class AfTeam(val id: Long? = null, val name: String? = null)

@Serializable
data class AfGoals(val home: Int? = null, val away: Int? = null)

@Serializable
data class AfScore(
    val halftime: AfGoals? = null,
    val fulltime: AfGoals? = null,
    val extratime: AfGoals? = null,
    val penalty: AfGoals? = null,
)

// /odds
@Serializable
data class AfOddsItem(
    val fixture: AfFixture? = null,
    val bookmakers: List<AfBookmaker>? = null,
)

@Serializable
data class AfBookmaker(val id: Int? = null, val name: String? = null, val bets: List<AfBet>? = null)

@Serializable
data class AfBet(val id: Int? = null, val name: String? = null, val values: List<AfOddValue>? = null)

@Serializable
data class AfOddValue(val value: JsonElement? = null, val odd: JsonElement? = null)

// /teams/statistics (response is a single object)
@Serializable
data class AfTeamStatistics(
    val league: AfLeague? = null,
    val team: AfTeam? = null,
    val fixtures: AfStatFixtures? = null,
    val goals: AfStatGoals? = null,
    val cards: AfCards? = null,
)

@Serializable
data class AfStatFixtures(val played: AfHomeAwayTotal? = null)

@Serializable
data class AfHomeAwayTotal(val home: Int? = null, val away: Int? = null, val total: Int? = null)

@Serializable
data class AfStatGoals(
    @SerialName("for") val goalsFor: AfGoalBlock? = null,
    @SerialName("against") val goalsAgainst: AfGoalBlock? = null,
)

@Serializable
data class AfGoalBlock(
    val total: AfHomeAwayTotal? = null,
    val average: AfAverage? = null,
)

/** Averages are strings in the API ("1.5"); kept as JsonElement to accept numbers too. */
@Serializable
data class AfAverage(val home: JsonElement? = null, val away: JsonElement? = null, val total: JsonElement? = null)

@Serializable
data class AfCards(
    val yellow: Map<String, AfCardBucket?>? = null,
    val red: Map<String, AfCardBucket?>? = null,
)

@Serializable
data class AfCardBucket(val total: Int? = null, val percentage: String? = null)

// /injuries
@Serializable
data class AfInjury(val player: AfInjuredPlayer? = null, val team: AfTeam? = null, val fixture: AfFixture? = null)

@Serializable
data class AfInjuredPlayer(
    val id: Long? = null,
    val name: String? = null,
    val type: String? = null,    // "Missing Fixture" | "Questionable"
    val reason: String? = null,
)

// /coachs
@Serializable
data class AfCoach(val id: Long? = null, val name: String? = null, val career: List<AfCareer>? = null)

@Serializable
data class AfCareer(val team: AfTeam? = null, val start: String? = null, val end: String? = null)

// /players/topscorers
@Serializable
data class AfPlayerItem(val player: AfPlayerInfo? = null, val statistics: List<AfPlayerStat>? = null)

@Serializable
data class AfPlayerInfo(val id: Long? = null, val name: String? = null)

@Serializable
data class AfPlayerStat(
    val team: AfTeam? = null,
    val league: AfLeague? = null,
    val games: AfGames? = null,
    val goals: AfPlayerGoals? = null,
    val shots: AfShots? = null,
)

@Serializable
data class AfGames(val minutes: Int? = null, val appearences: Int? = null, val lineups: Int? = null)

@Serializable
data class AfPlayerGoals(val total: Int? = null, val assists: Int? = null, val saves: Int? = null)

@Serializable
data class AfShots(val total: Int? = null, val on: Int? = null)

// /fixtures/lineups
@Serializable
data class AfLineup(val team: AfTeam? = null, val startXI: List<AfLineupEntry>? = null)

@Serializable
data class AfLineupEntry(val player: AfInjuredPlayer? = null)

// /fixtures/statistics
@Serializable
data class AfFixtureStats(val team: AfTeam? = null, val statistics: List<AfStatEntry>? = null)

@Serializable
data class AfStatEntry(val type: String? = null, val value: JsonElement? = null)

// ===================== football-data.org v4 =====================

@Serializable
data class FdMatches(val matches: List<FdMatch>? = null)

@Serializable
data class FdMatch(
    val id: Long? = null,
    val utcDate: String? = null,
    val status: String? = null,
    val stage: String? = null,
    val matchday: Int? = null,
    val homeTeam: FdTeam? = null,
    val awayTeam: FdTeam? = null,
    val score: FdScore? = null,
    val competition: FdCompetition? = null,
    val season: FdSeason? = null,
)

@Serializable
data class FdTeam(val id: Long? = null, val name: String? = null, val shortName: String? = null, val tla: String? = null)

@Serializable
data class FdScore(
    val winner: String? = null,
    val duration: String? = null,
    val fullTime: FdGoals? = null,
    val halfTime: FdGoals? = null,
    val regularTime: FdGoals? = null,
)

@Serializable
data class FdGoals(val home: Int? = null, val away: Int? = null)

@Serializable
data class FdCompetition(val id: Long? = null, val name: String? = null, val code: String? = null, val type: String? = null)

@Serializable
data class FdSeason(val id: Long? = null, val startDate: String? = null, val endDate: String? = null)

@Serializable
data class FdError(val message: String? = null, val errorCode: Int? = null)

// ===================== The Odds API v4 =====================

@Serializable
data class OddsEvent(
    val id: String? = null,
    @SerialName("sport_key") val sportKey: String? = null,
    @SerialName("commence_time") val commenceTime: String? = null,
    @SerialName("home_team") val homeTeam: String? = null,
    @SerialName("away_team") val awayTeam: String? = null,
    val bookmakers: List<OddsBookmaker>? = null,
)

@Serializable
data class OddsBookmaker(val key: String? = null, val title: String? = null, val markets: List<OddsMarket>? = null)

@Serializable
data class OddsMarket(val key: String? = null, val outcomes: List<OddsOutcome>? = null)

@Serializable
data class OddsOutcome(val name: String? = null, val price: Double? = null, val point: Double? = null)

/**
 * Error body, e.g. HTTP 401 {"message":"Usage quota has been reached. See usage plans at ...",
 * "error_code":"OUT_OF_USAGE_CREDITS","details_url":"https://the-odds-api.com/liveapi/guides/v4/api-error-codes.html#..."}.
 * Codes: the-odds-api.com/liveapi/guides/v4/api-error-codes.html.
 */
@Serializable
data class OddsError(
    val message: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("details_url") val detailsUrl: String? = null,
)

// /v4/sports/{sport}/scores
@Serializable
data class OddsScoreEvent(
    val id: String? = null,
    @SerialName("sport_key") val sportKey: String? = null,
    @SerialName("commence_time") val commenceTime: String? = null,
    val completed: Boolean? = null,
    @SerialName("home_team") val homeTeam: String? = null,
    @SerialName("away_team") val awayTeam: String? = null,
    val scores: List<OddsScore>? = null,
    @SerialName("last_update") val lastUpdate: String? = null,
)

/** `score` is documented as a string ("2"); kept as JsonElement to accept numbers too. */
@Serializable
data class OddsScore(val name: String? = null, val score: JsonElement? = null)

// /v4/sports?all=true (free, no quota)
@Serializable
data class OddsSport(
    val key: String? = null,
    val group: String? = null,
    val title: String? = null,
    val description: String? = null,
    val active: Boolean? = null,
    @SerialName("has_outrights") val hasOutrights: Boolean? = null,
)

// ===================== API-Football: /predictions, /standings =====================

@Serializable
data class AfPredictionItem(val predictions: AfPredictions? = null)

@Serializable
data class AfPredictions(
    val winner: AfPredWinner? = null,
    @SerialName("win_or_draw") val winOrDraw: JsonElement? = null,
    @SerialName("under_over") val underOver: JsonElement? = null,
    val advice: String? = null,
    val percent: AfPercent? = null,
)

@Serializable
data class AfPredWinner(val id: Long? = null, val name: String? = null, val comment: String? = null)

/** Values are strings like "45%". */
@Serializable
data class AfPercent(val home: JsonElement? = null, val draw: JsonElement? = null, val away: JsonElement? = null)

@Serializable
data class AfStandingsItem(val league: AfStandingsLeague? = null)

/** `standings` is a list of groups, each a list of rows (one group for plain leagues). */
@Serializable
data class AfStandingsLeague(
    val id: Int? = null,
    val name: String? = null,
    val season: Int? = null,
    val standings: List<List<AfStandingRow>>? = null,
)

@Serializable
data class AfStandingRow(
    val rank: Int? = null,
    val team: AfTeam? = null,
    val points: Int? = null,
    val group: String? = null,
)

// ===================== football-data.org: /competitions/{code}/standings =====================

@Serializable
data class FdStandingsResponse(val standings: List<FdStanding>? = null)

@Serializable
data class FdStanding(
    val stage: String? = null,
    val type: String? = null,      // TOTAL | HOME | AWAY
    val group: String? = null,
    val table: List<FdTableRow>? = null,
)

@Serializable
data class FdTableRow(val position: Int? = null, val team: FdTeam? = null, val points: Int? = null, val playedGames: Int? = null)

// ===================== The Odds API: /events/{eventId}/odds (single event object) =====================
// Same shape as OddsEvent; decoded with OddsEvent.serializer().
