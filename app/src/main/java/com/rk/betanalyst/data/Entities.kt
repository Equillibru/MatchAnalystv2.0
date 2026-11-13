package com.rk.betanalyst.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.json.Json

/** Shared JSON codec for the data layer (DB columns and provider responses). */
internal val DataJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
    allowSpecialFloatingPointValues = true
    coerceInputValues = true
}

@Entity(tableName = "tournaments")
data class TournamentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startBalance: Double,
    val goalBalance: Double,
    val createdAt: Long,
    val active: Boolean,
    val rulesJson: String,
)

@Entity(tableName = "bets", indices = [Index(value = ["tournamentId"])])
data class BetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tournamentId: Long,
    val placedAt: Long,
    val description: String,
    val legsJson: String,
    val odds: Double,
    val modelProbability: Double?,
    val stake: Double,
    val status: String,
    val returnAmount: Double?,
    val balanceAfter: Double?,
    val suggestionId: Long?,
    val note: String,
)

@Entity(tableName = "scan_requests", indices = [Index(value = ["tournamentId"])])
data class ScanRequestEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tournamentId: Long,
    val instruction: String,
    val competitionsJson: String,
    val fromTime: Long,
    val toTime: Long,
    val wantSingle: Boolean,
    val wantSameGameBuilder: Boolean,
    val wantMultiBuilders: Boolean,
    val useAi: Boolean,
    val createdAt: Long,
)

/** The full SuggestionSet is stored as JSON in [bodyJson]; key columns are duplicated for queries. */
@Entity(tableName = "suggestion_sets", indices = [Index(value = ["tournamentId"])])
data class SuggestionSetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scanRequestId: Long,
    val tournamentId: Long,
    val createdAt: Long,
    val bodyJson: String,
)

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tournamentId: Long,
    val name: String,
    val instructionTemplate: String,
    val competitionsJson: String,
    val hourLocal: Int,
    val minuteLocal: Int,
    val daysAhead: Int,
    val alertThreshold: Double,
    val enabled: Boolean,
)

@Entity(tableName = "settled_selections", indices = [Index(value = ["settledAt"])])
data class SettledEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val market: String,
    val pick: String,
    val predicted: Double,
    val marketProbability: Double?,
    val won: Boolean,
    val flagsJson: String,
    val settledAt: Long,
)

/** Single row (id = 1) holding LearnedParams as JSON. */
@Entity(tableName = "learned_params")
data class LearnedParamsEntity(
    @PrimaryKey val id: Int = 1,
    val json: String,
    val updatedAt: Long,
)

/** Cached provider responses (raw or trimmed JSON) to save free-tier quota. */
@Entity(tableName = "api_cache")
data class ApiCacheEntity(
    @PrimaryKey val key: String,
    val json: String,
    val fetchedAt: Long,
)

/** Request counters per provider and window (e.g. "af:day:2026-11-09"). */
@Entity(tableName = "api_usage")
data class ApiUsageEntity(
    @PrimaryKey val key: String,
    val value: Long,
    val updatedAt: Long,
)
