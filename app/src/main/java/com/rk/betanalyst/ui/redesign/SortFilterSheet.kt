package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.CompetitionFilter
import com.rk.betanalyst.v2.FoldText
import com.rk.betanalyst.v2.GroupText
import com.rk.betanalyst.v2.MatchFilter
import com.rk.betanalyst.v2.MatchSort
import com.rk.betanalyst.v2.MatchSortLogic
import com.rk.betanalyst.v2.MinPercent
import com.rk.betanalyst.v2.SortMarket
import com.rk.betanalyst.v2.SortOrder
import com.rk.betanalyst.v2.SortSource

/**
 * The Sort sheet (docs/v2/mobile/SORTING.md): HOW to arrange the matches. Header "Ranking by: My model" with a one-tap switch,
 * "Rank by" (Kickoff time or one outcome), and the order (Highest first / Lowest first). Every tap applies at once and is saved on
 * this phone; the main button shows how many matches are left and closes the sheet. [count] uses the list already loaded: no network.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SortSheet(sort: MatchSort, onChange: (MatchSort) -> Unit, count: (MatchSort) -> Int, onDismiss: () -> Unit) {
    val c = rd()
    SheetFrame(MatchSortLogic.SORT_TITLE, showReset = sort.market != null, resetSpoken = "Reset sort", onReset = { onChange(MatchSortLogic.resetSort(sort)) }, onDismiss = onDismiss) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(MatchSortLogic.rankingBy(sort), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp)).clickable { onChange(MatchSortLogic.flipSource(sort)) }
                    .semantics { contentDescription = MatchSortLogic.switchTo(sort); role = Role.Button }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(MatchSortLogic.switchTo(sort), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
        Section(MatchSortLogic.SECTION_RANK) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetChip(MatchSortLogic.CHIP_KICKOFF, sort.market == null) { onChange(MatchSortLogic.setMarket(sort, null)) }
                SortMarket.values().forEach { m -> SheetChip(m.menuLabel, sort.market == m) { onChange(MatchSortLogic.setMarket(sort, m)) } }
            }
        }
        if (sort.market != null) {
            Section(MatchSortLogic.SECTION_ORDER) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SortOrder.values().forEach { o -> SheetChip(o.label, sort.order == o) { onChange(sort.copy(order = o)) } }
                }
                Text(MatchSortLogic.MISSING_NOTE, color = c.muted, fontSize = 12.sp)
            }
        }
        ShowButton(count(sort), onDismiss)
    }
}

/**
 * The Filter sheet: WHAT to show. When (Today, Tomorrow, Weekend, All dates), Competitions (grouped list with radio marks), Forecast source (Shared forecast / My model), the
 * switch "Only matches My model covers", and the minimum chance for the outcome chosen in Sort.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(
    sort: MatchSort, onChange: (MatchSort) -> Unit, day: MatchFilter, onDay: (MatchFilter) -> Unit, tournamentName: String?,
    count: (MatchSort, MatchFilter) -> Int, onResetDay: () -> Unit, onDismiss: () -> Unit,
    grouped: Boolean = true, onGrouped: (Boolean) -> Unit = {},
    competitionSections: List<CompetitionFilter.Section> = emptyList(),
    competitions: Set<String> = emptySet(),
    onCompetitions: (Set<String>) -> Unit = {},
    /** Competitions currently in the list (keys), for "Collapse all / Expand all"; empty when the list is flat or ungrouped. */
    foldKeys: List<String> = emptyList(), onFoldAll: (List<String>, Boolean) -> Unit = { _, _ -> },
) {
    val c = rd()
    SheetFrame(
        MatchSortLogic.FILTER_TITLE, showReset = MatchSortLogic.filterActive(sort) || competitions.isNotEmpty(), resetSpoken = "Reset filter",
        onReset = { onChange(MatchSortLogic.resetFilter(sort)); onResetDay(); onCompetitions(emptySet()) }, onDismiss = onDismiss,
    ) {
        Section(MatchSortLogic.SECTION_WHEN) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MatchFilter.values().forEach { f -> SheetChip(f.label, f == day) { onDay(f) } }
            }
            if (tournamentName != null) Text("Active tournament: $tournamentName", color = c.muted, fontSize = 12.sp)
        }
        if (competitionSections.isNotEmpty()) {
            Section(CompetitionFilter.SECTION) {
                CompetitionList(competitionSections, competitions, onCompetitions)
            }
        }
        Section(MatchSortLogic.SECTION_SOURCE) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetChip(MatchSortLogic.CHIP_SHARED, sort.source == SortSource.SHARED) { onChange(sort.copy(source = SortSource.SHARED)) }
                SheetChip(MatchSortLogic.CHIP_MY_MODEL, sort.source == SortSource.MY_MODEL) { onChange(sort.copy(source = SortSource.MY_MODEL)) }
            }
            Text(MatchSortLogic.SOURCE_NOTE, color = c.muted, fontSize = 12.sp)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(c.inner)
                .clickable { onChange(sort.copy(onlyCovered = !sort.onlyCovered)) }
                .semantics(mergeDescendants = true) {
                    role = Role.Switch
                    contentDescription = MatchSortLogic.COVERED_SWITCH
                    stateDescription = if (sort.onlyCovered) "On" else "Off"
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(MatchSortLogic.COVERED_SWITCH, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(MatchSortLogic.COVERED_NOTE, color = c.muted, fontSize = 12.sp)
            }
            Switch(checked = sort.onlyCovered, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = c.onGreen))
        }
        SwitchRow(GroupText.SWITCH, if (sort.ranking) "Off while the list is ranked by a forecast number." else GroupText.NOTE, grouped) { onGrouped(!grouped) }
        if (foldKeys.isNotEmpty()) Section(FoldText.SECTION) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetChip(FoldText.COLLAPSE_ALL, false) { onFoldAll(foldKeys, true); onDismiss() }
                SheetChip(FoldText.EXPAND_ALL, false) { onFoldAll(foldKeys, false); onDismiss() }
            }
            Text(FoldText.FOLD_NOTE, color = c.muted, fontSize = 12.sp)
        }
        if (sort.market != null) {
            Section("${MatchSortLogic.SECTION_MIN}: ${sort.market.menuLabel}") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MinPercent.CHOICES.forEach { p -> SheetChip(MinPercent.label(p), sort.minPercent == p) { onChange(sort.copy(minPercent = p)) } }
                }
            }
        } else {
            Text(MatchSortLogic.PICK_MARKET_FIRST, color = c.muted, fontSize = 13.sp)
        }
        ShowButton(count(sort, day), onDismiss)
    }
}

/**
 * The competitions, as one card: "All competitions" first, then a small heading per group (European club cups, Domestic leagues,
 * National teams, Other competitions) and one row per competition with a radio mark, its flag, its name and its number of matches.
 * More than one competition can be chosen; "All competitions" clears the choice.
 */
@Composable
private fun CompetitionList(sections: List<CompetitionFilter.Section>, selected: Set<String>, onChange: (Set<String>) -> Unit) {
    val c = rd()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(vertical = 4.dp)) {
        CompetitionRow("", CompetitionFilter.ALL, null, selected.isEmpty(), "${CompetitionFilter.ALL}, ${if (selected.isEmpty()) "selected" else "not selected"}") {
            onChange(emptySet())
        }
        sections.forEach { sec ->
            Text(
                sec.group.title, color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
            )
            sec.choices.forEach { ch ->
                val on = ch.key in selected
                CompetitionRow(ch.flag, ch.name, ch.count, on, CompetitionFilter.spokenRow(ch, on)) {
                    onChange(CompetitionFilter.toggle(selected, ch.key))
                }
            }
        }
    }
    Text(CompetitionFilter.NOTE, color = c.muted, fontSize = 12.sp)
}

@Composable
private fun CompetitionRow(flag: String, name: String, count: Int?, on: Boolean, spoken: String, onClick: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.RadioButton; contentDescription = spoken; stateDescription = if (on) "Selected" else "Not selected" }
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RadioButton(selected = on, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.green, unselectedColor = c.muted),
            modifier = Modifier.padding(start = 8.dp, end = 4.dp))
        if (flag.isNotEmpty()) Text(flag, fontSize = 16.sp)
        Text(name, color = c.text, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (count != null) Text("$count", color = c.muted, fontSize = 13.sp)
    }
}

@Composable
private fun SwitchRow(title: String, note: String, on: Boolean, onToggle: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).background(c.inner).clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { role = Role.Switch; contentDescription = title; stateDescription = if (on) "On" else "Off" }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(note, color = c.muted, fontSize = 12.sp)
        }
        Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = c.onGreen))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetFrame(title: String, showReset: Boolean, resetSpoken: String, onReset: () -> Unit, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = rd()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.card) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                if (showReset) {
                    Text(
                        MatchSortLogic.RESET, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onReset)
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .semantics { contentDescription = resetSpoken; role = Role.Button },
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun ShowButton(n: Int, onDismiss: () -> Unit) {
    val c = rd()
    if (n == 0) Text(MatchSortLogic.NOTHING_SHOWN, color = c.muted, fontSize = 13.sp)
    RdPrimaryButton(MatchSortLogic.showButton(n), onDismiss)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val c = rd()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        content()
    }
}

/** A choice chip that grows with the text (wraps at large font sizes) and is at least 48 dp tall. Announced as a selectable button. */
@Composable
private fun SheetChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = rd()
    androidx.compose.foundation.layout.Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) c.green else c.inner)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.RadioButton; stateDescription = if (selected) "Selected" else "Not selected" }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) c.onGreen else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
