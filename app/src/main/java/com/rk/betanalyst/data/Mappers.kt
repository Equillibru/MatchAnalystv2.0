package com.rk.betanalyst.data

import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetLeg
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanSchedule
import com.rk.betanalyst.core.SettledSelection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TournamentRules
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

private val stringList = ListSerializer(String.serializer())
private val legList = ListSerializer(BetLeg.serializer())

internal fun encodeStrings(list: List<String>): String = DataJson.encodeToString(stringList, list)

internal fun decodeStrings(s: String): List<String> =
    runCatching { DataJson.decodeFromString(stringList, s) }.getOrDefault(emptyList())

// ---------- Tournament ----------

internal fun Tournament.toEntity(): TournamentEntity = TournamentEntity(
    id = id,
    name = name,
    startBalance = startBalance,
    goalBalance = goalBalance,
    createdAt = createdAt,
    active = active,
    rulesJson = DataJson.encodeToString(TournamentRules.serializer(), rules),
)

/** DEFAULT_COMPETITIONS before the 4 extra leagues were added; tournaments saved with exactly this list are upgraded. */
internal val OLD_DEFAULT_COMPETITIONS = listOf(
    "UEFA Champions League", "UEFA Europa League", "UEFA Conference League", "UEFA Nations League",
    "Premier League", "LaLiga", "Serie A", "Bundesliga", "Ligue 1", "Primeira Liga", "Eredivisie",
)

internal fun TournamentRules.upgradedCompetitions(): TournamentRules =
    if (allowedCompetitions == OLD_DEFAULT_COMPETITIONS) copy(allowedCompetitions = DEFAULT_COMPETITIONS) else this

internal fun TournamentEntity.toModel(): Tournament = Tournament(
    id = id,
    name = name,
    startBalance = startBalance,
    goalBalance = goalBalance,
    createdAt = createdAt,
    active = active,
    rules = (runCatching { DataJson.decodeFromString(TournamentRules.serializer(), rulesJson) }.getOrNull()
        ?: TournamentRules()).upgradedCompetitions(),
)

// ---------- Bet ----------

internal fun Bet.toEntity(): BetEntity = BetEntity(
    id = id,
    tournamentId = tournamentId,
    placedAt = placedAt,
    description = description,
    legsJson = DataJson.encodeToString(legList, legs),
    odds = odds,
    modelProbability = modelProbability,
    stake = stake,
    status = status.name,
    returnAmount = returnAmount,
    balanceAfter = balanceAfter,
    suggestionId = suggestionId,
    note = note,
)

internal fun BetEntity.toModel(): Bet = Bet(
    id = id,
    tournamentId = tournamentId,
    placedAt = placedAt,
    description = description,
    legs = runCatching { DataJson.decodeFromString(legList, legsJson) }.getOrDefault(emptyList()),
    odds = odds,
    modelProbability = modelProbability,
    stake = stake,
    status = BetStatus.entries.firstOrNull { it.name == status } ?: BetStatus.PENDING,
    returnAmount = returnAmount,
    balanceAfter = balanceAfter,
    suggestionId = suggestionId,
    note = note,
)

// ---------- Scan request ----------

internal fun ScanRequest.toEntity(now: Long): ScanRequestEntity = ScanRequestEntity(
    id = id,
    tournamentId = tournamentId,
    instruction = instruction,
    competitionsJson = encodeStrings(competitions),
    fromTime = fromTime,
    toTime = toTime,
    wantSingle = wantSingle,
    wantSameGameBuilder = wantSameGameBuilder,
    wantMultiBuilders = wantMultiBuilders,
    useAi = useAi,
    createdAt = now,
)

// ---------- Suggestion set ----------

internal fun SuggestionSet.toEntity(): SuggestionSetEntity = SuggestionSetEntity(
    id = id,
    scanRequestId = scanRequestId,
    tournamentId = tournamentId,
    createdAt = createdAt,
    bodyJson = DataJson.encodeToString(SuggestionSet.serializer(), this),
)

internal fun SuggestionSetEntity.toModelOrNull(): SuggestionSet? =
    runCatching { DataJson.decodeFromString(SuggestionSet.serializer(), bodyJson) }
        .getOrNull()
        ?.copy(id = id, scanRequestId = scanRequestId, tournamentId = tournamentId, createdAt = createdAt)

// ---------- Schedule ----------

internal fun ScanSchedule.toEntity(): ScheduleEntity = ScheduleEntity(
    id = id,
    tournamentId = tournamentId,
    name = name,
    instructionTemplate = instructionTemplate,
    competitionsJson = encodeStrings(competitions),
    hourLocal = hourLocal,
    minuteLocal = minuteLocal,
    daysAhead = daysAhead,
    alertThreshold = alertThreshold,
    enabled = enabled,
)

internal fun ScheduleEntity.toModel(): ScanSchedule = ScanSchedule(
    id = id,
    tournamentId = tournamentId,
    name = name,
    instructionTemplate = instructionTemplate,
    competitions = decodeStrings(competitionsJson),
    hourLocal = hourLocal,
    minuteLocal = minuteLocal,
    daysAhead = daysAhead,
    alertThreshold = alertThreshold,
    enabled = enabled,
)

// ---------- Settled selection ----------

internal fun SettledSelection.toEntity(): SettledEntity = SettledEntity(
    id = 0,
    market = market.name,
    pick = pick,
    predicted = predicted,
    marketProbability = marketProbability,
    won = won,
    // v1.3: the table has no learnedProbability column (DB stays at version 1, no migration): it travels inside
    // flagsJson as one "LP:<value>" entry and is unpacked again in toModelOrNull().
    flagsJson = encodeStrings(flags.filterNot { it.startsWith(LEARNED_PROB_PREFIX) } +
        listOfNotNull(learnedProbability?.let { LEARNED_PROB_PREFIX + it.toString() })),
    settledAt = settledAt,
)

internal const val LEARNED_PROB_PREFIX = "LP:"

internal fun SettledEntity.toModelOrNull(): SettledSelection? {
    val m = Market.entries.firstOrNull { it.name == market } ?: return null
    val rawFlags = decodeStrings(flagsJson)
    return SettledSelection(
        market = m,
        pick = pick,
        predicted = predicted,
        marketProbability = marketProbability,
        won = won,
        flags = rawFlags.filterNot { it.startsWith(LEARNED_PROB_PREFIX) },
        settledAt = settledAt,
        learnedProbability = rawFlags.firstOrNull { it.startsWith(LEARNED_PROB_PREFIX) }
            ?.removePrefix(LEARNED_PROB_PREFIX)?.toDoubleOrNull(),
    )
}
