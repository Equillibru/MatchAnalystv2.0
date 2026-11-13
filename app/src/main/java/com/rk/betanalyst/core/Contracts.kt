package com.rk.betanalyst.core

import kotlinx.coroutines.flow.Flow

/*
 * SHARED CONTRACT — interfaces between packages. Owners:
 *   data/   (Agent DATA)   implements TrackerRepository, FootballDataGateway, SettingsStore, ScanRepository
 *   engine/ (Agent ENGINE) implements PredictionEngine, Learner, InstructionParser
 *   ai/     (Agent AI)     implements AiAnalyst;  work/ (Agent AI) implements ScanScheduler + workers
 *   ui/     (Agent UI)     consumes everything through AppContainer
 * AppContainer (core/AppContainer.kt) is written by the PM and wires concrete classes.
 */

interface TrackerRepository {
    fun tournaments(): Flow<List<Tournament>>
    suspend fun tournament(id: Long): Tournament?
    suspend fun upsertTournament(t: Tournament): Long
    suspend fun deleteTournament(id: Long)

    fun bets(tournamentId: Long): Flow<List<Bet>>
    suspend fun upsertBet(b: Bet): Long
    suspend fun deleteBet(id: Long)
    /** Current balance = startBalance + sum(settled returns - stakes) unless a bet carries balanceAfter (latest wins). */
    suspend fun currentBalance(tournamentId: Long): Double
}

interface ScanRepository {
    suspend fun saveRequest(r: ScanRequest): Long
    suspend fun saveSuggestions(s: SuggestionSet): Long
    fun suggestions(tournamentId: Long): Flow<List<SuggestionSet>>
    suspend fun suggestion(id: Long): SuggestionSet?

    fun schedules(): Flow<List<ScanSchedule>>
    suspend fun upsertSchedule(s: ScanSchedule): Long
    suspend fun deleteSchedule(id: Long)

    suspend fun learnedParams(): LearnedParams
    suspend fun saveLearnedParams(p: LearnedParams)
    suspend fun addSettled(items: List<SettledSelection>)
    suspend fun settledSince(time: Long): List<SettledSelection>
}

/** Read-only football data from licensed APIs (football-data.org, API-Football, The Odds API). */
interface FootballDataGateway {
    /** Fixtures in [from,to] for the given competition names (names as in DEFAULT_COMPETITIONS). */
    suspend fun fixtures(competitions: List<String>, from: Long, to: Long): DataResult<List<Fixture>>
    /** Full engine input for one fixture; missing parts are null/empty, never invented. */
    suspend fun matchInput(fixture: Fixture): DataResult<MatchInput>
    /** Latest state of a fixture (for settling). */
    suspend fun result(fixture: Fixture): DataResult<Fixture>
    /** Remaining free-tier quota per provider, for the settings screen. */
    suspend fun quotas(): Map<String, String>
}

sealed interface DataResult<out T> {
    data class Ok<T>(val value: T, val warnings: List<String> = emptyList()) : DataResult<T>
    data class Err(val message: String, val missingKey: String? = null) : DataResult<Nothing>
}

data class ApiKeys(
    val anthropic: String? = null,
    val footballData: String? = null,   // football-data.org X-Auth-Token
    val apiFootball: String? = null,    // api-sports.io x-apisports-key
    val oddsApi: String? = null,        // the-odds-api.com apiKey
)

interface SettingsStore {
    fun keys(): ApiKeys
    fun saveKeys(k: ApiKeys)
    var claudeModel: String             // default "claude-sonnet-5-5" (editable in settings)
    var activeTournamentId: Long?
    var notificationsEnabled: Boolean
}

interface InstructionParser {
    /** Turns free text ("Nations League this weekend") into a ScanRequest (no network). */
    fun parse(text: String, tournamentId: Long, now: Long, defaults: TournamentRules): ScanRequest
}

interface PredictionEngine {
    fun analyse(input: MatchInput, params: LearnedParams, rules: TournamentRules, now: Long): MatchAnalysis
    /** Builds the 3-part output from analysed matches. */
    fun suggest(
        request: ScanRequest,
        analyses: List<MatchAnalysis>,
        rules: TournamentRules,
        balance: Double,
        now: Long,
    ): SuggestionSet
}

interface Learner {
    fun update(params: LearnedParams, settled: List<SettledSelection>): LearnedParams
    /** Human-readable lessons for the UI and the AI prompt. */
    fun lessons(params: LearnedParams, settled: List<SettledSelection>): List<String>
}

interface AiAnalyst {
    /** Optional deep review of the engine output; returns null when no key or on failure. */
    suspend fun review(set: SuggestionSet, analyses: List<MatchAnalysis>, lessons: List<String>, instruction: String): String?
    /** Optional: AI reads the instruction and extra context (team news text) to adjust flags. */
    suspend fun enrichNews(input: MatchInput): TeamNewsUpdate?
    /**
     * Web research for one fixture (injuries, suspensions, coach changes, expected lineups, motivation)
     * with cited sources and bounded probability nudges. Null when disabled, no key, over budget or on error.
     */
    suspend fun research(input: MatchInput, instruction: String): NewsInsight?
}

data class TeamNewsUpdate(val home: TeamNews?, val away: TeamNews?, val sourceNote: String)

/** Runs a full scan end to end: fetch -> analyse -> suggest -> AI review -> save -> notify. */
interface ScanRunner {
    suspend fun run(request: ScanRequest, notify: Boolean): DataResult<SuggestionSet>
}

interface ScanScheduler {
    fun syncSchedules(schedules: List<ScanSchedule>)   // (re)enqueue WorkManager jobs
    fun scheduleSettlementCheck()                      // periodic: settle bets/suggestions, run learner
    fun runNow(request: ScanRequest)
}
