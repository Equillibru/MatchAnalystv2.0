package com.rk.betanalyst.ui.redesign

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.FixtureWithForecast
import com.rk.betanalyst.v2.MatchDensity
import com.rk.betanalyst.v2.MatchDensityPref
import com.rk.betanalyst.v2.MatchFilter
import com.rk.betanalyst.v2.MatchRowText
import com.rk.betanalyst.v2.MyModelPhase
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

/** One match in one short row (min 64 dp, grows with text): time, two teams with badges, one forecast summary. */
@Composable
fun CompactMatchRow(
    f: FixtureWithForecast, my: MyModelPhase, expanded: Boolean, stacked: Boolean,
    onToggle: () -> Unit, onOpen: () -> Unit, onInfo: (InfoKind) -> Unit,
) {
    val c = rd()
    val time = MatchRowText.time(f.kickoffAt)
    val fc = f.forecast
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen)
                    .semantics(mergeDescendants = true) { contentDescription = MatchRowText.spoken(f, time); role = Role.Button }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(time, color = c.muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.widthIn(min = MatchRowText.TIME_DP.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CompactTeam(f.homeName, f.homeImage, stacked)
                    CompactTeam(f.awayName, f.awayImage, stacked)
                }
            }
            if (!stacked) ForecastCell(f, expanded, onToggle)
        }
        if (stacked) Box(Modifier.padding(start = 58.dp)) { ForecastCell(f, expanded, onToggle) }
        if (expanded && fc != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(c.card).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(f.competition, color = c.muted, fontSize = 13.sp)
                ForecastBlock("Shared forecast", "same for everyone", c.green, fc.home, fc.draw, fc.away, big = false) { onInfo(InfoKind.FORECASTS) }
                MyModelBlock(fc, my, f.id, big = false, onInfo = { onInfo(InfoKind.FORECASTS) })
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable(onClick = onOpen),
                    contentAlignment = Alignment.Center,
                ) { Text(MatchRowText.OPEN_MATCH, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(c.line))
    }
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

/** The forecast summary and the toggle for the two full forecasts: 48 dp or more, announced as a button with its state. */
@Composable
private fun ForecastCell(f: FixtureWithForecast, expanded: Boolean, onToggle: () -> Unit) {
    val c = rd()
    val fc = f.forecast
    if (fc == null) {
        Text(MatchRowText.NO_FORECAST, color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
        return
    }
    val txt = MatchRowText.rowTexts(f)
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
        Text(txt.favouriteName ?: "", color = c.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(txt.percent ?: "", color = c.green, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(if (expanded) "▴" else "▾", color = c.muted, fontSize = 12.sp)
        }
    }
}

/** Compact header: title, one filter button (menu of the four filters), account circle. Replaces the chip row. */
@Composable
fun CompactTopBar(filter: MatchFilter, tournamentName: String?, onFilter: (MatchFilter) -> Unit, avatar: @Composable () -> Unit) {
    val c = rd()
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Matches", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
        Box {
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable { open = true }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${MatchRowText.FILTER_LABEL} ${filter.label}"
                        role = Role.Button
                    }
                    .padding(horizontal = 16.dp),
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
}
