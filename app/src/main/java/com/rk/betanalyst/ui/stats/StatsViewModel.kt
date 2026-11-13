package com.rk.betanalyst.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Bet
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

data class StatsUi(
    val loading: Boolean = true,
    val tournament: Tournament? = null,
    val bets: BetStats = BetStats(),
    val balance: Double? = null,
    val model: ModelStats = ModelStats(),
    val modelLoading: Boolean = true,
    val error: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModel(private val container: AppContainer) : ViewModel() {
    private val active = ActiveTournamentStore.get(container)
    private val _state = MutableStateFlow(StatsUi())
    val state: StateFlow<StatsUi> = _state.asStateFlow()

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
                        _state.update { it.copy(loading = false, tournament = null, bets = BetStats(), balance = null) }
                        return@collectLatest
                    }
                    val t = attempt { container.tracker.tournament(id) }.getOrNull()
                    val bal = attempt { container.tracker.currentBalance(id) }.getOrNull()
                    val stats = if (t != null) withContext(Dispatchers.Default) { betStats(t, bets) } else BetStats()
                    _state.update { it.copy(loading = false, tournament = t, bets = stats, balance = bal, error = null) }
                }
        }
        refreshModel()
    }

    /** Model accuracy over every settled pick the learner has seen (all tournaments). */
    fun refreshModel() {
        _state.update { it.copy(modelLoading = true) }
        viewModelScope.launch {
            val r = attempt {
                withContext(Dispatchers.IO) {
                    val settled = container.scans.settledSince(0L)
                    modelStats(settled)
                }
            }
            _state.update {
                it.copy(
                    modelLoading = false,
                    model = r.getOrElse { ModelStats() },
                    error = r.exceptionOrNull()?.let { e -> "Could not load model accuracy: ${e.readable()}" } ?: it.error,
                )
            }
        }
    }
}
