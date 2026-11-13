package com.rk.betanalyst.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TournamentDao {
    @Query("SELECT * FROM tournaments ORDER BY active DESC, createdAt DESC")
    fun observeAll(): Flow<List<TournamentEntity>>

    @Query("SELECT * FROM tournaments WHERE id = :id LIMIT 1")
    suspend fun get(id: Long): TournamentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: TournamentEntity): Long

    @Query("DELETE FROM tournaments WHERE id = :id")
    suspend fun delete(id: Long): Int
}

@Dao
interface BetDao {
    @Query("SELECT * FROM bets WHERE tournamentId = :tournamentId ORDER BY placedAt DESC, id DESC")
    fun observeForTournament(tournamentId: Long): Flow<List<BetEntity>>

    @Query("SELECT * FROM bets WHERE tournamentId = :tournamentId ORDER BY placedAt ASC, id ASC")
    suspend fun listForTournamentAsc(tournamentId: Long): List<BetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: BetEntity): Long

    @Query("DELETE FROM bets WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM bets WHERE tournamentId = :tournamentId")
    suspend fun deleteForTournament(tournamentId: Long): Int
}

@Dao
interface ScanDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRequest(e: ScanRequestEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSuggestion(e: SuggestionSetEntity): Long

    @Query("SELECT * FROM suggestion_sets WHERE tournamentId = :tournamentId ORDER BY createdAt DESC, id DESC")
    fun observeSuggestions(tournamentId: Long): Flow<List<SuggestionSetEntity>>

    @Query("SELECT * FROM suggestion_sets WHERE id = :id LIMIT 1")
    suspend fun suggestion(id: Long): SuggestionSetEntity?

    @Query("SELECT * FROM schedules ORDER BY hourLocal ASC, minuteLocal ASC, id ASC")
    fun observeSchedules(): Flow<List<ScheduleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSchedule(e: ScheduleEntity): Long

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun deleteSchedule(id: Long): Int

    @Query("SELECT * FROM learned_params WHERE id = 1 LIMIT 1")
    suspend fun learnedParams(): LearnedParamsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveLearnedParams(e: LearnedParamsEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSettled(items: List<SettledEntity>): List<Long>

    @Query("SELECT * FROM settled_selections WHERE settledAt >= :time ORDER BY settledAt ASC, id ASC")
    suspend fun settledSince(time: Long): List<SettledEntity>
}

@Dao
interface ApiDao {
    @Query("SELECT * FROM api_cache WHERE `key` = :key LIMIT 1")
    suspend fun cache(key: String): ApiCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCache(e: ApiCacheEntity): Long

    @Query("DELETE FROM api_cache WHERE fetchedAt < :olderThan")
    suspend fun pruneCache(olderThan: Long): Int

    @Query("SELECT * FROM api_usage WHERE `key` = :key LIMIT 1")
    suspend fun usage(key: String): ApiUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putUsage(e: ApiUsageEntity): Long

    @Query("DELETE FROM api_usage WHERE updatedAt < :olderThan")
    suspend fun pruneUsage(olderThan: Long): Int
}
