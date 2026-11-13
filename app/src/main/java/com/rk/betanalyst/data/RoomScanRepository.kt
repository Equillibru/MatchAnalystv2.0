package com.rk.betanalyst.data

import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.ScanRepository
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanSchedule
import com.rk.betanalyst.core.SettledSelection
import com.rk.betanalyst.core.SuggestionSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomScanRepository(db: AppDatabase) : ScanRepository {

    private val dao = db.scanDao()

    override suspend fun saveRequest(r: ScanRequest): Long {
        val rowId = dao.upsertRequest(r.toEntity(System.currentTimeMillis()))
        return if (r.id != 0L) r.id else rowId
    }

    override suspend fun saveSuggestions(s: SuggestionSet): Long {
        val rowId = dao.upsertSuggestion(s.toEntity())
        return if (s.id != 0L) s.id else rowId
    }

    override fun suggestions(tournamentId: Long): Flow<List<SuggestionSet>> =
        dao.observeSuggestions(tournamentId).map { list -> list.mapNotNull { it.toModelOrNull() } }

    override suspend fun suggestion(id: Long): SuggestionSet? = dao.suggestion(id)?.toModelOrNull()

    override fun schedules(): Flow<List<ScanSchedule>> =
        dao.observeSchedules().map { list -> list.map { it.toModel() } }

    override suspend fun upsertSchedule(s: ScanSchedule): Long {
        val rowId = dao.upsertSchedule(s.toEntity())
        return if (s.id != 0L) s.id else rowId
    }

    override suspend fun deleteSchedule(id: Long) {
        dao.deleteSchedule(id)
    }

    override suspend fun learnedParams(): LearnedParams {
        val row = dao.learnedParams() ?: return LearnedParams()
        return runCatching { DataJson.decodeFromString(LearnedParams.serializer(), row.json) }
            .getOrDefault(LearnedParams())
    }

    override suspend fun saveLearnedParams(p: LearnedParams) {
        dao.saveLearnedParams(
            LearnedParamsEntity(
                id = 1,
                json = DataJson.encodeToString(LearnedParams.serializer(), p),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    override suspend fun addSettled(items: List<SettledSelection>) {
        if (items.isEmpty()) return
        dao.insertSettled(items.map { it.toEntity() })
    }

    override suspend fun settledSince(time: Long): List<SettledSelection> =
        dao.settledSince(time).mapNotNull { it.toModelOrNull() }
}
