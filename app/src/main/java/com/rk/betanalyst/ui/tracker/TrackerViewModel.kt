package com.rk.betanalyst.ui.tracker

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.LegResult
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TrackerUi(
    val loading: Boolean = true,
    val tournament: Tournament? = null,
    val bets: List<Bet> = emptyList(),
    val balance: Double = 0.0,
    val series: List<Double> = emptyList(),
    val wins: Int = 0,
    val losses: Int = 0,
    val hitRate: Double? = null,
    val avgPredicted: Double? = null,
    val lessons: List<String> = emptyList(),
    val lessonsLoading: Boolean = false,
    val error: String? = null,
    /** Last quick-settled bet as it was before (for Undo), plus the label shown. */
    val undoBet: Bet? = null,
    val undoLabel: String? = null,
)

/** Pure helpers for balances and settlement (kept out of the composables). */
object BetMath {
    /** Profit/loss of a settled bet; 0 for pending. */
    fun net(b: Bet): Double = when (b.status) {
        BetStatus.PENDING -> 0.0
        BetStatus.WON -> (b.returnAmount ?: (b.stake * b.odds)) - b.stake
        BetStatus.LOST -> (b.returnAmount ?: 0.0) - b.stake
        BetStatus.VOID -> (b.returnAmount ?: b.stake) - b.stake
        BetStatus.CASHED_OUT -> (b.returnAmount ?: b.stake) - b.stake
    }

    /** Balance after each settled bet in placement order, starting with the start balance. */
    fun series(t: Tournament, bets: List<Bet>): List<Double> {
        val out = mutableListOf(t.startBalance)
        var bal = t.startBalance
        bets.filter { it.status != BetStatus.PENDING }.sortedBy { it.placedAt }.forEach { b ->
            bal = b.balanceAfter ?: (bal + net(b))
            out += bal
        }
        return out
    }

    fun settle(bet: Bet, status: BetStatus, payout: Double?, balanceAfter: Double?): Bet {
        val ret: Double? = when (status) {
            BetStatus.PENDING -> null
            BetStatus.WON -> payout ?: (bet.stake * bet.odds)
            BetStatus.LOST -> 0.0
            BetStatus.VOID -> bet.stake
            BetStatus.CASHED_OUT -> payout ?: bet.stake
        }
        val single = bet.legs.size == 1
        val legs = when (status) {
            BetStatus.WON -> bet.legs.map { it.copy(result = LegResult.WON) }
            BetStatus.LOST -> if (single) bet.legs.map { it.copy(result = LegResult.LOST) } else bet.legs
            BetStatus.VOID -> if (single) bet.legs.map { it.copy(result = LegResult.VOID) } else bet.legs
            BetStatus.PENDING -> bet.legs.map { it.copy(result = LegResult.PENDING) }
            BetStatus.CASHED_OUT -> bet.legs
        }
        return bet.copy(
            status = status,
            returnAmount = ret,
            balanceAfter = if (status == BetStatus.PENDING) null else balanceAfter,
            legs = legs,
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TrackerViewModel(private val container: AppContainer) : ViewModel() {
    private val active = ActiveTournamentStore.get(container)
    private val _state = MutableStateFlow(TrackerUi())
    val state: StateFlow<TrackerUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            active.id
                .flatMapLatest { id ->
                    if (id == null) flowOf<Pair<Long?, List<Bet>>>(null to emptyList())
                    else container.tracker.bets(id).map<List<Bet>, Pair<Long?, List<Bet>>> { id to it }
                }
                .catch { e -> _state.update { it.copy(loading = false, error = "Could not load bets: ${e.readable()}") } }
                .collectLatest { (id, bets) ->
                    if (id == null) {
                        _state.update { TrackerUi(loading = false, lessons = it.lessons) }
                        return@collectLatest
                    }
                    val t = attempt { container.tracker.tournament(id) }.getOrNull()
                    val bal = attempt { container.tracker.currentBalance(id) }.getOrNull()
                    val settled = bets.filter { it.status == BetStatus.WON || it.status == BetStatus.LOST }
                    val wins = settled.count { it.status == BetStatus.WON }
                    val losses = settled.size - wins
                    val preds = settled.mapNotNull { it.modelProbability }
                    _state.update {
                        it.copy(
                            loading = false,
                            tournament = t,
                            bets = bets.sortedByDescending { b -> b.placedAt },
                            balance = bal ?: (t?.startBalance ?: 0.0),
                            series = if (t != null) BetMath.series(t, bets) else emptyList(),
                            wins = wins,
                            losses = losses,
                            hitRate = if (settled.isEmpty()) null else wins.toDouble() / settled.size,
                            avgPredicted = if (preds.isEmpty()) null else preds.average(),
                            error = null,
                        )
                    }
                }
        }
        refreshLessons()
    }

    fun refreshLessons() {
        _state.update { it.copy(lessonsLoading = true) }
        viewModelScope.launch {
            val result = attempt {
                withContext(Dispatchers.IO) {
                    val params = container.scans.learnedParams()
                    val since = System.currentTimeMillis() - 60L * 24 * 60 * 60 * 1000
                    container.learner.lessons(params, container.scans.settledSince(since))
                }
            }
            _state.update {
                it.copy(
                    lessonsLoading = false,
                    lessons = result.getOrElse { e -> listOf("Lessons unavailable: ${e.readable()}") },
                )
            }
        }
    }

    fun saveBet(b: Bet) {
        viewModelScope.launch {
            attempt { container.tracker.upsertBet(b) }
                .onFailure { e -> _state.update { it.copy(error = "Save failed: ${e.readable()}") } }
        }
    }

    fun settle(b: Bet, status: BetStatus, payout: Double?, balanceAfter: Double?) {
        saveBet(BetMath.settle(b, status, payout, balanceAfter))
    }

    /** One-tap Won/Lost with the same semantics as the settle dialog (payout = stake × odds, no balance-after). */
    fun quickSettle(b: Bet, status: BetStatus) {
        settle(b, status, null, null)
        val label = when (status) {
            BetStatus.WON -> "Marked as won"
            BetStatus.LOST -> "Marked as lost"
            else -> "Settled"
        }
        _state.update { it.copy(undoBet = b, undoLabel = label) }
        refreshLessons()
    }

    fun undoQuickSettle() {
        val original = _state.value.undoBet ?: return
        saveBet(original)
        _state.update { it.copy(undoBet = null, undoLabel = null) }
    }

    fun clearUndo() {
        _state.update { it.copy(undoBet = null, undoLabel = null) }
    }

    fun deleteBet(id: Long) {
        viewModelScope.launch {
            attempt { container.tracker.deleteBet(id) }
                .onFailure { e -> _state.update { it.copy(error = "Delete failed: ${e.readable()}") } }
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }
}
