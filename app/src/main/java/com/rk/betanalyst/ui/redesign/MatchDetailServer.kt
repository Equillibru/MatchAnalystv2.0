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
import com.rk.betanalyst.v2.MarketGroups
import com.rk.betanalyst.v2.MarketRow
import com.rk.betanalyst.v2.MarketRows
import com.rk.betanalyst.v2.MatchCardText
import com.rk.betanalyst.v2.MyModelPhase
import com.rk.betanalyst.v2.OddsText
import com.rk.betanalyst.v2.MyModelResult
import com.rk.betanalyst.v2.MyModelText
import com.rk.betanalyst.v2.ServerBetStore
import com.rk.betanalyst.v2.ServerMatches
import com.rk.betanalyst.v2.TipFocus

/** Server match detail (redesign MatchDetail.dc.html): forecast, markets with Add, My model, bet bar. */
@Composable
fun MatchDetailServerScreen(fixtureId: Long, onBack: () -> Unit, onOpenBuilder: () -> Unit) {
    val c = rd()
    val st by ServerMatches.state.collectAsState()
    val legs by ServerBetStore.legs.collectAsState()
    val f = st.fixtures?.firstOrNull { it.id == fixtureId }
    // Opened from a tip card: that outcome's tile is outlined (docs/v2/mobile/TIPS.md).
    val tipKey = remember(fixtureId) { TipFocus.codeFor(fixtureId) }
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
                    // 1. The headline: both forecasts, one card.
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        ForecastBlock("Shared forecast", "same for everyone", c.green, fc.home, fc.draw, fc.away, big = true) { info = InfoKind.FORECASTS }
                        MyModelBlock(fc, st.my, f.id, big = false, onInfo = { info = InfoKind.FORECASTS })
                        Text(MyModelText.UNDER_BOTH, color = c.muted, fontSize = 13.sp)
                    }
                    // 2. The markets, in sections. The match result is open; the others open on a tap.
                    Text("Bet on this match", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    // Quotes: the freshness of the stored odds, or in one line why there are none.
                    val nowMs = System.currentTimeMillis()
                    val m1x2 = listOf(f.odds?.home, f.odds?.draw, f.odds?.away)
                    Text(
                        if (m1x2.all { OddsText.quote(it) == null }) OddsText.missingReason(f, nowMs, st.oddsError != null)
                        else OddsText.detailAge(nowMs, f.odds) ?: "Odds from bookmakers.",
                        color = c.muted, fontSize = 13.sp,
                    )
                    MarketGroups.group(MarketRows.of(f)).forEachIndexed { i, (title, rows) ->
                        val chosen = rows.count { r -> legs.any { it.key == MarketRows.leg(f, r).key } }
                        RdMore(MarketGroups.title(title, chosen), startOpen = i == 0 || rows.any { it.key == tipKey }) {
                            rows.forEach { r ->
                                val leg = MarketRows.leg(f, r)
                                MarketRowView(r, selected = legs.any { it.key == leg.key }, highlight = r.key == tipKey, reason = OddsText.tileReason(r, f, nowMs, st.oddsError != null)?.takeIf { it == OddsText.MARKET_NOT_QUOTED }) { if (r.odds != null) ServerBetStore.toggle(leg) }
                            }
                        }
                    }
                    // 3. The small print.
                    RdMore("About these numbers") {
                        val oddsNote = if (f.odds == null) "No bookmaker odds yet." else MatchCardText.oddsAge(System.currentTimeMillis(), f.odds).replace("Odds updated", "Odds from bookmakers, updated")
                        Text("$oddsNote.", color = c.muted, fontSize = 13.sp)
                        st.oddsError?.let { Text("Odds read failed: ${it.take(120)}", color = c.muted, fontSize = 13.sp) }
                        MyModelText.staleOddsTag(f.odds, System.currentTimeMillis())?.let { Text(it, color = c.muted, fontSize = 13.sp) }
                        val ready = (st.my as? MyModelPhase.Ready)
                        val r = ready?.results?.get(f.id) as? MyModelResult.Ready
                        if (ready != null && r != null) {
                            Text(MyModelText.learnedFrom(ready.learnedFrom) + (if (r.limited) " " + MyModelText.LIMITED else "") + " You cannot bet on My model.", color = c.muted, fontSize = 13.sp)
                            MyModelText.gapLine(fc, r.probs)?.let { Text(it, color = c.muted, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
        if (legs.isNotEmpty()) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.inner)
                    .padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Your bet: ${legs.size} ${if (legs.size == 1) "leg" else "legs"}", color = c.text, fontWeight = FontWeight.Bold)
                    Text("The server prices it when you open it", color = c.muted, fontSize = 13.sp)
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


@Composable
private fun BigTeam(name: String, imageUrl: String?) {
    val c = rd()
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TeamBadge(name, size = 52, fontSp = 16, imageUrl = imageUrl)
        Text(name, color = c.text, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun MarketRowView(r: MarketRow, selected: Boolean, highlight: Boolean, reason: String?, onAdd: () -> Unit) {
    val c = rd()
    val shared = OddsText.sharedChance(r.probability)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner)
            .then(if (highlight) Modifier.border(2.dp, c.green, RoundedCornerShape(14.dp)) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = (if (highlight) "Tip of the day. " else "") + "${r.title}, shared forecast ${Math.round(r.probability * 100)} percent, " +
                    (OddsText.quote(r.odds)?.let { "odds $it" } ?: "no quote yet")
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.title, color = c.text, fontWeight = FontWeight.SemiBold)
            shared?.let { Text(it, color = c.muted, fontSize = 12.sp) }
            reason?.let { Text(it, color = c.muted, fontSize = 12.sp) }
        }
        if (r.odds != null) {
            Text(OddsText.tile(r.odds), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) c.line else c.green).clickable(onClick = onAdd)
                    .semantics { contentDescription = (if (selected) "Remove " else "Add ") + r.title + (if (selected) " from bet" else " to bet") },
                contentAlignment = Alignment.Center,
            ) { Icon(if (selected) Icons.Filled.Check else Icons.Filled.Add, contentDescription = null, tint = if (selected) c.text else c.onGreen) }
        } else {
            Text(OddsText.NO_QUOTE, color = c.muted, fontSize = 13.sp)
        }
    }
}
