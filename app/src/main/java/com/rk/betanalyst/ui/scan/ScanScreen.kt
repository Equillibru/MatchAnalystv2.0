@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package com.rk.betanalyst.ui.scan

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.BuilderPreferences
import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.ScanSchedule
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.common.AppVmFactory
import com.rk.betanalyst.ui.common.DetailedErrorCard
import com.rk.betanalyst.ui.common.EmptyState
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.NumberField
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.common.SwitchRow
import com.rk.betanalyst.ui.theme.LocalBetColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun utcMillisToDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

private val QUICK_WINDOWS = listOf(
    "today" to "Today",
    "tomorrow" to "Tomorrow",
    "weekend" to "Weekend",
    "3days" to "Next 3 days",
    "week" to "Next 7 days",
)

@Composable
fun ScanScreen(
    container: AppContainer,
    onOpenSuggestion: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val vm: ScanViewModel = viewModel(factory = AppVmFactory(container) { ScanViewModel(it, appContext) })
    val ui by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(ui.openSuggestionId) {
        val id = ui.openSuggestionId
        if (id != null) {
            vm.suggestionOpened()
            onOpenSuggestion(id)
        }
    }

    Column(modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab, modifier = Modifier.zIndex(1f)) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text("Calendar") },
                icon = { Icon(Icons.Filled.CalendarMonth, contentDescription = null) },
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = { Text("Schedules (${ui.schedules.size})") },
                icon = { Icon(Icons.Filled.Schedule, contentDescription = null) },
            )
        }
        if (tab == 0) {
            CalendarTab(vm, ui, onOpenSettings, onOpenSuggestion)
        } else {
            SchedulesTab(vm, ui)
        }
    }
}

// ======================= Calendar tab =======================

@Composable
private fun CalendarTab(
    vm: ScanViewModel,
    ui: ScanUi,
    onOpenSettings: () -> Unit,
    onOpenSuggestion: (Long) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var extraText by rememberSaveable { mutableStateOf("") }
    var wantSingle by rememberSaveable { mutableStateOf(true) }
    var wantSgb by rememberSaveable { mutableStateOf(true) }
    var wantMulti by rememberSaveable { mutableStateOf(true) }
    var useAi by rememberSaveable { mutableStateOf(true) }
    var inBackground by rememberSaveable { mutableStateOf(false) }
    // Builder preferences + research, re-seeded when the tournament's saved options load.
    val ok = ui.optionsKey
    var research by rememberSaveable(ok) { mutableStateOf(ui.useAiResearch) }
    var lowOdds by rememberSaveable(ok) { mutableStateOf(Fmt.plain(ui.builderPrefs.lowTargetOdds)) }
    var medOdds by rememberSaveable(ok) { mutableStateOf(Fmt.plain(ui.builderPrefs.mediumTargetOdds)) }
    var highOdds by rememberSaveable(ok) { mutableStateOf(Fmt.plain(ui.builderPrefs.highTargetOdds)) }
    var maxLegs by rememberSaveable(ok) { mutableStateOf(ui.builderPrefs.maxLegs.toString()) }
    var props by rememberSaveable(ok) { mutableStateOf(ui.builderPrefs.allowCornersAndProps) }
    var onePerMatch by rememberSaveable(ok) { mutableStateOf(ui.builderPrefs.onePerMatchInMulti) }
    var prefsError by remember { mutableStateOf<String?>(null) }

    fun buildPrefs(): BuilderPreferences? {
        val lo = Fmt.parseNum(lowOdds)
        val me = Fmt.parseNum(medOdds)
        val hi = Fmt.parseNum(highOdds)
        val legs = maxLegs.trim().toIntOrNull()
        val err = when {
            lo == null || lo < 1.2 || lo > 1000.0 -> "Low target odds: 1.2–1000."
            me == null || me <= (lo ?: 0.0) || me > 1000.0 -> "Medium target must be above Low (max 1000)."
            hi == null || hi <= (me ?: 0.0) || hi > 1000.0 -> "High target must be above Medium (max 1000)."
            legs == null || legs !in 2..10 -> "Max legs: 2–10."
            else -> null
        }
        prefsError = err
        if (err != null || lo == null || me == null || hi == null || legs == null) {
            optionsOpen = true
            return null
        }
        return BuilderPreferences(
            lowTargetOdds = lo,
            mediumTargetOdds = me,
            highTargetOdds = hi,
            maxLegs = legs,
            allowCornersAndProps = props,
            onePerMatchInMulti = onePerMatch,
        )
    }

    fun startScan(all: Boolean) {
        val prefs = buildPrefs() ?: return
        vm.scan(all, extraText, wantSingle, wantSgb, wantMulti, useAi, inBackground, prefs, research)
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
        ) {
            if (ui.activeTournament == null) {
                item {
                    DetailedErrorCard(
                        title = "No active tournament",
                        message = "Create or pick a tournament on the Tournaments tab first.",
                    )
                }
            }

            // ---- 1. When ----
            item {
                AppCard {
                    SectionHeader("When")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (ui.startDate == ui.endDate) Fmt.dayOf(ui.startDate)
                                else "${Fmt.dayOf(ui.startDate)} → ${Fmt.dayOf(ui.endDate)}",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 2,
                            )
                            Text(
                                "${ui.dayCount} day${if (ui.dayCount == 1) "" else "s"} · max $MAX_SCAN_DAYS",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = { showPicker = true }) {
                            Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pick")
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QUICK_WINDOWS.forEach { (key, label) ->
                            FilterChip(selected = false, onClick = { vm.quickWindow(key) }, label = { Text(label) })
                        }
                    }
                    ui.windowNote?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }

            // ---- 2. Competitions ----
            item {
                AppCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader("Competitions (${ui.competitions.size})", Modifier.weight(1f))
                        TextButton(onClick = { vm.setAllCompetitions(true) }) { Text("All") }
                        TextButton(onClick = { vm.setAllCompetitions(false) }) { Text("None") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ui.competitionOptions.forEach { c ->
                            FilterChip(
                                selected = c in ui.competitions,
                                onClick = { vm.toggleCompetition(c) },
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(c.removePrefix("UEFA "))
                                        if (c in ui.noFreeOdds) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "needs API-Football Pro",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // ---- Options (collapsible) ----
            item {
                AppCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { optionsOpen = !optionsOpen },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            SectionHeader("Options")
                            val parts = listOfNotNull(
                                "Single".takeIf { wantSingle },
                                "Same-game".takeIf { wantSgb },
                                "Multis".takeIf { wantMulti },
                            ).joinToString(" · ").ifEmpty { "No parts selected" }
                            Text(
                                parts + (if (useAi) " · Claude review" else "") + (if (research) " · news research" else "") +
                                    " · L/M/H ${Fmt.odds(Fmt.parseNum(lowOdds))}/${Fmt.odds(Fmt.parseNum(medOdds))}/${Fmt.odds(Fmt.parseNum(highOdds))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            if (optionsOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (optionsOpen) "Hide options" else "Show options",
                        )
                    }
                    if (optionsOpen) {
                        SwitchRow("1 · Single outcome", wantSingle, { wantSingle = it })
                        SwitchRow("2 · Same-game builder", wantSgb, { wantSgb = it })
                        SwitchRow("3 · Multi builders (L/M/H)", wantMulti, { wantMulti = it })
                        SwitchRow("Claude review", useAi, { useAi = it })
                        SwitchRow("AI news research (Claude web search)", research, { research = it })
                        ui.researchInfo?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (research && !ui.hasClaudeKey) {
                            Text(
                                "No Claude key: research will be skipped.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        SectionHeader("Multi builders")
                        Text(
                            "Target total odds per risk level",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NumberField(lowOdds, { lowOdds = it }, "Low", Modifier.weight(1f))
                            NumberField(medOdds, { medOdds = it }, "Medium", Modifier.weight(1f))
                            NumberField(highOdds, { highOdds = it }, "High", Modifier.weight(1f))
                        }
                        NumberField(maxLegs, { maxLegs = it }, "Max legs (2–10)", Modifier.fillMaxWidth(), decimal = false)
                        SwitchRow("Include corners & player props (weakest markets)", props, { props = it })
                        SwitchRow("One leg per match in multi builders", onePerMatch, { onePerMatch = it })
                        prefsError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        OutlinedTextField(
                            value = extraText,
                            onValueChange = { extraText = it },
                            label = { Text("Anything specific? (optional)") },
                            placeholder = { Text("e.g. safe picks only") },
                            supportingText = { Text("Dates always come from the calendar above.") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // ---- Match list ----
            ui.matchError?.let { msg ->
                item {
                    DetailedErrorCard(
                        title = "Could not load matches",
                        message = msg,
                        missingKey = ui.matchMissingKey,
                        onOpenSettings = onOpenSettings,
                        onDismiss = { vm.dismissMatchError() },
                    )
                }
            }
            if (ui.matchWarnings.isNotEmpty()) {
                item { WarningsCard("Data notes", ui.matchWarnings) }
            }
            if (ui.loadingMatches) {
                item {
                    Column {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Loading fixtures…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            if (ui.matchesLoaded && ui.days.isEmpty()) {
                item {
                    EmptyState(
                        title = "No matches found",
                        body = "Nothing scheduled for these competitions in this window. Try more days or other competitions.",
                        icon = Icons.Filled.SportsSoccer,
                    )
                }
            }
            if (!ui.matchesLoaded && !ui.loadingMatches && ui.matchError == null) {
                item {
                    EmptyState(
                        title = "Pick dates, then load matches",
                        body = "You'll see every fixture by day and competition, then tick the ones to analyse.",
                        icon = Icons.Filled.CalendarMonth,
                    )
                }
            }
            if (ui.days.isNotEmpty()) {
                item {
                    val total = ui.selectableIds.size
                    val allOn = total > 0 && ui.selected.size == total
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${ui.fixturesById.size} matches · ${ui.selected.size} ticked",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.loadMatches() }, enabled = !ui.running) { Text("Reload") }
                        TextButton(onClick = { vm.selectAll(!allOn) }, enabled = total > 0) {
                            Text(if (allOn) "Clear" else "Select all")
                        }
                    }
                }
                ui.days.forEach { day ->
                    // Opaque sticky day header: pins below the tab row while that day's matches scroll.
                    stickyHeader(key = "day-${day.date}") {
                        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "${Fmt.dayOf(day.date)} · ${day.count} match${if (day.count == 1) "" else "es"}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                    }
                    items(day.groups, key = { g -> "grp-${day.date}-${g.competition}" }) { g ->
                        CompetitionGroupCard(
                            g = g,
                            selected = ui.selected,
                            isSelectable = vm::isSelectable,
                            onToggle = { id -> vm.toggleFixture(id) },
                            onToggleGroup = { ids, on -> vm.setGroupSelected(ids, on) },
                        )
                    }
                }
            }

            // ---- Scan result / error ----
            ui.scanError?.let { msg ->
                item {
                    DetailedErrorCard(
                        title = "Scan failed",
                        message = msg,
                        missingKey = ui.scanMissingKey,
                        onOpenSettings = onOpenSettings,
                        onDismiss = { vm.dismissScanError() },
                    )
                }
            }
            ui.backgroundMessage?.let { msg ->
                item {
                    AppCard(container = MaterialTheme.colorScheme.primaryContainer) {
                        Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        TextButton(onClick = { vm.dismissBackgroundMessage() }) { Text("OK") }
                    }
                }
            }
            if (ui.scanWarnings.isNotEmpty()) {
                item { WarningsCard("Scan notes", ui.scanWarnings) }
            }
            ui.lastResultId?.let { id ->
                item {
                    OutlinedButton(onClick = { onOpenSuggestion(id) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Open last result")
                    }
                }
            }
        }

        // ---- Sticky bottom action bar (one-hand reach) ----
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                when {
                    ui.running -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            ui.runnerProgress ?: ui.progress ?: "Scanning…",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 6.dp),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Scans can take several minutes on free keys. Keep the app open, or tick \"Run in background\" next time.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ui.days.isNotEmpty() -> {
                        // Compact: one hint line + one row (background chip and a single primary button).
                        val ticked = ui.selected.size
                        val scanCount = if (ticked > 0) ticked else ui.selectableIds.size
                        val researchCost = ui.researchCostPerMatch
                        val researched = minOf(scanCount, ui.researchMaxFixtures)
                        val hint = buildString {
                            append(if (ticked > 0) "$ticked ticked" else "Tick matches to scan only those")
                            if (research && ui.hasClaudeKey && researchCost != null && researched > 0) {
                                append(" · AI research ≈ ").append(Fmt.money(researchCost * researched))
                                append(" (").append(researched).append(if (researched == 1) " match)" else " matches)")
                            }
                        }
                        Text(
                            hint,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            FilterChip(
                                selected = inBackground,
                                onClick = { inBackground = !inBackground },
                                label = { Text("Run in background") },
                                leadingIcon = if (inBackground) {
                                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                            )
                            Button(
                                onClick = { startScan(ticked == 0) },
                                enabled = ui.activeTournament != null && scanCount > 0,
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (ticked > 0) "Scan $ticked" else "Scan all ($scanCount)", maxLines = 1)
                            }
                        }
                    }
                    else -> Button(
                        onClick = { vm.loadMatches() },
                        enabled = !ui.loadingMatches && ui.competitions.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Icon(Icons.Filled.SportsSoccer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (ui.loadingMatches) "Loading…" else "Load matches")
                    }
                }
            }
        }
    }

    if (showPicker) {
        DateRangeDialog(
            start = ui.startDate,
            end = ui.endDate,
            onDismiss = { showPicker = false },
            onConfirm = { s, e ->
                vm.setWindow(s, e)
                showPicker = false
            },
        )
    }
}

@Composable
private fun WarningsCard(title: String, lines: List<String>) {
    val bc = LocalBetColors.current
    AppCard(container = bc.mid) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = bc.onMid, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = bc.onMid)
        }
        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = bc.onMid) }
    }
}

@Composable
private fun CompetitionGroupCard(
    g: CompGroup,
    selected: Set<String>,
    isSelectable: (Fixture) -> Boolean,
    onToggle: (String) -> Unit,
    onToggleGroup: (List<String>, Boolean) -> Unit,
) {
    AppCard {
        val groupIds = g.fixtures.filter { isSelectable(it) }.map { it.id }
        val allOn = groupIds.isNotEmpty() && groupIds.all { it in selected }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                g.competition,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
            )
            if (groupIds.size > 1) {
                TextButton(onClick = { onToggleGroup(groupIds, !allOn) }) {
                    Text(if (allOn) "Untick all" else "Tick all ${groupIds.size}")
                }
            }
        }
        g.fixtures.forEachIndexed { i, f ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val enabled = isSelectable(f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { onToggle(f.id) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = f.id in selected, onCheckedChange = { onToggle(f.id) }, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(f.home.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(f.away.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    f.stage?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.time(f.kickoff), style = MaterialTheme.typography.titleMedium)
                    when (f.status) {
                        FixtureStatus.SCHEDULED -> {}
                        FixtureStatus.FINISHED -> Text(
                            "FT ${f.homeGoals ?: "-"}–${f.awayGoals ?: "-"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        else -> Text(
                            f.status.name.lowercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DateRangeDialog(
    start: LocalDate,
    end: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit,
) {
    val todayUtc = remember { LocalDate.now().toUtcMillis() }
    val notPast = remember(todayUtc) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis >= todayUtc
            override fun isSelectableYear(year: Int): Boolean = year >= LocalDate.now().year
        }
    }
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = start.toUtcMillis(),
        initialSelectedEndDateMillis = end.toUtcMillis(),
        selectableDates = notPast,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedStartDateMillis != null,
                onClick = {
                    val s = state.selectedStartDateMillis
                    if (s != null) {
                        val sd = utcMillisToDate(s)
                        val ed = state.selectedEndDateMillis?.let { utcMillisToDate(it) } ?: sd
                        onConfirm(sd, ed)
                    }
                },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DateRangePicker(
            state = state,
            title = {
                Text(
                    "Tap one day, or a start and end day (max $MAX_SCAN_DAYS)",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp),
                )
            },
            showModeToggle = false,
            modifier = Modifier.weight(1f),
        )
    }
}

// ======================= Schedules tab =======================

@Composable
private fun SchedulesTab(vm: ScanViewModel, ui: ScanUi) {
    var editingSchedule by remember { mutableStateOf<ScanSchedule?>(null) }
    val t = ui.activeTournament
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Button(
                enabled = t != null,
                onClick = {
                    editingSchedule = ScanSchedule(
                        tournamentId = t?.id ?: 0L,
                        name = "Daily scan",
                        instructionTemplate = "safe picks",
                        competitions = t?.rules?.allowedCompetitions ?: DEFAULT_COMPETITIONS.take(4),
                        hourLocal = 9,
                        minuteLocal = 0,
                    )
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("New schedule")
            }
        }
        ui.scheduleError?.let { msg -> item { DetailedErrorCard(title = "Schedules", message = msg) } }
        if (ui.schedules.isEmpty()) {
            item {
                EmptyState(
                    title = "No schedules",
                    body = "Scan automatically every day and get an alert when a pick is likely enough.",
                    icon = Icons.Filled.Schedule,
                )
            }
        }
        items(ui.schedules, key = { it.id }) { s ->
            ScheduleCard(
                s = s,
                tournamentName = ui.tournamentNames[s.tournamentId],
                isOtherTournament = t != null && s.tournamentId != t.id,
                onToggle = { vm.setEnabled(s, it) },
                onEdit = { editingSchedule = s },
            )
        }
    }

    editingSchedule?.let { s ->
        ScheduleDialog(
            initial = s,
            onDismiss = { editingSchedule = null },
            onSave = { vm.saveSchedule(it); editingSchedule = null },
            onDelete = if (s.id != 0L) {
                { vm.deleteSchedule(s.id); editingSchedule = null }
            } else {
                null
            },
        )
    }
}

@Composable
private fun ScheduleCard(
    s: ScanSchedule,
    tournamentName: String?,
    isOtherTournament: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
) {
    AppCard(onClick = onEdit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Daily ${Fmt.hhmm(s.hourLocal, s.minuteLocal)} · next ${s.daysAhead}d · alert ≥ ${Fmt.pct(s.alertThreshold)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    s.competitions.joinToString(", ") { it.removePrefix("UEFA ") }.ifEmpty { "All competitions" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isOtherTournament) {
                    Text(
                        "Tournament: ${tournamentName ?: "#${s.tournamentId}"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            Switch(checked = s.enabled, onCheckedChange = onToggle)
        }
    }
}

@Composable
private fun ScheduleDialog(
    initial: ScanSchedule,
    onDismiss: () -> Unit,
    onSave: (ScanSchedule) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var template by rememberSaveable { mutableStateOf(initial.instructionTemplate) }
    var time by rememberSaveable { mutableStateOf(Fmt.hhmm(initial.hourLocal, initial.minuteLocal)) }
    var days by rememberSaveable { mutableStateOf(initial.daysAhead.toString()) }
    var alert by rememberSaveable { mutableStateOf((initial.alertThreshold * 100).roundToInt().toString()) }
    var enabled by rememberSaveable { mutableStateOf(initial.enabled) }
    var selected by remember { mutableStateOf(initial.competitions.toSet()) }
    var error by remember { mutableStateOf<String?>(null) }
    val options = remember { (DEFAULT_COMPETITIONS + initial.competitions).distinct() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "New schedule" else "Edit schedule") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = template, onValueChange = { template = it }, label = { Text("Note (optional)") },
                    placeholder = { Text("e.g. safe picks") }, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = time, onValueChange = { time = it }, label = { Text("Time hh:mm") },
                        singleLine = true, modifier = Modifier.weight(1f),
                    )
                    NumberField(days, { days = it }, "Days ahead", Modifier.weight(1f), decimal = false)
                }
                NumberField(alert, { alert = it }, "Alert when chance ≥ %", Modifier.fillMaxWidth(), decimal = false)
                SwitchRow("Enabled", enabled, { enabled = it })
                SectionHeader("Competitions")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { c ->
                        val on = c in selected
                        FilterChip(
                            selected = on,
                            onClick = { selected = if (on) selected - c else selected + c },
                            label = { Text(c.removePrefix("UEFA ")) },
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Delete schedule", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parts = time.trim().split(':', '.')
                val h = parts.getOrNull(0)?.trim()?.toIntOrNull()
                val m = if (parts.size > 1) parts[1].trim().toIntOrNull() else 0
                val d = days.trim().toIntOrNull()
                val a = alert.trim().toIntOrNull()
                error = when {
                    name.isBlank() -> "Enter a name."
                    h == null || h !in 0..23 || m == null || m !in 0..59 -> "Time must be hh:mm (24h)."
                    d == null || d !in 0..MAX_SCAN_DAYS -> "Days ahead must be 0–$MAX_SCAN_DAYS."
                    a == null || a !in 1..100 -> "Alert % must be 1–100."
                    selected.isEmpty() -> "Pick at least one competition."
                    else -> null
                }
                if (error == null && h != null && m != null && d != null && a != null) {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            instructionTemplate = template.trim(),
                            competitions = selected.toList(),
                            hourLocal = h,
                            minuteLocal = m,
                            daysAhead = d,
                            alertThreshold = a / 100.0,
                            enabled = enabled,
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
