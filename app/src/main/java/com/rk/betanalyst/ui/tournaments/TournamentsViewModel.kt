package com.rk.betanalyst.ui.tournaments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TournamentRow(val tournament: Tournament, val balance: Double)

data class TournamentsUi(
    val loading: Boolean = true,
    val rows: List<TournamentRow> = emptyList(),
    val activeId: Long? = null,
    val error: String? = null,
)

class TournamentsViewModel(private val container: AppContainer) : ViewModel() {
    private val active = ActiveTournamentStore.get(container)
    private val refreshTick = MutableStateFlow(0)
    private val rows = MutableStateFlow<List<TournamentRow>?>(null)
    private val error = MutableStateFlow<String?>(null)

    val state: StateFlow<TournamentsUi> = combine(rows, active.id, error) { r, a, e ->
        TournamentsUi(loading = r == null, rows = r ?: emptyList(), activeId = a, error = e)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TournamentsUi())

    init {
        viewModelScope.launch {
            combine(container.tracker.tournaments(), refreshTick) { list, _ -> list }
                .catch { e -> error.value = "Could not load tournaments: ${e.readable()}" }
                .collectLatest { list ->
                    rows.value = list.map { t ->
                        val bal = attempt { container.tracker.currentBalance(t.id) }.getOrDefault(t.startBalance)
                        TournamentRow(t, bal)
                    }
                    val cur = active.id.value
                    if (list.isNotEmpty() && (cur == null || list.none { it.id == cur })) {
                        active.set(list.first().id)
                    } else if (list.isEmpty() && cur != null) {
                        active.set(null)
                    }
                }
        }
    }

    /** Balances depend on bets, which the tournaments flow does not observe. */
    fun refresh() {
        refreshTick.value = refreshTick.value + 1
    }

    fun setActive(id: Long) = active.set(id)

    fun save(t: Tournament) {
        viewModelScope.launch {
            attempt { container.tracker.upsertTournament(t) }
                .onSuccess { id ->
                    error.value = null
                    if (t.id == 0L || active.id.value == null) active.set(id)
                    refresh()
                }
                .onFailure { e -> error.value = "Save failed: ${e.readable()}" }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            attempt { container.tracker.deleteTournament(id) }
                .onSuccess { if (active.id.value == id) active.set(null) }
                .onFailure { e -> error.value = "Delete failed: ${e.readable()}" }
        }
    }

    fun clearError() {
        error.value = null
    }
}
