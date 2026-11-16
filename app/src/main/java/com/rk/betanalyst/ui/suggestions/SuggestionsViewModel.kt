package com.rk.betanalyst.ui.suggestions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetLeg
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SuggestionsUi(
    val loading: Boolean = true,
    val hasTournament: Boolean = true,
    val items: List<SuggestionSet> = emptyList(),
    val error: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionsViewModel(container: AppContainer) : ViewModel() {
    private val active = ActiveTournamentStore.get(container)

    val state: StateFlow<SuggestionsUi> = active.id
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(SuggestionsUi(loading = false, hasTournament = false))
            } else {
                container.scans.suggestions(id).map { list ->
                    SuggestionsUi(loading = false, items = list.sortedByDescending { it.createdAt })
                }
            }
        }
        .catch { e -> emit(SuggestionsUi(loading = false, error = "Could not load: ${e.readable()}")) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SuggestionsUi())
}

/** A bet about to be tracked from one part of a suggestion; stake and odds are editable in the dialog. */
data class TrackDraft(
    val tournamentId: Long,
    val suggestionId: Long?,
    val description: String,
    val legs: List<BetLeg>,
    val odds: Double,
    val probability: Double?,
    val defaultStake: Double,
    val priceNote: String? = null,
)

/**
 * The PENDING bet created by "Track this" and by the bet slip (same semantics: description falls back
 * to the draft's, legs/probability/suggestionId from the draft, odds and stake as confirmed by the user).
 */
fun TrackDraft.toPendingBet(
    description: String,
    odds: Double,
    stake: Double,
    tournamentId: Long = this.tournamentId,
    now: Long = System.currentTimeMillis(),
): Bet = Bet(
    tournamentId = tournamentId,
    placedAt = now,
    description = description.ifBlank { this.description },
    legs = legs,
    odds = odds,
    modelProbability = probability,
    stake = stake,
    status = BetStatus.PENDING,
    suggestionId = suggestionId,
)

fun Selection.toLeg(): BetLeg = BetLeg(
    fixtureId = fixtureId,
    matchLabel = matchLabel,
    kickoff = kickoff,
    market = market,
    selection = pick,
    line = line,
    odds = odds,
    probability = modelProbability,
)

fun draftForSingle(set: SuggestionSet, sel: Selection): TrackDraft = TrackDraft(
    tournamentId = set.tournamentId,
    suggestionId = set.id.takeIf { it != 0L },
    description = "${sel.matchLabel} — ${sel.pick}",
    legs = listOf(sel.toLeg()),
    odds = sel.odds ?: sel.fairOdds,
    probability = sel.modelProbability,
    defaultStake = set.stakeSuggestion,
    priceNote = if (sel.odds == null) "No bookmaker price: fair odds shown. Enter the real odds." else null,
)

fun draftForBuilder(set: SuggestionSet, b: Builder, stake: Double): TrackDraft {
    val label = if (b.tier == null) {
        "Same game: " + (b.legs.firstOrNull()?.matchLabel ?: b.title)
    } else {
        b.title.ifBlank { "${b.tier?.name ?: ""} multi" }
    }
    val legsText = b.legs.joinToString("; ") { if (b.tier == null) it.pick else "${it.matchLabel} ${it.pick}" }
    val unpriced = b.legs.any { it.odds == null }
    return TrackDraft(
        tournamentId = set.tournamentId,
        suggestionId = set.id.takeIf { it != 0L },
        description = "$label — $legsText",
        legs = b.legs.map { it.toLeg() },
        odds = b.combinedOdds,
        probability = b.combinedProbability,
        defaultStake = stake,
        priceNote = if (unpriced) "Some legs have no price: odds include fair prices. Enter the real odds." else null,
    )
}

data class DetailUi(
    val loading: Boolean = true,
    val set: SuggestionSet? = null,
    val error: String? = null,
    val tournamentName: String? = null,
    val balance: Double? = null,
)

class SuggestionDetailViewModel(private val container: AppContainer, private val id: Long) : ViewModel() {
    private val _state = MutableStateFlow(DetailUi())
    val state: StateFlow<DetailUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            attempt { container.scans.suggestion(id) }
                .onSuccess { s ->
                    _state.update {
                        it.copy(loading = false, set = s, error = if (s == null) "Suggestion not found." else null)
                    }
                    if (s != null) {
                        val t = attempt { container.tracker.tournament(s.tournamentId) }.getOrNull()
                        val bal = attempt { container.tracker.currentBalance(s.tournamentId) }.getOrNull()
                        _state.update { it.copy(tournamentName = t?.name, balance = bal) }
                    }
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = "Could not load: ${e.readable()}") } }
        }
    }

    fun track(draft: TrackDraft, description: String, odds: Double, stake: Double, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val bet = draft.toPendingBet(description, odds, stake)
            attempt { container.tracker.upsertBet(bet) }
                .onSuccess { onDone("Bet placed: ${Fmt.money(stake)} @ ${Fmt.odds(odds)}") }
                .onFailure { e -> onDone("Could not track: ${e.readable()}") }
        }
    }
}
