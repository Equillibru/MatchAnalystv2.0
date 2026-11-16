@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class)

package com.rk.betanalyst.ui.slip

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.ProbChip
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import com.rk.betanalyst.ui.suggestions.TrackDraft
import com.rk.betanalyst.ui.suggestions.draftForBuilder
import com.rk.betanalyst.ui.suggestions.draftForSingle
import com.rk.betanalyst.ui.suggestions.toPendingBet
import com.rk.betanalyst.ui.theme.LocalBetColors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// Store
// ---------------------------------------------------------------------------------------------

/** One entry in the slip. Each entry becomes its own PENDING bet on confirm. Odds/stake are kept as typed text. */
data class SlipItem(
    val key: String,
    val kind: String,           // "Single", "Same game", "LOW multi", ...
    val draft: TrackDraft,
    val oddsText: String,
    val stakeText: String,
)

/** Process-wide bet slip (in memory; cleared when the app process ends). */
object BetSlipStore {
    private val _items = MutableStateFlow<List<SlipItem>>(emptyList())
    val items: StateFlow<List<SlipItem>> = _items.asStateFlow()

    fun contains(key: String): Boolean = _items.value.any { it.key == key }

    /** Adds the item, or removes it when it is already in the slip. Returns true when it is now in the slip. */
    fun toggle(item: SlipItem): Boolean {
        var added = false
        _items.update { list ->
            if (list.any { it.key == item.key }) {
                list.filterNot { it.key == item.key }
            } else {
                added = true
                list + item
            }
        }
        return added
    }

    fun remove(key: String) = _items.update { list -> list.filterNot { it.key == key } }

    fun removeAll(keys: Set<String>) = _items.update { list -> list.filterNot { it.key in keys } }

    fun setOdds(key: String, text: String) =
        _items.update { list -> list.map { if (it.key == key) it.copy(oddsText = text) else it } }

    fun setStake(key: String, text: String) =
        _items.update { list -> list.map { if (it.key == key) it.copy(stakeText = text) else it } }

    fun clear() {
        _items.value = emptyList()
    }
}

fun slipKeySingle(set: SuggestionSet, sel: Selection): String =
    "${set.id}|sel|${sel.fixtureId}|${sel.market.name}|${sel.pick}|${sel.line ?: ""}"

fun slipKeyBuilder(set: SuggestionSet, b: Builder): String =
    "${set.id}|builder|${b.tier?.name ?: "SGB"}|${b.title}|${b.legs.size}"

fun slipItemForSingle(set: SuggestionSet, sel: Selection, kind: String = "Single"): SlipItem {
    val d = draftForSingle(set, sel)
    return SlipItem(slipKeySingle(set, sel), kind, d, Fmt.odds(d.odds), Fmt.plain(d.defaultStake))
}

fun slipItemForBuilder(set: SuggestionSet, b: Builder, stake: Double): SlipItem {
    val d = draftForBuilder(set, b, stake)
    val kind = if (b.tier == null) "Same game" else "${b.tier?.name ?: ""} multi"
    return SlipItem(slipKeyBuilder(set, b), kind, d, Fmt.odds(d.odds), Fmt.plain(d.defaultStake))
}

/** Minimum stake under the tournament's staking rule, or null when the rule leaves it to the user. */
fun ruleMinStake(rules: TournamentRules, balance: Double): Double? =
    if (balance <= rules.stakeThreshold) balance * rules.minStakeFraction
    else rules.stakeFractionAbove?.let { balance * it }

// ---------------------------------------------------------------------------------------------
// ViewModel (activity scoped, created in AppRoot)
// ---------------------------------------------------------------------------------------------

data class SlipUi(
    val tournaments: List<Tournament> = emptyList(),
    val selectedId: Long? = null,
    val balance: Double? = null,
    val pendingBets: Int = 0,
    val placing: Boolean = false,
    val errors: Map<String, String> = emptyMap(),
    val message: String? = null,
)

class SlipViewModel(private val container: AppContainer) : ViewModel() {
    private val active = ActiveTournamentStore.get(container)
    private val selected = MutableStateFlow(active.id.value)
    private val _state = MutableStateFlow(SlipUi(selectedId = active.id.value))
    val state: StateFlow<SlipUi> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.tracker.tournaments()
                .catch { emit(emptyList()) }
                .collect { list ->
                    _state.update { it.copy(tournaments = list) }
                    if (selected.value == null || list.none { t -> t.id == selected.value }) {
                        val fallback = active.id.value?.takeIf { id -> list.any { t -> t.id == id } } ?: list.firstOrNull()?.id
                        if (fallback != selected.value) select(fallback)
                    }
                }
        }
        // Follow the app-wide active tournament (the user can still switch inside the slip).
        viewModelScope.launch {
            active.id.collect { id -> if (id != null) select(id) }
        }
        viewModelScope.launch {
            selected
                .flatMapLatest { id -> if (id == null) flowOf(emptyList<Bet>()) else container.tracker.bets(id) }
                .catch { emit(emptyList()) }
                .collectLatest { bets ->
                    val id = selected.value
                    val bal = if (id == null) null else attempt { container.tracker.currentBalance(id) }.getOrNull()
                    _state.update {
                        it.copy(balance = bal, pendingBets = bets.count { b -> b.status == BetStatus.PENDING })
                    }
                }
        }
    }

    fun select(id: Long?) {
        selected.value = id
        _state.update { it.copy(selectedId = id, balance = null) }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    /** Validates every slip item like the Track dialog does, then creates one PENDING bet per item. */
    fun placeAll(items: List<SlipItem>, onDone: (String) -> Unit) {
        val tid = selected.value
        if (tid == null) {
            onDone("Pick a tournament first.")
            return
        }
        val errors = mutableMapOf<String, String>()
        val parsed = mutableListOf<Triple<SlipItem, Double, Double>>()
        items.forEach { item ->
            val o = Fmt.parseNum(item.oddsText)
            val s = Fmt.parseNum(item.stakeText)
            when {
                o == null || o < 1.0 -> errors[item.key] = "Odds must be 1.00 or more."
                s == null || s < 0.0 -> errors[item.key] = "Stake must be 0 or more."
                else -> parsed += Triple(item, o, s)
            }
        }
        if (errors.isNotEmpty()) {
            _state.update { it.copy(errors = errors) }
            return
        }
        _state.update { it.copy(placing = true, errors = emptyMap()) }
        viewModelScope.launch {
            val done = mutableSetOf<String>()
            var failure: String? = null
            val now = System.currentTimeMillis()
            parsed.forEachIndexed { i, (item, odds, stake) ->
                val bet = item.draft.toPendingBet(
                    description = item.draft.description,
                    odds = odds,
                    stake = stake,
                    tournamentId = tid,
                    now = now + i, // keeps placement order stable for the balance chart
                )
                attempt { container.tracker.upsertBet(bet) }
                    .onSuccess { done += item.key }
                    .onFailure { e -> if (failure == null) failure = e.readable() }
            }
            BetSlipStore.removeAll(done)
            _state.update { it.copy(placing = false) }
            val msg = when {
                failure != null -> "Placed ${done.size} of ${parsed.size}. Failed: $failure"
                done.size == 1 -> "Placed 1 bet"
                else -> "Placed ${done.size} bets"
            }
            onDone(msg)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------------

/** One-tap toggle used on picks and builders. */
@Composable
fun AddToSlipButton(inSlip: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (compact) {
        if (inSlip) {
            FilledTonalButton(onClick = onClick, modifier = modifier) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Added")
            }
        } else {
            OutlinedButton(onClick = onClick, modifier = modifier) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        }
        return
    }
    if (inSlip) {
        FilledTonalButton(onClick = onClick, modifier = modifier) {
            Icon(Icons.Filled.Check, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Added")
        }
    } else {
        Button(onClick = onClick, modifier = modifier) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Add to bet")
        }
    }
}

/** Persistent bar above the navigation bar while the slip has items. */
@Composable
fun SlipBar(items: List<SlipItem>, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val total = items.sumOf { Fmt.parseNum(it.stakeText) ?: 0.0 }
    Surface(
        color = cs.primaryContainer,
        contentColor = cs.onPrimaryContainer,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Receipt, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (items.size == 1) "Bet builder: 1 bet" else "Bet builder: ${items.size} bets",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "Total stake ${Fmt.money(total)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = onOpen) { Text("Review") }
        }
    }
}

@Composable
fun SlipSheet(vm: SlipViewModel, onDismiss: () -> Unit, onToast: (String) -> Unit) {
    val items by BetSlipStore.items.collectAsStateWithLifecycle()
    val ui by vm.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    val tournament = ui.tournaments.firstOrNull { it.id == ui.selectedId }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Bet builder", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (items.isNotEmpty()) TextButton(onClick = { BetSlipStore.clear() }) { Text("Clear") }
            }
            TournamentPicker(ui.tournaments, tournament, onPick = { vm.select(it) })
            if (tournament != null) {
                val bal = ui.balance
                val min = if (bal != null) ruleMinStake(tournament.rules, bal) else null
                Text(
                    buildString {
                        append("Balance ")
                        append(Fmt.money(bal))
                        if (min != null) append(". Your rule: at least ").append(Fmt.money(min)).append(" per bet.")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                if (tournament.rules.oneBetAtATime && (items.size > 1 || ui.pendingBets > 0)) {
                    Text(
                        if (ui.pendingBets > 0) {
                            "This tournament allows one bet at a time and you already have ${ui.pendingBets} pending."
                        } else {
                            "This tournament allows one bet at a time. Each entry becomes a separate bet."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = bc.accent,
                    )
                }
            }
            if (items.isEmpty()) {
                Text(
                    "The bet builder is empty. Tap Add to bet on a pick.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
            items.forEach { item ->
                HorizontalDivider(color = cs.outlineVariant)
                SlipEntry(item, ui.errors[item.key])
            }
            if (items.isNotEmpty()) {
                val total = items.sumOf { Fmt.parseNum(it.stakeText) ?: 0.0 }
                val returns = items.sumOf { (Fmt.parseNum(it.stakeText) ?: 0.0) * (Fmt.parseNum(it.oddsText) ?: 0.0) }
                HorizontalDivider(color = cs.outlineVariant)
                Row(Modifier.fillMaxWidth()) {
                    Text("Total stake", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(Fmt.money(total), style = MaterialTheme.typography.titleMedium)
                }
                Row(Modifier.fillMaxWidth()) {
                    Text("Returns if all win", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(Fmt.money(returns), style = MaterialTheme.typography.titleMedium, color = bc.win)
                }
                Button(
                    onClick = {
                        vm.placeAll(items) { msg ->
                            onToast(msg)
                            if (BetSlipStore.items.value.isEmpty()) onDismiss()
                        }
                    },
                    enabled = !ui.placing && tournament != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (items.size == 1) "Place bet in ${tournament?.name ?: "tournament"}"
                        else "Place ${items.size} bets in ${tournament?.name ?: "tournament"}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "Bets are added to the Bets tab as pending. Estimates only, virtual money.",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TournamentPicker(tournaments: List<Tournament>, current: Tournament?, onPick: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = tournaments.isNotEmpty()) {
            Text(
                current?.name ?: if (tournaments.isEmpty()) "No tournament yet" else "Pick a tournament",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Switch tournament")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            tournaments.forEach { t ->
                DropdownMenuItem(
                    text = { Text(t.name) },
                    onClick = {
                        onPick(t.id)
                        open = false
                    },
                    leadingIcon = if (t.id == current?.id) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun SlipEntry(item: SlipItem, error: String?) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(item.kind, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                Text(
                    item.draft.description,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ProbChip(item.draft.probability)
            IconButton(onClick = { BetSlipStore.remove(item.key) }) {
                Icon(Icons.Filled.Close, contentDescription = "Remove from bet builder")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(item.oddsText, { BetSlipStore.setOdds(item.key, it) }, "Odds", Modifier.weight(1f))
            NumberField(item.stakeText, { BetSlipStore.setStake(item.key, it) }, "Stake \$", Modifier.weight(1f))
        }
        item.draft.priceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.tertiary) }
        val o = Fmt.parseNum(item.oddsText)
        val s = Fmt.parseNum(item.stakeText)
        if (o != null && s != null) {
            Text(
                "Returns ${Fmt.money(o * s)} if it wins",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
    }
}
