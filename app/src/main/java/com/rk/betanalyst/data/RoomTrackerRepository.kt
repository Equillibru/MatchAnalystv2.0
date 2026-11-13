package com.rk.betanalyst.data

import androidx.room.withTransaction
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.TrackerRepository
import com.rk.betanalyst.core.Tournament
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomTrackerRepository(private val db: AppDatabase) : TrackerRepository {

    private val tournamentDao = db.tournamentDao()
    private val betDao = db.betDao()

    override fun tournaments(): Flow<List<Tournament>> =
        tournamentDao.observeAll().map { list -> list.map { it.toModel() } }

    override suspend fun tournament(id: Long): Tournament? = tournamentDao.get(id)?.toModel()

    override suspend fun upsertTournament(t: Tournament): Long {
        val rowId = tournamentDao.upsert(t.toEntity())
        return if (t.id != 0L) t.id else rowId
    }

    override suspend fun deleteTournament(id: Long) {
        db.withTransaction {
            betDao.deleteForTournament(id)
            tournamentDao.delete(id)
        }
    }

    override fun bets(tournamentId: Long): Flow<List<Bet>> =
        betDao.observeForTournament(tournamentId).map { list -> list.map { it.toModel() } }

    override suspend fun upsertBet(b: Bet): Long {
        val rowId = betDao.upsert(b.toEntity())
        return if (b.id != 0L) b.id else rowId
    }

    override suspend fun deleteBet(id: Long) {
        betDao.delete(id)
    }

    /**
     * Contract rule: startBalance + sum(settled returns - stakes), unless a bet carries balanceAfter.
     * The latest bet (by placedAt, then id) with a balanceAfter is the anchor; settled bets placed after
     * it are added on top. PENDING bets do not change the balance (stake is not deducted until settled).
     */
    override suspend fun currentBalance(tournamentId: Long): Double {
        val t = tournamentDao.get(tournamentId) ?: return 0.0
        val all = betDao.listForTournamentAsc(tournamentId).map { it.toModel() }
        val anchorIndex = all.indexOfLast { it.balanceAfter != null }
        var balance = if (anchorIndex >= 0) all[anchorIndex].balanceAfter ?: t.startBalance else t.startBalance
        val after = if (anchorIndex >= 0) all.drop(anchorIndex + 1) else all
        for (b in after) balance += netResult(b)
        return balance
    }

    companion object {
        /** Net change in balance from one bet (0 while pending). */
        fun netResult(b: Bet): Double = when (b.status) {
            BetStatus.PENDING -> 0.0
            BetStatus.WON -> (b.returnAmount ?: (b.stake * b.odds)) - b.stake
            BetStatus.LOST -> (b.returnAmount ?: 0.0) - b.stake
            BetStatus.VOID -> (b.returnAmount ?: b.stake) - b.stake
            BetStatus.CASHED_OUT -> (b.returnAmount ?: b.stake) - b.stake
        }
    }
}
