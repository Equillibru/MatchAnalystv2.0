package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.Competition
import com.rk.betanalyst.v2.ServerTournament
import com.rk.betanalyst.v2.TournamentGlance

/**
 * A tournament at a glance (UI upgrade 6 Dec): the key rules as small label/value tiles and the competitions as flagged chips,
 * shown on the card itself instead of behind "Details". The chips list loads once for all the caller's tournaments.
 */
@Composable
fun TournamentGlanceBlock(t: ServerTournament) {
    val c = rd()
    val context = LocalContext.current
    val all by TournamentGlance.chips.collectAsState()
    LaunchedEffect(Unit) { if (all.isEmpty()) TournamentGlance.load(context) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FactsGrid(TournamentGlance.facts(t))
        val chips = all[t.id]
        Text(
            if (chips == null) "Competitions" else "Competitions (${chips.size})",
            color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
        )
        when {
            chips == null -> Text("Loading the competitions…", color = c.muted, fontSize = 14.sp)
            chips.isEmpty() -> Text("No competitions listed.", color = c.muted, fontSize = 14.sp)
            else -> CompetitionChips(chips)
        }
    }
}

/** The rules as a two-column grid of small tiles; the last tile spans the row when the count is odd. */
@Composable
private fun FactsGrid(facts: List<TournamentGlance.Fact>) {
    val c = rd()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        facts.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { f ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(c.inner).padding(horizontal = 12.dp, vertical = 8.dp)
                            .semantics(mergeDescendants = true) { contentDescription = "${f.label}: ${f.value}" },
                    ) {
                        Text(f.label, color = c.muted, fontSize = 12.sp)
                        Text(f.value, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Flagged competition chips; more than [TournamentGlance.COLLAPSED_CHIPS] fold behind "+N more". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompetitionChips(chips: List<TournamentGlance.Chip>) {
    val c = rd()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val (shown, more) = TournamentGlance.visible(chips, expanded)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.forEach { ch ->
            Row(
                Modifier.clip(RoundedCornerShape(16.dp)).border(1.dp, c.line, RoundedCornerShape(16.dp)).background(c.inner)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (ch.flag.isNotEmpty()) Text(ch.flag, fontSize = 14.sp)
                Text(ch.name, color = c.text, fontSize = 13.sp, maxLines = 1)
            }
        }
        if (more > 0 || (expanded && chips.size > TournamentGlance.COLLAPSED_CHIPS)) {
            Box(
                Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).clickable { expanded = !expanded }
                    .semantics { role = Role.Button }.padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(if (expanded) "Show fewer" else "+$more more", color = c.green, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/**
 * The create-tournament competition picker: one block per group (European club cups, Domestic leagues, National teams, Other
 * competitions), each with "n of m" and Select all / Clear, and one full-width row per competition with flag, name and a check.
 */
@Composable
fun CompetitionPicker(comps: List<Competition>, selected: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val c = rd()
    val groups = TournamentGlance.grouped(comps.map { TournamentGlance.chip(it.id, it.name, it.isInternational) })
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        groups.forEach { g ->
            val allOn = g.chips.all { it.id in selected }
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card).padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.group.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                        Text("${TournamentGlance.groupCount(g.chips, selected)} chosen", color = c.muted, fontSize = 12.sp)
                    }
                    RdLink(if (allOn) "Clear" else "Select all", onClick = { onChange(TournamentGlance.setGroup(selected, g.chips, !allOn)) })
                }
                g.chips.forEach { ch -> PickerRow(ch, ch.id in selected) { onChange(if (ch.id in selected) selected - ch.id else selected + ch.id) } }
            }
        }
    }
}

@Composable
private fun PickerRow(ch: TournamentGlance.Chip, on: Boolean, onToggle: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) c.green.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { role = Role.Checkbox; stateDescription = if (on) "Chosen" else "Not chosen" }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(ch.flag.ifEmpty { "⚽" }, fontSize = 18.sp)
        Text(ch.name, color = c.text, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(if (on) c.green else Color.Transparent)
                .border(2.dp, if (on) c.green else c.muted, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) { if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = c.onGreen, modifier = Modifier.size(18.dp)) }
    }
}

/** Won / Lost / Open as a labelled pill: colour plus the word, never colour alone. */
@Composable
fun StatusPill(text: String) {
    val c = rd()
    val (bg, fg) = when (text.lowercase()) {
        "won" -> c.green to c.onGreen
        "lost" -> c.line to c.text
        "void", "cancelled" -> c.inner to c.muted
        else -> c.blue.copy(alpha = 0.18f) to c.text
    }
    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
