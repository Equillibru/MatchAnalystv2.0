package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.rk.betanalyst.v2.MatchSort
import com.rk.betanalyst.v2.MatchSortLogic
import com.rk.betanalyst.v2.MinPercent
import com.rk.betanalyst.v2.SortMarket
import com.rk.betanalyst.v2.SortOrder
import com.rk.betanalyst.v2.SortSource

/**
 * The one "Sort / filter" bottom sheet (docs/v2/mobile/SORTING.md): Source, Market, Order, Minimum chance, and the switch
 * "Only matches My model covers". Every tap applies at once (no Apply button) and is saved on this phone; the main button shows how
 * many matches the choices leave and closes the sheet. [count] is computed from the list already loaded: no network call.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SortFilterSheet(sort: MatchSort, onChange: (MatchSort) -> Unit, count: (MatchSort) -> Int, onDismiss: () -> Unit) {
    val c = rd()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.card) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    MatchSortLogic.SHEET_TITLE, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (!sort.isDefault || sort.source != SortSource.SHARED) {
                    Text(
                        MatchSortLogic.RESET, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable { onChange(MatchSort.DEFAULT) }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .semantics { contentDescription = "Reset sort and filter"; role = Role.Button },
                    )
                }
            }

            Section(MatchSortLogic.SECTION_SOURCE) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetChip(MatchSortLogic.CHIP_SHARED, sort.source == SortSource.SHARED) { onChange(sort.copy(source = SortSource.SHARED)) }
                    SheetChip(MatchSortLogic.CHIP_MY_MODEL, sort.source == SortSource.MY_MODEL) { onChange(sort.copy(source = SortSource.MY_MODEL)) }
                }
            }

            Section(MatchSortLogic.SECTION_MARKET) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetChip(MatchSortLogic.CHIP_KICKOFF, sort.market == null) { onChange(MatchSortLogic.setMarket(sort, null)) }
                    SortMarket.values().forEach { m ->
                        SheetChip(m.menuLabel, sort.market == m) { onChange(MatchSortLogic.setMarket(sort, m)) }
                    }
                }
            }

            if (sort.market != null) {
                Section(MatchSortLogic.SECTION_ORDER) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortOrder.values().forEach { o -> SheetChip(o.label, sort.order == o) { onChange(sort.copy(order = o)) } }
                    }
                }
                Section(MatchSortLogic.SECTION_MIN) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MinPercent.CHOICES.forEach { p -> SheetChip(MinPercent.label(p), sort.minPercent == p) { onChange(sort.copy(minPercent = p)) } }
                    }
                    Text(MatchSortLogic.MISSING_NOTE, color = c.muted, fontSize = 12.sp)
                }
            } else {
                Text(MatchSortLogic.PICK_MARKET_FIRST, color = c.muted, fontSize = 13.sp)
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
                Text(MatchSortLogic.COVERED_SWITCH, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(
                    checked = sort.onlyCovered, onCheckedChange = null,
                    colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = c.onGreen),
                )
            }

            val n = count(sort)
            if (n == 0) Text(MatchSortLogic.NOTHING_SHOWN, color = c.muted, fontSize = 13.sp)
            RdPrimaryButton(MatchSortLogic.showButton(n), onDismiss)
        }
    }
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
