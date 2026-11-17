package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.slip.ruleMinStake
import com.rk.betanalyst.v2.BuilderChecks
import com.rk.betanalyst.v2.MarketRows
import com.rk.betanalyst.v2.ServerBetStore

/** Builder (redesign Builder.dc.html): switch, legs, stake chips, returns, rule checks, Place bet. */
@Composable
fun BuilderScreen(container: AppContainer, onClose: () -> Unit) {
    val c = rd()
    val legs by ServerBetStore.legs.collectAsState()
    val tournaments by container.tracker.tournaments().collectAsState(initial = emptyList())
    val activeId by ActiveTournamentStore.get(container).id.collectAsState()
    val tournament: Tournament? = tournaments.firstOrNull { it.id == activeId } ?: tournaments.firstOrNull()
    var balance by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(tournament?.id) {
        balance = tournament?.let { t -> runCatching { container.tracker.currentBalance(t.id) }.getOrNull() }
    }
    var practice by remember { mutableStateOf(tournament == null) }
    var stake by remember { mutableStateOf(50) }
    var notice by remember { mutableStateOf<String?>(null) }

    val combined = ServerBetStore.combinedOdds(legs)
    val returns = combined?.let { it * stake }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, contentDescription = "Close", tint = c.text)
            }
            Column(Modifier.weight(1f)) {
                Text("Your bet", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("${legs.size} ${if (legs.size == 1) "leg" else "legs"}  ·  virtual money", color = c.muted, fontSize = 13.sp)
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Tournament / Practice switch
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.inner).padding(4.dp)) {
                Segment(tournament?.name ?: "Tournament", !practice && tournament != null, Modifier.weight(1f)) { if (tournament != null) practice = false }
                Segment("Practice", practice, Modifier.weight(1f)) { practice = true }
            }
            if (legs.isEmpty()) {
                Text("No legs yet. Add markets from a match.", color = c.muted, fontSize = 15.sp)
            }
            legs.forEach { l ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${l.title}, ${l.matchLabel}, odds ${MarketRows.oddsText(l.odds)}" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (l.homeName.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TeamBadge(l.homeName, size = 24, fontSp = 9, imageUrl = l.homeImage)
                            TeamBadge(l.awayName, size = 24, fontSp = 9, imageUrl = l.awayImage)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(l.title, color = c.text, fontWeight = FontWeight.SemiBold)
                        Text("${l.matchLabel}  ·  ${kickoffShort(l.kickoffIso)}", color = c.muted, fontSize = 13.sp)
                    }
                    Text(MarketRows.oddsText(l.odds), color = c.text, fontWeight = FontWeight.Bold)
                    Box(
                        Modifier.size(44.dp).clickable { ServerBetStore.remove(l.key) }.semantics { contentDescription = "Remove ${l.title}" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, contentDescription = null, tint = c.muted) }
                }
            }
            if (legs.map { it.fixtureId }.distinct().size < legs.size) {
                Text("Same-match legs are priced together by the server, not multiplied. The figures here are the plain product, for orientation.", color = c.muted, fontSize = 13.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Stake", color = c.muted, fontSize = 13.sp)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10, 25, 50, 100).forEach { s ->
                            val on = s == stake
                            Box(
                                Modifier.height(48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) c.green else c.inner)
                                    .clickable { stake = s }.padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text("$s", color = if (on) c.onGreen else c.text, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Returns if all win", color = c.muted, fontSize = 13.sp)
                    Text(returns?.let { String.format(java.util.Locale.US, "%,.2f", it) } ?: "-", color = c.green, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            // Rule checks (tournament mode only)
            if (!practice && tournament != null && legs.isNotEmpty()) {
                val checks = BuilderChecks.of(
                    rules = tournament.rules, combinedOdds = combined, stake = stake.toDouble(), balance = balance,
                    minStake = balance?.let { ruleMinStake(tournament.rules, it) },
                    earliestKickoffIso = legs.minByOrNull { it.kickoffIso }?.kickoffIso, nowMs = System.currentTimeMillis(),
                )
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    checks.forEach { ch ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            val tint: Color = when (ch.kind) { BuilderChecks.Kind.OK -> c.green; BuilderChecks.Kind.INFO -> c.blue; BuilderChecks.Kind.PROBLEM -> c.muted }
                            Text(when (ch.kind) { BuilderChecks.Kind.OK -> "✓"; BuilderChecks.Kind.INFO -> "ⓘ"; BuilderChecks.Kind.PROBLEM -> "!" }, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(ch.text, color = c.text, fontSize = 14.sp)
                        }
                    }
                }
            }
            Text("Virtual money only. Prices come from the shared forecast.", color = c.muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            notice?.let { Text(it, color = c.blue, fontSize = 14.sp) }
        }
        Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            RdPrimaryButton("Place bet", enabled = legs.isNotEmpty(), onClick = {
                // The server's place_bet function is not deployed yet (API_CONTRACT: text only), so nothing is sent.
                notice = "Placing bets on server matches is coming next. Nothing was placed."
            })
        }
    }
}

@Composable
private fun Segment(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = rd()
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(18.dp)).background(if (on) c.green else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) c.onGreen else c.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }
}
