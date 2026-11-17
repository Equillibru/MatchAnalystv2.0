package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.ui.tracker.TrackerScreen
import com.rk.betanalyst.v2.BetErrors
import com.rk.betanalyst.v2.BetFlow
import com.rk.betanalyst.v2.BetStatusText
import com.rk.betanalyst.v2.ServerBetRow
import com.rk.betanalyst.v2.SessionStore
import kotlinx.coroutines.launch

/** My bets: bets placed on server matches (read from the server) and, behind a switch, the v1.3 tracker of scanned picks. */
@Composable
fun MyBetsScreen(container: AppContainer, onGoTournaments: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val signedIn = remember { SessionStore(context).load() != null }
    var server by remember { mutableStateOf(signedIn) }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp)).background(c.inner).padding(4.dp)) {
            SegmentTab("Server bets", server, Modifier.weight(1f)) { server = true }
            SegmentTab("Scanned picks", !server, Modifier.weight(1f)) { server = false }
        }
        Box(Modifier.weight(1f)) {
            if (server) ServerBetsList() else TrackerScreen(container, onGoTournaments = onGoTournaments)
        }
    }
}

@Composable
private fun SegmentTab(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = rd()
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(18.dp)).background(if (on) c.green else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) c.onGreen else c.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }
}

@Composable
private fun ServerBetsList() {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by BetFlow.state.collectAsState()
    var cancelling by remember { mutableStateOf<ServerBetRow?>(null) }
    LaunchedEffect(Unit) { BetFlow.loadTournaments(context); BetFlow.loadBets(context) }
    val now = System.currentTimeMillis()
    val bets = st.bets
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        st.betsNotice?.let { n -> item { Text(n, color = c.blue, fontSize = 14.sp, modifier = Modifier.clickable { BetFlow.dismissBetsNotice() }) } }
        when {
            !st.signedIn && bets == null && !st.betsLoading -> item { Text("Sign in to see your bets on server matches. Open your profile on the Matches tab.", color = c.muted, fontSize = 15.sp) }
            st.betsError != null && bets == null -> item {
                Column {
                    Text(st.betsError!!, color = c.text, fontSize = 14.sp)
                    Text("Retry", color = c.green, fontWeight = FontWeight.Bold, modifier = Modifier.height(44.dp).clickable { scope.launch { BetFlow.loadBets(context) } }.padding(top = 12.dp))
                }
            }
            bets == null -> item { Text("Loading your bets…", color = c.muted, fontSize = 14.sp) }
            bets.isEmpty() -> item { Text("No bets on server matches yet. Add markets from a match and place a bet.", color = c.muted, fontSize = 15.sp) }
            else -> items(bets, key = { it.id }) { b -> BetCard(b, st.tournaments.firstOrNull { it.id == b.tournamentId }?.name, now) { cancelling = b } }
        }
    }
    cancelling?.let { b ->
        val tName = st.tournaments.firstOrNull { it.id == b.tournamentId }?.name
        AlertDialog(
            onDismissRequest = { cancelling = null },
            containerColor = c.card,
            title = { Text("Cancel this bet?", color = c.text) },
            text = {
                Text(
                    if (b.tournamentId != null && b.stake != null)
                        "Your stake of ${BetErrors.num(b.stake)} goes back to your balance in ${tName ?: "the tournament"}. A cancelled bet cannot be restored."
                    else "A cancelled bet cannot be restored.",
                    color = c.text,
                )
            },
            confirmButton = { TextButton(onClick = { val x = b; cancelling = null; scope.launch { BetFlow.cancel(context, x) } }) { Text("Cancel bet", color = c.green, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { cancelling = null }) { Text("Keep bet", color = c.muted) } },
        )
    }
}

@Composable
private fun BetCard(b: ServerBetRow, tournament: String?, now: Long, onCancel: () -> Unit) {
    val c = rd()
    val pill = BetStatusText.pill(b, now)
    val first = b.earliestKickoff
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tournament ?: if (b.tournamentId == null) "Practice" else "Tournament", color = c.muted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
            // The status is a word, never a colour alone.
            Text(pill, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.inner).padding(horizontal = 10.dp, vertical = 3.dp))
        }
        b.legs.forEach { l ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${l.label}, ${legTitle(l.market, l.selection, l.line)}, odds ${BetErrors.odds(l.odds)}" },
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(legTitle(l.market, l.selection, l.line), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(l.label + (l.kickoffIso?.let { "  ·  ${kickoffShort(it)}" } ?: ""), color = c.muted, fontSize = 13.sp)
                }
                if (l.result != null && l.result != "pending") Text(l.result.replaceFirstChar { it.uppercase() }, color = c.muted, fontSize = 13.sp)
                Text(BetErrors.odds(l.odds), color = c.text, fontWeight = FontWeight.Bold)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Odds ${BetErrors.odds(b.odds)}" + (b.stake?.let { "   Stake ${BetErrors.num(it)}" } ?: ""), color = c.text, fontSize = 14.sp)
            if (b.status == "won" && b.payout != null) Text("Paid ${BetErrors.num(b.payout)}", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            else if (b.status == "lost") Text("Paid 0.00", color = c.muted, fontSize = 14.sp)
        }
        if (b.status == "cancelled") {
            Text("You cancelled this bet. The stake was returned.", color = c.muted, fontSize = 13.sp)
        } else if (BetStatusText.canCancelNow(b, now)) {
            if (first != null) Text("You can cancel until ${kickoffLong(first)}, when the first match kicks off.", color = c.muted, fontSize = 13.sp)
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) { Text("Cancel bet", color = c.text, fontWeight = FontWeight.Bold) }
        }
    }
}

/** A leg's wording from its stored market and selection (the server stores no title). */
internal fun legTitle(market: String, selection: String, line: Double?): String = when (market) {
    "match_result" -> when (selection) { "1" -> "Home win"; "X" -> "Draw"; "2" -> "Away win"; else -> selection }
    "double_chance" -> when (selection) { "1X" -> "Home or draw"; "X2" -> "Away or draw"; "12" -> "Home or away"; else -> selection }
    "total_goals" -> "${selection.replaceFirstChar { it.uppercase() }} ${line ?: ""} goals".replace("  ", " ").trim()
    "btts" -> "Both teams to score: $selection"
    else -> "${market.replace('_', ' ')} $selection ${line ?: ""}".trim()
}
