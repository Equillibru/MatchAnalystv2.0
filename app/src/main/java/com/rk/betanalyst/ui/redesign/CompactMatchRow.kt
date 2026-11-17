package com.rk.betanalyst.ui.redesign

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.FixtureWithForecast
import com.rk.betanalyst.v2.MatchDensity
import com.rk.betanalyst.v2.MatchDensityPref
import com.rk.betanalyst.v2.MatchFilter
import com.rk.betanalyst.v2.MatchRowText
import com.rk.betanalyst.v2.ExpandedStrip
import com.rk.betanalyst.v2.MatchSort
import com.rk.betanalyst.v2.MatchSortLogic
import com.rk.betanalyst.v2.MatchSortPref
import com.rk.betanalyst.v2.MyCells
import com.rk.betanalyst.v2.MyModelPhase
import com.rk.betanalyst.v2.OddsText
import com.rk.betanalyst.v2.SortSource
import com.rk.betanalyst.ui.common.Speak
import com.rk.betanalyst.v2.StringKv
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The chosen density, remembered on this phone only (SharedPreferences). Never sent anywhere. */
object MatchDensityStore {
    private val _id = MutableStateFlow(MatchDensity.COMPACT)
    val id: StateFlow<MatchDensity> = _id.asStateFlow()
    @Volatile private var loaded = false

    private fun pref(context: Context) = MatchDensityPref(object : StringKv {
        private val sp = context.applicationContext.getSharedPreferences("ui_density", Context.MODE_PRIVATE)
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    })

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        _id.value = pref(context).load()
    }

    fun set(context: Context, d: MatchDensity) {
        _id.value = d
        loaded = true
        pref(context).save(d)
    }
}

/** The chosen sort, remembered on this phone only (SharedPreferences "ui_sort"). Never sent anywhere; changing it makes no network call. */
object MatchSortStore {
    private val _sort = MutableStateFlow(MatchSort.DEFAULT)
    val sort: StateFlow<MatchSort> = _sort.asStateFlow()
    @Volatile private var loaded = false

    private fun pref(context: Context) = MatchSortPref(object : StringKv {
        private val sp = context.applicationContext.getSharedPreferences("ui_sort", Context.MODE_PRIVATE)
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String) { sp.edit().putString(key, value).apply() }
    })

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        _sort.value = pref(context).load()
    }

    fun set(context: Context, s: MatchSort) {
        _sort.value = s
        loaded = true
        pref(context).save(s)
    }
}

/** Sticky day header: "Today  7 matches". */
@Composable
fun DayHeader(label: String, count: Int) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().background(c.bg).heightIn(min = 36.dp).padding(horizontal = 8.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text(MatchRowText.count(count), color = c.muted, fontSize = 12.sp)
    }
}

/** What the right-hand cell of a row shows. */
private sealed interface CellShow {
    data class Value(val name: String, val percent: String, val color: Color) : CellShow
    data class Note(val text: String) : CellShow
}

/**
 * One match in one short row (min 64 dp, grows with text): time, two teams with badges, one forecast summary.
 * [sort] not default = flat sorted list: the time carries the date and the cell shows the ranked number.
 */
@Composable
fun CompactMatchRow(
    f: FixtureWithForecast, my: MyModelPhase, expanded: Boolean, stacked: Boolean, sort: MatchSort,
    onToggle: () -> Unit, onOpen: () -> Unit, onInfo: (InfoKind) -> Unit,
) {
    val c = rd()
    val flat = sort.ranking
    val txt = MatchRowText.rowTexts(f, withDate = flat)
    val time = txt.time
    val fc = f.forecast
    val ranked = if (flat) MatchSortLogic.valueFor(f, sort) { ExpandedStrip.myProbs(my, it) } else null
    val show: CellShow? = when {
        fc == null -> null
        !flat -> txt.favouriteName?.let { CellShow.Value(it, txt.percent ?: "", c.green) }
        ranked != null -> CellShow.Value(ranked.name, "${ranked.percent}%", if (sort.source == SortSource.MY_MODEL) c.blue else c.green)
        else -> CellShow.Note(MatchSortLogic.missingNote(sort, my))
    }
    val spoken = if (flat) Speak.join(MatchRowText.spoken(f, time), MatchSortLogic.rankedSpoken(sort, ranked, my)) else MatchRowText.spoken(f, time)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen)
                    .semantics(mergeDescendants = true) { contentDescription = spoken; role = Role.Button }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (flat && time.contains(' ')) {
                    Column(Modifier.widthIn(min = MatchRowText.TIME_DP_FLAT.dp)) {
                        Text(time.substringBeforeLast(' '), color = c.muted, fontSize = 12.sp)
                        Text(time.substringAfterLast(' '), color = c.muted, fontSize = 13.sp, maxLines = 1)
                    }
                } else {
                    Text(time, color = c.muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.widthIn(min = (if (flat) MatchRowText.TIME_DP_FLAT else MatchRowText.TIME_DP).dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompactTeam(f.homeName, f.homeImage, stacked)
                    CompactTeam(f.awayName, f.awayImage, stacked)
                }
            }
            if (!stacked) ForecastCell(show, fc != null, expanded, onToggle)
        }
        if (stacked) Box(Modifier.padding(start = 58.dp)) { ForecastCell(show, fc != null, expanded, onToggle) }
        AnimatedVisibility(
            visible = expanded && fc != null,
            enter = expandVertically(tween(150)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(120)) + fadeOut(tween(100)),
        ) {
            if (fc != null) ExpandedStripView(f, fc, my, stacked, onOpen) { onInfo(InfoKind.FORECASTS) }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(c.line))
    }
}

/**
 * The opened row: one compact strip (about 90 dp at normal text), a tinted background with square corners and no card chrome.
 * Line 1: competition (small, muted) and the info icon. Then Home / Draw / Away once as column labels, a `Shared` line and a
 * `My model` line, and a text button `Open match` beside them (under them at large text).
 */
@Composable
private fun ExpandedStripView(f: FixtureWithForecast, fc: com.rk.betanalyst.v2.SharedForecast, my: MyModelPhase, stacked: Boolean, onOpen: () -> Unit, onInfo: () -> Unit) {
    val c = rd()
    val mine = ExpandedStrip.myCells(my, f.id)
    val (sh, sd, sa) = ExpandedStrip.sharedCells(fc)
    val nowMs = System.currentTimeMillis()
    val oddsCells = OddsText.stripCells(f.odds)
    val oddsAgo = OddsText.ago(nowMs, f.odds)
    Column(Modifier.fillMaxWidth().background(c.card).padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(f.competition, color = c.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onInfo)
                    .semantics { contentDescription = ExpandedStrip.INFO; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) { Text("ⓘ", color = c.muted, fontSize = 16.sp) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f)
                    .semantics(mergeDescendants = true) { contentDescription = ExpandedStrip.spoken(f.competition, fc, mine, OddsText.spoken(nowMs, f.odds)) },
            ) {
                StripLine("", listOf(ExpandedStrip.HOME, ExpandedStrip.DRAW, ExpandedStrip.AWAY), c.muted, c.muted, 11)
                StripLine(ExpandedStrip.SHARED, listOf(sh, sd, sa), c.green, c.text, 14)
                when (mine) {
                    is MyCells.Numbers -> StripLine(ExpandedStrip.MY_MODEL, listOf(mine.home, mine.draw, mine.away), c.blue, c.text, 14)
                    is MyCells.Note -> Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(ExpandedStrip.MY_MODEL, color = c.blue, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 68.dp))
                        Text(mine.short, color = c.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    }
                }
                // Bookmaker quotes: the same three columns, so each price sits under Home / Draw / Away. Missing = said so, never "-".
                if (oddsCells != null) {
                    StripLine(OddsText.LABEL, listOf(oddsCells.first, oddsCells.second, oddsCells.third), c.text, c.text, 14)
                    oddsAgo?.let { Text(it, color = c.muted, fontSize = 11.sp, modifier = Modifier.padding(start = 68.dp)) }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(OddsText.LABEL, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 68.dp))
                        Text(OddsText.NO_QUOTE, color = c.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
            if (!stacked) OpenButton(onOpen, Modifier.width(76.dp))
        }
        if (stacked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { OpenButton(onOpen, Modifier) }
    }
}

@Composable
private fun StripLine(label: String, cells: List<String>, labelColor: Color, cellColor: Color, sp: Int) {
    val bold = label.isNotEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = if (bold) 22.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = labelColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 68.dp))
        cells.forEach { Text(it, color = cellColor, fontSize = sp.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
    }
}

/** Small text button with a chevron; 48 dp tall touch target. */
@Composable
private fun OpenButton(onOpen: () -> Unit, modifier: Modifier) {
    val c = rd()
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text("${ExpandedStrip.OPEN} ›", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
}

@Composable
private fun CompactTeam(name: String, image: String?, stacked: Boolean) {
    val c = rd()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TeamBadge(name, size = 20, fontSp = 8, imageUrl = image)
        Text(
            name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            maxLines = if (stacked) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/** The forecast summary and the toggle for the opened strip: 48 dp or more, announced as a button with its state. */
@Composable
private fun ForecastCell(show: CellShow?, hasForecast: Boolean, expanded: Boolean, onToggle: () -> Unit) {
    val c = rd()
    if (!hasForecast || show == null) {
        Text(MatchRowText.NO_FORECAST, color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
        return
    }
    Column(
        // Fixed width: a cell that can grow (a full-width bar did) takes the whole row and leaves the teams no room.
        Modifier.width(MatchRowText.FORECAST_CELL_DP.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) {
                contentDescription = if (expanded) MatchRowText.HIDE_BOTH else MatchRowText.SHOW_BOTH
                role = Role.Button
                stateDescription = if (expanded) "Expanded" else "Collapsed"
            }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        when (show) {
            is CellShow.Value -> {
                Text(show.name, color = c.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(show.percent, color = show.color, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(if (expanded) "▴" else "▾", color = c.muted, fontSize = 12.sp)
                }
            }
            is CellShow.Note -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(show.text, color = c.muted, fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
                Text(if (expanded) "▴" else "▾", color = c.muted, fontSize = 12.sp)
            }
        }
    }
}

/** Compact header: title, one filter button (menu of the four day filters), account circle; the Sort / filter control sits on a line under it. */
@Composable
fun CompactTopBar(
    filter: MatchFilter, tournamentName: String?, sort: MatchSort, onSort: (MatchSort) -> Unit, onOpenSheet: () -> Unit,
    onFilter: (MatchFilter) -> Unit, avatar: @Composable () -> Unit,
) {
    val c = rd()
    var open by remember { mutableStateOf(false) }
    val second = MatchSortLogic.sortOnSecondLine(LocalDensity.current.fontScale, LocalConfiguration.current.screenWidthDp, !sort.isDefault)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Matches", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
            if (!second) SortFilterPill(sort, onOpenSheet)
            Box {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable { open = true }
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${MatchRowText.FILTER_LABEL} ${filter.label}"
                            role = Role.Button
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(filter.label, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("▾", color = c.muted, fontSize = 12.sp)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    if (tournamentName != null) {
                        Text("Active tournament: $tournamentName", color = c.muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                    MatchFilter.values().forEach { f ->
                        DropdownMenuItem(
                            text = { Text(f.label, fontWeight = if (f == filter) FontWeight.Bold else FontWeight.Normal) },
                            onClick = { open = false; onFilter(f) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            avatar()
        }
        if (second || !sort.isDefault) SortFilterLine(sort, onSort, onOpenSheet, showPill = second)
    }
}

/** The "Sort / filter" button: grey when nothing is chosen, green with the number of choices when something is. */
@Composable
fun SortFilterPill(sort: MatchSort, onOpen: () -> Unit) {
    val c = rd()
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (sort.isDefault) c.inner else c.green)
            .clickable(onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = MatchSortLogic.pillSpoken(sort); role = Role.Button }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(MatchSortLogic.pillLabel(sort), color = if (sort.isDefault) c.text else c.onGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text("▾", color = if (sort.isDefault) c.muted else c.onGreen, fontSize = 12.sp)
    }
}

/**
 * One compact line under the title bar: the Sort / filter button (when it did not fit in the title row), the active choices as
 * removable chips (scroll sideways when many), and one Reset.
 */
@Composable
fun SortFilterLine(sort: MatchSort, onChange: (MatchSort) -> Unit, onOpen: () -> Unit, showPill: Boolean) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showPill) SortFilterPill(sort, onOpen)
        Row(
            Modifier.weight(1f).horizontalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MatchSortLogic.activeChips(sort).forEach { chip ->
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(18.dp)).clickable { onChange(MatchSortLogic.remove(sort, chip.kind)) }
                        .semantics(mergeDescendants = true) { contentDescription = "Remove: ${chip.spoken}"; role = Role.Button }
                        .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(c.inner).heightIn(min = 34.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(chip.text, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("✕", color = c.muted, fontSize = 12.sp)
                    }
                }
            }
        }
        if (!sort.isDefault) {
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable { onChange(MatchSort.DEFAULT) }.padding(horizontal = 10.dp)
                    .semantics { contentDescription = "Reset sort and filter"; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) { Text(MatchSortLogic.RESET, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Sticky line above a ranked flat list: what it is ordered by, and one tap back to kickoff order. */
@Composable
fun SortedHeader(sort: MatchSort, count: Int, onBack: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().background(c.bg).heightIn(min = 44.dp).padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${MatchSortLogic.describe(sort)}  ·  ${MatchRowText.count(count)}", color = c.muted, fontSize = 12.sp,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onBack).padding(horizontal = 12.dp)
                .semantics { contentDescription = "Back to kickoff order"; role = Role.Button },
            contentAlignment = Alignment.Center,
        ) { Text("✕ ${MatchSortLogic.BACK_TO_KICKOFF}", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
    }
}
