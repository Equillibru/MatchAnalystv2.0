@file:OptIn(ExperimentalMaterial3Api::class)

package com.rk.betanalyst.ui.suggestions

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import com.rk.betanalyst.ui.common.BreakEvenLine
import com.rk.betanalyst.ui.common.ValuePill
import com.rk.betanalyst.ui.common.builderValue
import com.rk.betanalyst.ui.common.expectedValue
import com.rk.betanalyst.ui.slip.AddToSlipButton
import com.rk.betanalyst.ui.slip.BetSlipStore
import com.rk.betanalyst.ui.slip.slipItemForBuilder
import com.rk.betanalyst.ui.slip.slipItemForSingle
import com.rk.betanalyst.ui.slip.slipKeyBuilder
import com.rk.betanalyst.ui.slip.slipKeySingle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.PartHeader
import com.rk.betanalyst.ui.common.ProbChip
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.theme.LocalBetColors
import androidx.compose.ui.graphics.Color
import com.rk.betanalyst.ui.common.Bullets
import com.rk.betanalyst.ui.common.EdgePill
import com.rk.betanalyst.ui.common.ErrorCard
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.KeyValue
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.Stat
import com.rk.betanalyst.ui.common.TierPill

@Composable
fun SuggestionDetailScreen(
    container: AppContainer,
    suggestionId: Long,
    modifier: Modifier = Modifier,
    onOpenMatch: (String) -> Unit = {},
) {
    val vm: SuggestionDetailViewModel = viewModel(
        key = "suggestion-$suggestionId",
        factory = AppVmFactory(container) { SuggestionDetailViewModel(it, suggestionId) },
    )
    val ui by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var draft by remember { mutableStateOf<TrackDraft?>(null) }
    var multiStake by rememberSaveable { mutableStateOf("5") }
    val slip by BetSlipStore.items.collectAsStateWithLifecycle()
    val slipKeys = slip.map { it.key }.toSet()

    Box(modifier.fillMaxSize()) {
        val set = ui.set
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            set == null -> Column(Modifier.padding(16.dp)) { ErrorCard(ui.error ?: "Suggestion not found.") }
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item { Header(set, ui.tournamentName, ui.balance) }
                val nothing = set.single == null && set.sameGameBuilder == null && set.multiBuilders.isEmpty()
                if (nothing) {
                    item {
                        AppCard(container = LocalBetColors.current.mid) {
                            Text(
                                "No picks this time",
                                style = MaterialTheme.typography.titleMedium,
                                color = LocalBetColors.current.onMid,
                            )
                            Text(
                                set.notes.firstOrNull() ?: "No match passed the rules. See notes below.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = LocalBetColors.current.onMid,
                            )
                        }
                    }
                }
                item {
                    SinglePart(
                        set = set,
                        slipKeys = slipKeys,
                        onSlip = { sel, kind -> BetSlipStore.toggle(slipItemForSingle(set, sel, kind)) },
                        onTrack = { sel -> draft = draftForSingle(set, sel) },
                        onOpenMatch = onOpenMatch,
                    )
                }
                item {
                    SameGamePart(
                        set = set,
                        slipKeys = slipKeys,
                        onSlip = { b -> BetSlipStore.toggle(slipItemForBuilder(set, b, set.stakeSuggestion)) },
                        onTrack = { b -> draft = draftForBuilder(set, b, set.stakeSuggestion) },
                        onOpenMatch = onOpenMatch,
                    )
                }
                item {
                    MultiPart(
                        set = set,
                        stakeText = multiStake,
                        onStakeChange = { multiStake = it },
                        slipKeys = slipKeys,
                        onSlip = { b -> BetSlipStore.toggle(slipItemForBuilder(set, b, Fmt.parseNum(multiStake) ?: 5.0)) },
                        onTrack = { b -> draft = draftForBuilder(set, b, Fmt.parseNum(multiStake) ?: 5.0) },
                        onOpenMatch = onOpenMatch,
                    )
                }
                if (set.notes.isNotEmpty()) {
                    item {
                        PartCard("Notes") { NotesBlock(set.notes) }
                    }
                }
                set.aiReview?.takeIf { it.isNotBlank() }?.let { review ->
                    item {
                        PartCard("Claude review") { Text(review, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                item {
                    Text(
                        "Estimates only, not guarantees. Virtual-money tournament.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    draft?.let { d ->
        TrackDialog(
            draft = d,
            onDismiss = { draft = null },
            onConfirm = { desc, odds, stake ->
                vm.track(d, desc, odds, stake) { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
                draft = null
            },
        )
    }
}

@Composable
private fun Header(set: SuggestionSet, tournamentName: String?, balance: Double?) {
    Column {
        Text(
            listOfNotNull(tournamentName, Fmt.dateTime(set.createdAt)).joinToString(" · "),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Suggested stake ${Fmt.money(set.stakeSuggestion)}" + (balance?.let { " of ${Fmt.money(it)}" } ?: ""),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PartCard(title: String, number: Int? = null, subtitle: String? = null, content: @Composable () -> Unit) {
    AppCard {
        if (number != null) PartHeader(number, title, subtitle) else SectionHeader(title)
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** One-tap "Add to slip" (primary) plus "Track now…" (the original dialog, for editing the description). */
@Composable
private fun SlipActions(inSlip: Boolean, onSlip: () -> Unit, onTrack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        AddToSlipButton(inSlip = inSlip, onClick = onSlip)
        TextButton(onClick = onTrack) { Text("Track now…") }
    }
}

@Composable
private fun MatchLink(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
        Text("Match details and reasoning")
        Spacer(Modifier.width(4.dp))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun probColor(p: Double?): Color {
    val bc = LocalBetColors.current
    return when {
        p == null -> MaterialTheme.colorScheme.onSurface
        p >= 0.70 -> bc.win
        p >= 0.55 -> bc.accent
        else -> MaterialTheme.colorScheme.onSurface
    }
}

private fun priceText(sel: Selection): String =
    sel.odds?.let { Fmt.odds(it) } ?: "fair ${Fmt.odds(sel.fairOdds)}"

// ---------- Part 1 ----------

@Composable
private fun SinglePart(
    set: SuggestionSet,
    slipKeys: Set<String>,
    onSlip: (Selection, String) -> Unit,
    onTrack: (Selection) -> Unit,
    onOpenMatch: (String) -> Unit,
) {
    PartCard("Single outcome", 1, "1 / 2 / 1X / X2 — one match") {
        val sel = set.single
        if (sel == null) {
            Text("No single passed the rules this time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val ev = expectedValue(sel.modelProbability, sel.odds)
            val weak = isWeakPick(sel)
            Text(sel.matchLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(sel.competition ?: set.competitions[sel.fixtureId], Fmt.dateTime(sel.kickoff)).joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Stat(
                    sel.pick, "pick", Modifier.weight(1f),
                    valueColor = if (weak) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                )
                Stat(priceText(sel), if (sel.odds != null) "odds" else "no price", Modifier.weight(1f))
                Stat(
                    Fmt.pct(sel.modelProbability), "model chance", Modifier.weight(1f),
                    valueColor = if (weak) MaterialTheme.colorScheme.onSurface else probColor(sel.modelProbability),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Fair ${Fmt.odds(sel.fairOdds)}" +
                        (sel.marketProbability?.let { " · market ${Fmt.pct(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ValuePill(ev)
                Spacer(Modifier.width(6.dp))
                EdgePill(sel.edge)
            }
            BreakEvenLine(sel.modelProbability, sel.odds)
            if (weak) {
                Text(
                    if ("BELOW_BREAK_EVEN" in flagsOf(sel)) "No single reached break-even; this is the best of the weak options."
                    else "Below break-even: weak pick.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalBetColors.current.loss,
                )
            }
            ReasonsBlock(sel)
            sel.reasons.firstOrNull { !isNewsLine(it) }?.let { ExplainLine(it, "+", LocalBetColors.current.win) }
            sel.risks.firstOrNull()?.let { ExplainLine(it, "–", LocalBetColors.current.loss) }
            WhyThisPick(sel)
            KeyValue("Suggested stake", Fmt.money(set.stakeSuggestion), strong = true)
            MatchLink { onOpenMatch(sel.fixtureId) }
            SlipActions(slipKeySingle(set, sel) in slipKeys, { onSlip(sel, "Single") }, { onTrack(sel) })
        }
        if (set.singleAlternatives.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Text("Alternatives", style = MaterialTheme.typography.labelLarge)
            set.singleAlternatives.forEach { alt ->
                val altEv = expectedValue(alt.modelProbability, alt.odds)
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenMatch(alt.fixtureId) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(alt.matchLabel, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${alt.pick} · ${Fmt.dateTime(alt.kickoff)}" + (altEv?.let { " · ${Fmt.signedPct(it)} value" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(priceText(alt), style = MaterialTheme.typography.titleMedium)
                        ProbChip(alt.modelProbability)
                    }
                    Spacer(Modifier.width(6.dp))
                    AddToSlipButton(
                        inSlip = slipKeySingle(set, alt) in slipKeys,
                        onClick = { onSlip(alt, "Single (alternative)") },
                        compact = true,
                    )
                }
                ReasonsBlock(alt)
                WhyThisPick(alt, "Why")
            }
        }
    }
}

// ---------- Part 2 ----------

@Composable
private fun LegTable(legs: List<Selection>, showMatch: Boolean, onOpenMatch: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth()) {
        Text("Leg", style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
        Text("Chance", style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.width(60.dp), textAlign = TextAlign.End)
        Text("Price", style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.width(76.dp), textAlign = TextAlign.End)
    }
    HorizontalDivider()
    legs.forEach { leg ->
        Row(
            Modifier.fillMaxWidth().clickable { onOpenMatch(leg.fixtureId) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(leg.pick, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (showMatch) "${leg.matchLabel} · ${Fmt.market(leg.market)}" else Fmt.market(leg.market),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            Box(Modifier.width(60.dp), contentAlignment = Alignment.CenterEnd) {
                ProbChip(leg.modelProbability)
            }
            Text(
                priceText(leg),
                style = MaterialTheme.typography.titleSmall,
                color = if (leg.odds == null) muted else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(76.dp),
                textAlign = TextAlign.End,
            )
        }
    }
    HorizontalDivider()
}

@Composable
private fun CombinedRow(b: Builder) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        Stat(Fmt.odds(b.combinedOdds), "odds", Modifier.weight(1f))
        Stat(Fmt.pct(b.combinedProbability), "model chance", Modifier.weight(1f), valueColor = probColor(b.combinedProbability))
        Stat(Fmt.oneIn(b.combinedProbability), "hits", Modifier.weight(1f))
    }
    val ev = builderValue(b)
    if (ev != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ValuePill(ev)
            Spacer(Modifier.width(8.dp))
            BreakEvenLine(b.combinedProbability, b.combinedOdds)
        }
    } else if (b.legs.any { it.odds == null }) {
        Text(
            "Value unknown: some legs have no bookmaker price.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SameGamePart(
    set: SuggestionSet,
    slipKeys: Set<String>,
    onSlip: (Builder) -> Unit,
    onTrack: (Builder) -> Unit,
    onOpenMatch: (String) -> Unit,
) {
    PartCard("Same-game builder", 2, "Several markets, one match") {
        val b = set.sameGameBuilder
        if (b == null || b.legs.isEmpty()) {
            Text("No same-game builder this time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val first = b.legs.first()
            Text(first.matchLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                Fmt.dateTime(first.kickoff) + if (b.title.isNotBlank()) " · ${b.title}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LegTable(b.legs, showMatch = false, onOpenMatch = onOpenMatch)
            CombinedRow(b)
            if (b.weakestLeg.isNotBlank()) KeyValue("Weakest leg", b.weakestLeg)
            BuilderRationale(b, set.notes)
            MatchLink { onOpenMatch(first.fixtureId) }
            SlipActions(slipKeyBuilder(set, b) in slipKeys, { onSlip(b) }, { onTrack(b) })
        }
    }
}

// ---------- Part 3 ----------

@Composable
private fun MultiPart(
    set: SuggestionSet,
    stakeText: String,
    onStakeChange: (String) -> Unit,
    slipKeys: Set<String>,
    onSlip: (Builder) -> Unit,
    onTrack: (Builder) -> Unit,
    onOpenMatch: (String) -> Unit,
) {
    PartCard("Multi-match builders", 3, "Low · Medium · High risk") {
        if (set.multiBuilders.isEmpty()) {
            Text("No multi builders this time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            NumberField(stakeText, onStakeChange, "Your stake \$", Modifier.fillMaxWidth())
            val stake = Fmt.parseNum(stakeText) ?: 0.0
            set.multiBuilders.sortedBy { it.tier?.ordinal ?: -1 }.forEach { b ->
                Spacer(Modifier.height(4.dp))
                OutlinedCard(
                    colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TierPill(b.tier)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                b.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        LegTable(b.legs, showMatch = true, onOpenMatch = onOpenMatch)
                        CombinedRow(b)
                        KeyValue("Payout for ${Fmt.money(stake)}", Fmt.money(stake * b.combinedOdds), strong = true)
                        if (b.weakestLeg.isNotBlank()) KeyValue("Weakest leg", b.weakestLeg)
                        BuilderRationale(b, set.notes)
                        SlipActions(slipKeyBuilder(set, b) in slipKeys, { onSlip(b) }, { onTrack(b) })
                    }
                }
            }
        }
    }
}

// ---------- Track dialog ----------

@Composable
private fun TrackDialog(
    draft: TrackDraft,
    onDismiss: () -> Unit,
    onConfirm: (description: String, odds: Double, stake: Double) -> Unit,
) {
    var description by rememberSaveable { mutableStateOf(draft.description) }
    var odds by rememberSaveable { mutableStateOf(Fmt.odds(draft.odds)) }
    var stake by rememberSaveable { mutableStateOf(Fmt.plain(draft.defaultStake)) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Track this bet") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(odds, { odds = it }, "Odds", Modifier.weight(1f))
                    NumberField(stake, { stake = it }, "Stake \$", Modifier.weight(1f))
                }
                draft.priceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                val o = Fmt.parseNum(odds)
                val s = Fmt.parseNum(stake)
                if (o != null && s != null) {
                    Text(
                        "Returns ${Fmt.money(o * s)} if it wins · chance ${Fmt.pct(draft.probability)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val o = Fmt.parseNum(odds)
                val s = Fmt.parseNum(stake)
                if (o == null || o < 1.0) {
                    error = "Odds must be 1.00 or more."
                } else if (s == null || s < 0.0) {
                    error = "Stake must be 0 or more."
                } else {
                    onConfirm(description.trim(), o, s)
                }
            }) { Text("Track") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
