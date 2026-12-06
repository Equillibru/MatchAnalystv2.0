@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.tournaments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import androidx.compose.material.icons.filled.EmojiEvents
import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.EmptyState
import com.rk.betanalyst.ui.common.ErrorCard
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.Pill
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.SwitchRow
import kotlin.math.roundToInt

@Composable
fun TournamentsScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
    onCreateServer: () -> Unit = {},
    onJoinServer: () -> Unit = {},
    onOpenBuilder: () -> Unit = {},
    onEditServer: (String) -> Unit = {},
) {
    val vm: TournamentsViewModel = viewModel(factory = AppVmFactory(container) { TournamentsViewModel(it) })
    val ui by vm.state.collectAsStateWithLifecycle()

    // Balances depend on bets: refresh each time the screen is shown.
    LaunchedEffect(Unit) { vm.refresh() }

    var editing by remember { mutableStateOf<Tournament?>(null) }
    var creating by remember { mutableStateOf(false) }

    val c = com.rk.betanalyst.ui.redesign.rd()
    val home = ui.rows.firstOrNull { it.tournament.id == ui.activeId } ?: ui.rows.firstOrNull()
    val serverCount = com.rk.betanalyst.v2.BetFlow.state.collectAsState().value.tournaments.size
    Column(modifier.fillMaxSize().background(c.bg)) {
    com.rk.betanalyst.ui.redesign.ScreenHeader(
        // Always the tournaments with friends: an old tournament kept on this phone was shown here as if it were the one in use,
        // but bets from the bet slip can only go into tournaments with friends (owner report, 6 Dec: "I can't select 10K").
        title = "Tournaments",
        subtitle = com.rk.betanalyst.v2.TournamentManage.headerSubtitle(serverCount),
    )
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            ui.rows.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                com.rk.betanalyst.ui.redesign.ServerTournamentsSection(onCreateServer, onJoinServer, onOpenBuilder, onEditServer)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "server") { com.rk.betanalyst.ui.redesign.ServerTournamentsSection(onCreateServer, onJoinServer, onOpenBuilder, onEditServer) }
                ui.error?.let { msg -> item { ErrorCard(msg, "Dismiss") { vm.clearError() } } }
                item(key = "local-note") {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Old tournaments on this phone", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            LOCAL_NOTE, color = c.muted, fontSize = 14.sp,
                        )
                    }
                }
                home?.let { h ->
                    item(key = "home") {
                        com.rk.betanalyst.ui.redesign.TournamentHome(h.tournament, h.balance) { editing = h.tournament }
                    }
                    // One tournament on the phone: the home block above already shows it. The list is for two or more.
                    if (ui.rows.size > 1) item(key = "all-head") { SectionHeader("All tournaments") }
                }
                items(if (ui.rows.size > 1) ui.rows else emptyList(), key = { it.tournament.id }) { row ->
                    TournamentCard(
                        row = row,
                        isActive = row.tournament.id == ui.activeId,
                        onSelect = { vm.setActive(row.tournament.id) },
                        onEdit = { editing = row.tournament },
                    )
                }
            }
        }
        // No more "New on this phone": a tournament kept only on the phone cannot take bets from the bet slip, which confused
        // the owner (6 Dec). New tournaments are made with "Create a tournament" (with friends, on the server).
    }
    }

    if (creating) {
        TournamentEditorDialog(
            initial = null,
            onDismiss = { creating = false },
            onSave = { vm.save(it); creating = false },
            onDelete = null,
        )
    }
    editing?.let { t ->
        TournamentEditorDialog(
            initial = t,
            onDismiss = { editing = null },
            onSave = { vm.save(it); editing = null },
            onDelete = { vm.delete(t.id); editing = null },
        )
    }
}

@Composable
private fun TournamentCard(row: TournamentRow, isActive: Boolean, onSelect: () -> Unit, onEdit: () -> Unit) {
    val t = row.tournament
    val cs = MaterialTheme.colorScheme
    val progress = if (t.goalBalance > 0) (row.balance / t.goalBalance).coerceIn(0.0, 1.0) else 0.0
    Card(
        onClick = onSelect,
        colors = if (isActive) CardDefaults.cardColors(containerColor = cs.secondaryContainer) else CardDefaults.cardColors(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        var open by androidx.compose.runtime.saveable.rememberSaveable(t.id) { mutableStateOf(false) }
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (isActive) Pill("Active", cs.primary, cs.onPrimary)
            }
            Text(
                Fmt.money(row.balance),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            androidx.compose.material3.TextButton(onClick = { open = !open }) { Text(if (open) "Hide details" else "Details") }
            if (open) {
                Text(
                    "Goal ${Fmt.money(t.goalBalance)} · started ${Fmt.money(t.startBalance)} · ${(progress * 100).roundToInt()}% to goal",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text(rulesSummary(t.rules), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isActive) OutlinedButton(onClick = onSelect) { Text("Make active") }
                    OutlinedButton(onClick = onEdit) { Text("Edit") }
                }
            }
        }
    }
}

private fun rulesSummary(r: TournamentRules): String {
    val max = r.maxSingleOdds?.let { "–${Fmt.odds(it)}" } ?: "+"
    val stake = "stake ≥${(r.minStakeFraction * 100).roundToInt()}% until ${Fmt.money(r.stakeThreshold)}"
    val dc = if (r.preferDoubleChance) " · prefer 1X/X2" else ""
    return "Odds ${Fmt.odds(r.minSingleOdds)}$max · $stake$dc · ${r.allowedCompetitions.size} comps"
}

@Composable
private fun TournamentEditorDialog(
    initial: Tournament?,
    onDismiss: () -> Unit,
    onSave: (Tournament) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val rules = initial?.rules ?: TournamentRules()
    var name by rememberSaveable { mutableStateOf(initial?.name ?: "") }
    var start by rememberSaveable { mutableStateOf(if (initial != null) Fmt.plain(initial.startBalance) else "0") }
    var goal by rememberSaveable { mutableStateOf(if (initial != null) Fmt.plain(initial.goalBalance) else "1000") }
    var minOdds by rememberSaveable { mutableStateOf(Fmt.plain(rules.minSingleOdds)) }
    var maxOdds by rememberSaveable { mutableStateOf(Fmt.plain(rules.maxSingleOdds)) }
    var stakePct by rememberSaveable { mutableStateOf(Fmt.plain(rules.minStakeFraction * 100)) }
    var threshold by rememberSaveable { mutableStateOf(Fmt.plain(rules.stakeThreshold)) }
    var abovePct by rememberSaveable { mutableStateOf(Fmt.plain(rules.stakeFractionAbove?.let { it * 100 })) }
    var preferDc by rememberSaveable { mutableStateOf(rules.preferDoubleChance) }
    var oneBet by rememberSaveable { mutableStateOf(rules.oneBetAtATime) }
    var selected by remember { mutableStateOf(rules.allowedCompetitions.toSet()) }
    var custom by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val chipOptions = remember(selected) { (DEFAULT_COMPETITIONS + selected.filter { it !in DEFAULT_COMPETITIONS }).distinct() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New tournament" else "Edit tournament") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(start, { start = it }, "Start €", Modifier.weight(1f))
                    NumberField(goal, { goal = it }, "Goal €", Modifier.weight(1f))
                }
                SectionHeader("Rules")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(minOdds, { minOdds = it }, "Min odds", Modifier.weight(1f))
                    NumberField(maxOdds, { maxOdds = it }, "Max odds", Modifier.weight(1f), supportingText = "Blank = none")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(stakePct, { stakePct = it }, "Min stake %", Modifier.weight(1f))
                    NumberField(threshold, { threshold = it }, "Until €", Modifier.weight(1f))
                }
                NumberField(
                    abovePct, { abovePct = it }, "Stake % above threshold",
                    Modifier.fillMaxWidth(), supportingText = "Blank = decide each time",
                )
                SwitchRow("Prefer double chance (1X/X2)", preferDc, { preferDc = it })
                SwitchRow("One bet at a time", oneBet, { oneBet = it })
                SectionHeader("Competitions")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    chipOptions.forEach { c ->
                        val on = c in selected
                        FilterChip(
                            selected = on,
                            onClick = { selected = if (on) selected - c else selected + c },
                            label = { Text(c.removePrefix("UEFA ")) },
                        )
                    }
                }
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it },
                    label = { Text("Other competitions (comma separated)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete tournament", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val s = Fmt.parseNum(start)
                val g = Fmt.parseNum(goal)
                val mo = Fmt.parseNum(minOdds)
                val mx = if (maxOdds.isBlank()) null else Fmt.parseNum(maxOdds)
                val sp = Fmt.parseNum(stakePct)
                val th = Fmt.parseNum(threshold)
                val ap = if (abovePct.isBlank()) null else Fmt.parseNum(abovePct)
                val extra = custom.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val comps = (selected + extra).toList()
                error = when {
                    name.isBlank() -> "Enter a name."
                    s == null || s < 0 -> "Start balance must be 0 or more."
                    g == null || g <= 0 -> "Goal must be above 0."
                    mo == null || mo < 1.01 -> "Min odds must be at least 1.01."
                    maxOdds.isNotBlank() && (mx == null || mx <= (mo ?: 0.0)) -> "Max odds must be above min odds."
                    sp == null || sp <= 0 || sp > 100 -> "Min stake % must be 1–100."
                    th == null || th < 0 -> "Threshold must be 0 or more."
                    abovePct.isNotBlank() && (ap == null || ap <= 0 || ap > 100) -> "Stake % above threshold must be 1–100."
                    comps.isEmpty() -> "Pick at least one competition."
                    else -> null
                }
                if (error == null && s != null && g != null && mo != null && sp != null && th != null) {
                    onSave(
                        Tournament(
                            id = initial?.id ?: 0L,
                            name = name.trim(),
                            startBalance = s,
                            goalBalance = g,
                            createdAt = initial?.createdAt ?: System.currentTimeMillis(),
                            active = initial?.active ?: true,
                            rules = rules.copy(
                                minSingleOdds = mo,
                                maxSingleOdds = mx,
                                minStakeFraction = sp / 100.0,
                                stakeThreshold = th,
                                stakeFractionAbove = ap?.let { it / 100.0 },
                                allowedCompetitions = comps,
                                preferDoubleChance = preferDc,
                                oneBetAtATime = oneBet,
                            ),
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${initial?.name ?: ""}\"?") },
            text = { Text("Its bets and history may be removed too. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Shown above tournaments made before tournaments with friends existed. */
private const val LOCAL_NOTE = "These were made in an earlier version and are kept only on this phone. Bets from the bet slip go " +
    "into tournaments with friends, so these cannot be picked there. To play one again, use Create a tournament above " +
    "(you can be its only member)."
