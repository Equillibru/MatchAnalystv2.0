package com.rk.betanalyst.ui.redesign

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.BetErrors
import com.rk.betanalyst.v2.BetStatusText
import com.rk.betanalyst.v2.FeedBet
import com.rk.betanalyst.v2.ServerTournament
import com.rk.betanalyst.v2.TournamentFeed
import kotlinx.coroutines.launch

/**
 * "Bets in this tournament": every member's bets, newest first, with who placed them, the picks, odds, stake and state.
 * Another member's open bet has "Copy bet", which puts its open picks into the bet slip for this tournament.
 */
@Composable
fun TournamentFeedBlock(t: ServerTournament, onOpenBuilder: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by TournamentFeed.state.collectAsState()
    val e = all[t.id]
    var showAll by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(t.id) { TournamentFeed.load(context, t.id) }
    val now = System.currentTimeMillis()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Bets in this tournament", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            RdLink(if (e?.loading == true) "Loading…" else "Refresh", onClick = { scope.launch { TournamentFeed.load(context, t.id) } })
        }
        e?.error?.let { Text(it, color = c.text, fontSize = 14.sp) }
        val bets = e?.bets
        when {
            bets == null -> if (e?.error == null) Text("Loading…", color = c.muted, fontSize = 14.sp)
            bets.isEmpty() -> Text("No bets yet. Place one from a match, or ask the Agent for ideas.", color = c.muted, fontSize = 14.sp)
            else -> {
                (if (showAll) bets else bets.take(5)).forEach { b ->
                    FeedBetCard(b, now) {
                        val left = TournamentFeed.copy(b, t.id, System.currentTimeMillis())
                        if (left > 0) Toast.makeText(context, "$left ${if (left == 1) "pick has" else "picks have"} already kicked off and ${if (left == 1) "was" else "were"} left out.", Toast.LENGTH_LONG).show()
                        onOpenBuilder()
                    }
                }
                if (bets.size > 5) RdLink(if (showAll) "Show fewer" else "Show all ${bets.size} bets", onClick = { showAll = !showAll })
            }
        }
    }
}

@Composable
private fun FeedBetCard(b: FeedBet, now: Long, onCopy: () -> Unit) {
    val c = rd()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(b.name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(statusText(b, now), color = if (b.status == "won") c.green else c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        b.legs.forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(TournamentFeed.title(l), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${l.label}  ·  ${kickoffShort(l.kickoffIso)}", color = c.muted, fontSize = 12.sp)
                }
                l.odds?.let { Text(BetErrors.odds(it), color = c.text, fontSize = 14.sp) }
            }
        }
        Text(
            listOfNotNull(b.odds?.let { "Odds ${BetErrors.odds(it)}" }, b.stake?.let { "Stake ${BetErrors.num(it)}" },
                b.payout?.takeIf { b.status == "won" }?.let { "Paid ${BetErrors.num(it)}" }).joinToString("   "),
            color = c.text, fontSize = 13.sp,
        )
        if (TournamentFeed.canCopy(b, now)) RdSecondaryButton("Copy bet", onClick = onCopy)
    }
}

private fun statusText(b: FeedBet, now: Long): String = when (b.status) {
    "pending" -> if (b.legs.isEmpty()) "Open" else BetStatusText.pill(
        com.rk.betanalyst.v2.ServerBetRow(b.id, null, b.status, b.stake, b.odds ?: 0.0, b.payout, b.placedAt, null,
            b.legs.map { com.rk.betanalyst.v2.ServerBetLeg(it.legNo, it.label, it.kickoffIso, it.market, it.selection, it.line, it.odds ?: 0.0, it.result) }),
        now,
    )
    else -> b.status.replaceFirstChar { it.uppercase() }
}
