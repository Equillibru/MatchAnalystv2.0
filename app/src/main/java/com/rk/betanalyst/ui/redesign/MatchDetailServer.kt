package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.MarketRow
import com.rk.betanalyst.v2.MarketRows
import com.rk.betanalyst.v2.MatchCardText
import com.rk.betanalyst.v2.MyModelPhase
import com.rk.betanalyst.v2.MyModelResult
import com.rk.betanalyst.v2.MyModelText
import com.rk.betanalyst.v2.ServerBetStore
import com.rk.betanalyst.v2.ServerMatches

/** Server match detail (redesign MatchDetail.dc.html): forecast, markets with Add, My model, bet bar. */
@Composable
fun MatchDetailServerScreen(fixtureId: Long, onBack: () -> Unit, onOpenBuilder: () -> Unit) {
    val c = rd()
    val st by ServerMatches.state.collectAsState()
    val legs by ServerBetStore.legs.collectAsState()
    val f = st.fixtures?.firstOrNull { it.id == fixtureId }
    var info by remember { mutableStateOf<InfoKind?>(null) }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.text)
                }
                Column(Modifier.weight(1f)) {
                    Text(if (f == null) "Match" else "${f.homeName} v ${f.awayName}", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                    if (f != null) Text("${f.competition}  ·  ${kickoffLong(f.kickoffAt)}", color = c.muted, fontSize = 13.sp)
                }
            }
            if (f == null) {
                Text("This match is not loaded. Go back to Matches and open it again.", color = c.muted, modifier = Modifier.padding(20.dp))
                return@Column
            }
            val fc = f.forecast
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                    BigTeam(f.homeName, f.homeImage)
                    Text("v", color = c.muted, fontWeight = FontWeight.Bold)
                    BigTeam(f.awayName, f.awayImage)
                }
                if (fc == null) {
                    Text("No forecast yet.", color = c.muted)
                } else {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ForecastBlock("Shared forecast", "same for everyone", c.green, fc.home, fc.draw, fc.away, big = true) { info = InfoKind.FORECASTS }
                        val oddsNote = if (f.odds == null) "No bookmaker odds yet." else MatchCardText.oddsAge(System.currentTimeMillis(), f.odds).replace("Odds updated", "Odds from bookmakers, updated")
                        Text("$oddsNote. Bets are priced from this forecast.", color = c.muted, fontSize = 13.sp)
                    }
                    Text("Markets", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                    MarketRows.of(f).forEach { r ->
                        val leg = MarketRows.leg(f, r)
                        MarketRowView(r, selected = legs.any { it.key == leg.key }) { if (r.odds != null) ServerBetStore.toggle(leg) }
                    }
                    // My model: smaller, secondary, bordered, no Add button.
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card)
                            .androidxBorder(c.line).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MyModelBlock(fc, st.my, f.id, big = false, onInfo = { info = InfoKind.FORECASTS })
                        val ready = (st.my as? MyModelPhase.Ready)
                        val r = ready?.results?.get(f.id) as? MyModelResult.Ready
                        if (ready != null && r != null) {
                            Text(
                                buildString {
                                    append(MyModelText.learnedFrom(ready.learnedFrom))
                                    if (r.limited) append(" ").append(MyModelText.LIMITED)
                                    append(" You cannot bet on this row.")
                                },
                                color = c.muted, fontSize = 12.sp,
                            )
                            MyModelText.gapLine(fc, r.probs)?.let { Text(it, color = c.muted, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
        if (legs.isNotEmpty()) {
            val combined = ServerBetStore.combinedOdds(legs)
            Row(
                Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.inner)
                    .padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Your bet: ${legs.size} ${if (legs.size == 1) "leg" else "legs"}", color = c.text, fontWeight = FontWeight.Bold)
                    Text("Combined odds ${MarketRows.oddsText(combined)}", color = c.muted, fontSize = 13.sp)
                }
                Box(
                    Modifier.width(96.dp).height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.green).clickable(onClick = onOpenBuilder),
                    contentAlignment = Alignment.Center,
                ) { Text("Open", color = c.onGreen, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
        }
    }
    info?.let { InfoDialog(it, (st.my as? MyModelPhase.Ready)?.learnedFrom) { info = null } }
}

private fun Modifier.androidxBorder(color: androidx.compose.ui.graphics.Color): Modifier =
    this.then(Modifier.border(1.dp, color, RoundedCornerShape(14.dp)))

@Composable
private fun BigTeam(name: String, imageUrl: String?) {
    val c = rd()
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TeamBadge(name, size = 52, fontSp = 16, imageUrl = imageUrl)
        Text(name, color = c.text, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MarketRowView(r: MarketRow, selected: Boolean, onAdd: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "${r.title}, ${r.split()}" + (r.odds?.let { ", odds ${MarketRows.oddsText(it)}" } ?: ", no price yet")
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.title, color = c.text, fontWeight = FontWeight.SemiBold)
            Text(r.split(), color = c.muted, fontSize = 13.sp)
        }
        Text(MarketRows.oddsText(r.odds), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (r.odds != null) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) c.line else c.green).clickable(onClick = onAdd)
                    .semantics { contentDescription = (if (selected) "Remove " else "Add ") + r.title + (if (selected) " from bet" else " to bet") },
                contentAlignment = Alignment.Center,
            ) { Icon(if (selected) Icons.Filled.Check else Icons.Filled.Add, contentDescription = null, tint = if (selected) c.text else c.onGreen) }
        } else {
            Box(Modifier.size(44.dp))
        }
    }
}
