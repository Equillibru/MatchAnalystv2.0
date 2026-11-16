@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.tracker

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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.ui.theme.LocalBetColors
import androidx.compose.material.icons.filled.EmojiEvents
import com.rk.betanalyst.core.Bet
import com.rk.betanalyst.core.BetLeg
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.Bullets
import com.rk.betanalyst.ui.common.EmptyState
import com.rk.betanalyst.ui.common.ErrorCard
import androidx.compose.foundation.layout.heightIn
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.Speak
import com.rk.betanalyst.ui.common.speak
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.Stat
import com.rk.betanalyst.ui.common.StatusPill
import kotlin.math.roundToInt

@Composable
fun TrackerScreen(container: AppContainer, onGoTournaments: () -> Unit, modifier: Modifier = Modifier) {
    val vm: TrackerViewModel = viewModel(factory = AppVmFactory(container) { TrackerViewModel(it) })
    val ui by vm.state.collectAsStateWithLifecycle()

    var editing by remember { mutableStateOf<Bet?>(null) }
    var creating by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Bet?>(null) }
    var deleting by remember { mutableStateOf<Bet?>(null) }

    Box(modifier.fillMaxSize()) {
        val t = ui.tournament
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            t == null -> Column(Modifier.align(Alignment.Center)) {
                EmptyState("No active tournament", "Pick or create one to track bets.", "Tournaments", onGoTournaments, Icons.Filled.EmojiEvents)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                ui.error?.let { msg -> item { ErrorCard(msg, "Dismiss") { vm.clearError() } } }
                item(key = "undo") {
                    val label = ui.undoLabel
                    val undoBet = ui.undoBet
                    AnimatedVisibility(
                        visible = label != null && undoBet != null,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        UndoBanner(
                            text = "${label ?: ""}: ${undoBet?.description ?: ""}",
                            onUndo = { vm.undoQuickSettle() },
                            onClose = { vm.clearUndo() },
                        )
                    }
                }
                item { SummaryCard(ui) }
                item { LessonsCard(ui.lessons, ui.lessonsLoading) { vm.refreshLessons() } }
                item { SectionHeader("Bets (${ui.bets.size})") }
                if (ui.bets.isEmpty()) {
                    item {
                        Text(
                            "No bets yet. Place one from Suggestions or add it here.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(ui.bets, key = { it.id }) { b ->
                    BetCard(
                        bet = b,
                        onEdit = { editing = b },
                        onSettle = { settling = b },
                        onDelete = { deleting = b },
                        onQuick = { status -> vm.quickSettle(b, status) },
                    )
                }
            }
        }
        if (t != null) {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add bet") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }

    val tid = ui.tournament?.id
    if (creating && tid != null) {
        BetEditorDialog(
            initial = null,
            tournamentId = tid,
            onDismiss = { creating = false },
            onSave = { vm.saveBet(it); creating = false },
        )
    }
    editing?.let { b ->
        BetEditorDialog(
            initial = b,
            tournamentId = b.tournamentId,
            onDismiss = { editing = null },
            onSave = { vm.saveBet(it); editing = null },
        )
    }
    settling?.let { b ->
        SettleDialog(
            bet = b,
            onDismiss = { settling = null },
            onSettle = { status, payout, balAfter ->
                vm.settle(b, status, payout, balAfter)
                settling = null
                vm.refreshLessons()
            },
        )
    }
    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete bet?") },
            text = { Text(b.description) },
            confirmButton = {
                TextButton(onClick = { vm.deleteBet(b.id); deleting = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SummaryCard(ui: TrackerUi) {
    val t = ui.tournament ?: return
    val cs = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Balance", style = MaterialTheme.typography.labelLarge)
            Text(Fmt.money(ui.balance), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            val progress = if (t.goalBalance > 0) (ui.balance / t.goalBalance).coerceIn(0.0, 1.0) else 0.0
            LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
            Text(
                "${(progress * 100).roundToInt()}% of ${Fmt.money(t.goalBalance)} goal",
                style = MaterialTheme.typography.labelMedium,
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat("${ui.wins}–${ui.losses}", "W–L")
                Stat(Fmt.pct(ui.hitRate), "hit rate")
                Stat(Fmt.pct(ui.avgPredicted), "predicted")
            }
            val hr = ui.hitRate
            val ap = ui.avgPredicted
            if (hr != null && ap != null && ui.wins + ui.losses >= 5) {
                val gap = hr - ap
                val msg = when {
                    gap < -0.05 -> "Hitting less than predicted: be stricter."
                    gap > 0.05 -> "Hitting more than predicted."
                    else -> "Hit rate matches predictions."
                }
                Text(msg, style = MaterialTheme.typography.bodySmall)
            }
            if (ui.series.size >= 2) {
                Spacer(Modifier.height(4.dp))
                BalanceChart(ui.series, t.goalBalance)
            }
        }
    }
}

@Composable
private fun LessonsCard(lessons: List<String>, loading: Boolean, onRefresh: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Lessons (60 days)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh lessons")
                }
            }
            when {
                loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                lessons.isEmpty() -> Text(
                    "Lessons appear after bets settle.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> GroupedLessons(lessons)
            }
        }
    }
}

@Composable
private fun BetCard(
    bet: Bet,
    onEdit: () -> Unit,
    onSettle: () -> Unit,
    onDelete: () -> Unit,
    onQuick: (BetStatus) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.speak(
                    Speak.join(
                        bet.description, "status ${bet.status.name.lowercase().replace('_', ' ')}",
                        "stake ${Fmt.money(bet.stake)}", Speak.odds(bet.odds),
                    ),
                ),
            ) {
                Text(
                    bet.description,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 3,
                )
                Spacer(Modifier.width(8.dp))
                StatusPill(bet.status)
            }
            Text(
                "${Fmt.dateTime(bet.placedAt)} · ${bet.legs.size} leg${if (bet.legs.size == 1) "" else "s"}",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            Text(
                "Stake ${Fmt.money(bet.stake)} @ ${Fmt.odds(bet.odds)}" +
                    (bet.modelProbability?.let { " · ${Fmt.pct(it)}" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (bet.status != BetStatus.PENDING) {
                val net = BetMath.net(bet)
                Text(
                    "Return ${Fmt.money(bet.returnAmount)} (${Fmt.signedMoney(net)})" +
                        (bet.balanceAfter?.let { " · balance ${Fmt.money(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (net < 0) LocalBetColors.current.loss else LocalBetColors.current.win,
                )
            }
            if (bet.note.isNotBlank()) {
                Text(bet.note, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (bet.status == BetStatus.PENDING) {
                    // Quick settle: Won pays stake × odds (same as the dialog's default), Lost returns 0.
                    val bc = LocalBetColors.current
                    FilledTonalButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { onQuick(BetStatus.WON) },
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = bc.high, contentColor = bc.onHigh),
                    ) { Text("Won") }
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { onQuick(BetStatus.LOST) },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) { Text("Lost") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onSettle, modifier = Modifier.heightIn(min = 48.dp)) { Text("More…") }
                } else {
                    TextButton(onClick = onSettle, modifier = Modifier.heightIn(min = 48.dp)) { Text("Change result") }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "Edit") }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
            }
        }
    }
}

@Composable
private fun UndoBanner(text: String, onUndo: () -> Unit, onClose: () -> Unit) {
    // Auto-hide after a few seconds; Undo restores the bet exactly as it was.
    LaunchedEffect(text) {
        delay(8_000)
        onClose()
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.inverseSurface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUndo) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}

// ---------- Settle ----------

private val SETTLE_OPTIONS = listOf(
    BetStatus.WON to "Won",
    BetStatus.LOST to "Lost",
    BetStatus.VOID to "Void",
    BetStatus.CASHED_OUT to "Cashed out",
    BetStatus.PENDING to "Pending",
)

@Composable
private fun SettleDialog(
    bet: Bet,
    onDismiss: () -> Unit,
    onSettle: (BetStatus, Double?, Double?) -> Unit,
) {
    var status by rememberSaveable {
        mutableStateOf(if (bet.status == BetStatus.PENDING) BetStatus.WON else bet.status)
    }
    var payout by rememberSaveable { mutableStateOf(Fmt.plain(bet.returnAmount ?: (bet.stake * bet.odds))) }
    var balanceAfter by rememberSaveable { mutableStateOf(Fmt.plain(bet.balanceAfter)) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settle bet") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(bet.description, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Stake ${Fmt.money(bet.stake)} @ ${Fmt.odds(bet.odds)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SETTLE_OPTIONS.forEach { (s, label) ->
                        FilterChip(
                            selected = status == s,
                            onClick = {
                                status = s
                                if (s == BetStatus.WON) payout = Fmt.plain(bet.stake * bet.odds)
                            },
                            label = { Text(label) },
                        )
                    }
                }
                when (status) {
                    BetStatus.WON -> NumberField(payout, { payout = it }, "Payout incl. stake \$", Modifier.fillMaxWidth())
                    BetStatus.CASHED_OUT -> NumberField(payout, { payout = it }, "Cash-out amount \$", Modifier.fillMaxWidth())
                    BetStatus.LOST -> Text("Return \$0.00", style = MaterialTheme.typography.bodyMedium)
                    BetStatus.VOID -> Text("Stake returned: ${Fmt.money(bet.stake)}", style = MaterialTheme.typography.bodyMedium)
                    BetStatus.PENDING -> Text("Back to pending.", style = MaterialTheme.typography.bodyMedium)
                }
                if (status != BetStatus.PENDING) {
                    NumberField(
                        balanceAfter, { balanceAfter = it }, "Balance after (optional) \$",
                        Modifier.fillMaxWidth(), supportingText = "Use the tournament's real balance if it differs",
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val needsAmount = status == BetStatus.WON || status == BetStatus.CASHED_OUT
                val p = if (needsAmount) Fmt.parseNum(payout) else null
                val ba = if (balanceAfter.isBlank() || status == BetStatus.PENDING) null else Fmt.parseNum(balanceAfter)
                if (needsAmount && (p == null || p < 0)) {
                    error = "Enter a valid amount."
                } else if (balanceAfter.isNotBlank() && status != BetStatus.PENDING && ba == null) {
                    error = "Balance after is not a number."
                } else {
                    onSettle(status, p, ba)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------- Add / edit bet ----------

private class LegDraft(
    match: String,
    pick: String,
    odds: String,
    market: Market,
    val original: BetLeg?,
) {
    var match by mutableStateOf(match)
    var pick by mutableStateOf(pick)
    var odds by mutableStateOf(odds)
    var market by mutableStateOf(market)
}

@Composable
private fun BetEditorDialog(
    initial: Bet?,
    tournamentId: Long,
    onDismiss: () -> Unit,
    onSave: (Bet) -> Unit,
) {
    var description by rememberSaveable { mutableStateOf(initial?.description ?: "") }
    var odds by rememberSaveable { mutableStateOf(if (initial != null) Fmt.odds(initial.odds) else "") }
    var stake by rememberSaveable { mutableStateOf(Fmt.plain(initial?.stake)) }
    var prob by rememberSaveable {
        mutableStateOf(initial?.modelProbability?.let { (it * 100).roundToInt().toString() } ?: "")
    }
    var note by rememberSaveable { mutableStateOf(initial?.note ?: "") }
    val legs = remember {
        mutableStateListOf<LegDraft>().apply {
            initial?.legs?.forEach { l ->
                add(LegDraft(l.matchLabel, l.selection, Fmt.plain(l.odds), l.market, l))
            }
        }
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add bet" else "Edit bet") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    placeholder = { Text("e.g. Georgia v Hungary — X2") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(odds, { odds = it }, "Odds", Modifier.weight(1f))
                    NumberField(stake, { stake = it }, "Stake \$", Modifier.weight(1f))
                }
                NumberField(prob, { prob = it }, "Predicted chance % (optional)", Modifier.fillMaxWidth(), decimal = false)
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                SectionHeader("Legs (optional)")
                legs.forEachIndexed { index, leg ->
                    LegEditor(leg, onRemove = { legs.removeAt(index) })
                    HorizontalDivider()
                }
                OutlinedButton(onClick = { legs.add(LegDraft("", "", "", Market.DOUBLE_CHANCE, null)) }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Add leg")
                }
                if (odds.isBlank() && legs.isNotEmpty()) {
                    Text(
                        "Leave odds blank to multiply leg odds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = System.currentTimeMillis()
                val placedAt = initial?.placedAt ?: now
                val builtLegs = legs.filter { it.match.isNotBlank() || it.pick.isNotBlank() }.mapIndexed { i, d ->
                    val legOdds = Fmt.parseNum(d.odds)
                    val o = d.original
                    if (o != null) {
                        o.copy(matchLabel = d.match.trim(), selection = d.pick.trim(), odds = legOdds, market = d.market)
                    } else {
                        BetLeg(
                            fixtureId = "manual:$placedAt:$i",
                            matchLabel = d.match.trim(),
                            kickoff = placedAt,
                            market = d.market,
                            selection = d.pick.trim(),
                            odds = legOdds,
                            probability = null,
                        )
                    }
                }
                val legProduct = if (builtLegs.isNotEmpty() && builtLegs.all { it.odds != null }) {
                    builtLegs.fold(1.0) { acc, l -> acc * (l.odds ?: 1.0) }
                } else {
                    null
                }
                val o = if (odds.isBlank()) legProduct else Fmt.parseNum(odds)
                val s = Fmt.parseNum(stake)
                val p = if (prob.isBlank()) null else Fmt.parseNum(prob)
                val desc = description.trim().ifEmpty {
                    builtLegs.joinToString("; ") { "${it.matchLabel} ${it.selection}".trim() }
                }
                if (desc.isBlank()) {
                    error = "Enter a description or a leg."
                } else if (o == null || o < 1.0) {
                    error = "Odds must be 1.00 or more."
                } else if (s == null || s < 0.0) {
                    error = "Stake must be 0 or more."
                } else if (prob.isNotBlank() && (p == null || p < 0 || p > 100)) {
                    error = "Chance must be 0–100."
                } else {
                    val base = initial ?: Bet(
                        tournamentId = tournamentId,
                        placedAt = now,
                        description = desc,
                        legs = emptyList(),
                        odds = o,
                        modelProbability = null,
                        stake = s,
                    )
                    onSave(
                        base.copy(
                            description = desc,
                            legs = builtLegs,
                            odds = o,
                            stake = s,
                            modelProbability = p?.let { it / 100.0 },
                            note = note.trim(),
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LegEditor(leg: LegDraft, onRemove: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = leg.match,
                onValueChange = { leg.match = it },
                label = { Text("Match") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = "Remove leg") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = leg.pick,
                onValueChange = { leg.pick = it },
                label = { Text("Pick") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            NumberField(leg.odds, { leg.odds = it }, "Odds", Modifier.width(96.dp))
        }
        Box {
            TextButton(onClick = { menuOpen = true }) {
                Text("Market: ${Fmt.market(leg.market)}")
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                Market.entries.forEach { m ->
                    DropdownMenuItem(
                        text = { Text(Fmt.market(m)) },
                        onClick = {
                            leg.market = m
                            menuOpen = false
                        },
                    )
                }
            }
        }
    }
}

/** Known lesson prefixes ("Prefix: text") -> group header. Lines without a known prefix go under "General". */
private val LESSON_GROUPS = linkedMapOf(
    "ai" to "AI adjustments",
    "ai adjustments" to "AI adjustments",
    "ai adjustment" to "AI adjustments",
    "ai research" to "AI adjustments",
    "news" to "AI adjustments",
    "research" to "AI adjustments",
    "calibration" to "Calibration",
    "markets" to "Markets",
    "market" to "Markets",
    "draws" to "Draws",
    "flags" to "Flags",
    "weights" to "Model weights",
    "model" to "Model weights",
    "model vs market" to "Model weights",
    "staking" to "Staking",
    "builders" to "Builders",
    "builder" to "Builders",
)

private val MARKET_LINE = Regex("""^[^:]{1,30}: won \d+ of \d+""")

internal fun groupLessons(lessons: List<String>): List<Pair<String, List<String>>> {
    val groups = LinkedHashMap<String, MutableList<String>>()
    for (line in lessons) {
        val idx = line.indexOf(':')
        val prefix = if (idx in 1..30) line.substring(0, idx).trim().lowercase() else null
        val header = prefix?.let { LESSON_GROUPS[it] }
        when {
            header != null -> groups.getOrPut(header) { mutableListOf() }.add(line.substring(idx + 1).trim())
            MARKET_LINE.containsMatchIn(line) -> groups.getOrPut("Markets") { mutableListOf() }.add(line)
            else -> groups.getOrPut("General") { mutableListOf() }.add(line)
        }
    }
    val general = groups.remove("General")
    val out = mutableListOf<Pair<String, List<String>>>()
    if (general != null) out.add("General" to general)
    groups.forEach { (k, v) -> out.add(k to v) }
    return out
}

@Composable
private fun GroupedLessons(lessons: List<String>) {
    val groups = groupLessons(lessons)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        groups.forEach { (header, lines) ->
            if (groups.size > 1) {
                Text(
                    header,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (header == "AI adjustments") LocalBetColors.current.accent else MaterialTheme.colorScheme.primary,
                )
            }
            Bullets(lines)
        }
    }
}
