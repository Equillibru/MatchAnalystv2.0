@file:OptIn(ExperimentalMaterial3Api::class)

package com.rk.betanalyst.ui.suggestions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.GapLine
import com.rk.betanalyst.ui.common.Speak
import com.rk.betanalyst.ui.common.speak
import com.rk.betanalyst.ui.common.builderGapPoints
import com.rk.betanalyst.ui.common.EmptyState
import com.rk.betanalyst.ui.common.ErrorCard
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.ProbChip
import com.rk.betanalyst.ui.common.expectedValue
import com.rk.betanalyst.ui.slip.AddToSlipButton
import com.rk.betanalyst.ui.slip.BetSlipStore
import com.rk.betanalyst.ui.slip.slipItemForSingle
import com.rk.betanalyst.ui.slip.slipKeySingle
import com.rk.betanalyst.ui.theme.LocalBetColors

/** A match is treated as over 2 hours after kickoff (no result needed for the Upcoming/Past split). */
private const val MATCH_MS = 2L * 60 * 60 * 1000

/** Every kickoff in the set (single, alternatives, all builder legs). */
internal fun SuggestionSet.kickoffs(): List<Long> =
    listOfNotNull(single?.kickoff) + singleAlternatives.map { it.kickoff } +
        (sameGameBuilder?.legs?.map { it.kickoff } ?: emptyList()) + multiBuilders.flatMap { b -> b.legs.map { it.kickoff } }

internal fun SuggestionSet.isPast(now: Long): Boolean {
    val k = kickoffs()
    return if (k.isEmpty()) createdAt < now - 24L * 60 * 60 * 1000 else (k.maxOrNull() ?: 0L) < now - MATCH_MS
}

@Composable
fun SuggestionsScreen(
    container: AppContainer,
    onOpen: (Long) -> Unit,
    onGoScan: () -> Unit,
    onGoTournaments: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vm: SuggestionsViewModel = viewModel(factory = AppVmFactory(container) { SuggestionsViewModel(it) })
    val ui by vm.state.collectAsStateWithLifecycle()
    val slip by BetSlipStore.items.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) } // 0 upcoming, 1 past
    val now = remember(ui.items) { System.currentTimeMillis() }

    Box(modifier.fillMaxSize()) {
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            !ui.hasTournament -> Column(Modifier.align(Alignment.Center)) {
                EmptyState("No active tournament", "Pick or create one first.", "Tournaments", onGoTournaments, Icons.Filled.EmojiEvents)
            }
            ui.error != null -> Column(Modifier.padding(16.dp)) { ErrorCard(ui.error ?: "") }
            ui.items.isEmpty() -> Column(Modifier.align(Alignment.Center)) {
                EmptyState(
                    "No matches yet",
                    "Tap Scan for matches to pick dates, load matches and scan them. Every result has a single, a same-game builder and three multis.",
                    "Scan for matches",
                    onGoScan,
                    Icons.Filled.Lightbulb,
                )
            }
            else -> {
                val upcoming = ui.items.filter { !it.isPast(now) }
                    .sortedBy { s -> s.single?.kickoff ?: (s.kickoffs().minOrNull() ?: s.createdAt) }
                val past = ui.items.filter { it.isPast(now) }.sortedByDescending { it.createdAt }
                val shown = if (filter == 0) upcoming else past
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "filter") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = filter == 0, onClick = { filter = 0 }, label = { Text("Upcoming (${upcoming.size})") })
                                FilterChip(selected = filter == 1, onClick = { filter = 1 }, label = { Text("Past (${past.size})") })
                            }
                            // The old Scan tab lives here: a clearly labelled action, not a separate tab.
                            OutlinedButton(onClick = onGoScan, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Scan for new matches")
                            }
                        }
                    }
                    if (shown.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                if (filter == 0) "No upcoming matches. Tap Scan for new matches above." else "No past picks yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    items(shown, key = { it.id }) { s ->
                        val single = s.single
                        val key = if (single != null) slipKeySingle(s, single) else null
                        SuggestionRow(
                            s = s,
                            inSlip = key != null && slip.any { it.key == key },
                            onToggleSlip = { if (single != null) BetSlipStore.toggle(slipItemForSingle(s, single)) },
                            onClick = { onOpen(s.id) },
                        )
                    }
                }
            }
        }
    }
}

private fun builderLine(label: String, b: Builder): String {
    val gap = builderGapPoints(b)
    return "$label @ ${Fmt.odds(b.combinedOdds)} · ${Fmt.pct(b.combinedProbability)}" +
        (gap?.let { " · ${Fmt.gapText(it)}" } ?: "")
}

@Composable
private fun SuggestionRow(s: SuggestionSet, inSlip: Boolean, onToggleSlip: () -> Unit, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    AppCard(onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val single = s.single
            val kickoff = single?.kickoff ?: s.kickoffs().minOrNull()
            if (kickoff != null) {
                Text(
                    "${Fmt.day(kickoff)} · ${Fmt.time(kickoff)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (single != null) {
                val gap = Fmt.gapPoints(single.modelProbability, single.odds)
                val weak = isWeakPick(single)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.speak(
                        Speak.pick(single.matchLabel, single.pick, single.odds, single.modelProbability, null),
                    ),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            single.matchLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${single.pick} @ ${Fmt.odds(single.odds ?: single.fairOdds)}" + if (single.odds == null) " fair" else "",
                            style = MaterialTheme.typography.headlineSmall,
                            color = if (weak) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ProbChip(single.modelProbability, suffix = " model")
                    }
                }
                GapLine(gap, single.odds)
            } else {
                Text("No single passed the rules", style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            s.sameGameBuilder?.let { b ->
                Text(builderLine("Same game: ${b.legs.size} legs", b), style = MaterialTheme.typography.bodySmall)
            }
            if (s.multiBuilders.isNotEmpty()) {
                Text(
                    "Multis: " + s.multiBuilders.sortedBy { it.tier?.ordinal ?: -1 }.joinToString(" · ") {
                        "${it.tier?.name?.take(1) ?: "?"} ${Fmt.odds(it.combinedOdds)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Scanned ${Fmt.dateTime(s.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    modifier = Modifier.weight(1f),
                )
                if (single != null) {
                    Spacer(Modifier.width(8.dp))
                    AddToSlipButton(inSlip = inSlip, onClick = onToggleSlip, compact = true)
                }
            }
        }
    }
}
