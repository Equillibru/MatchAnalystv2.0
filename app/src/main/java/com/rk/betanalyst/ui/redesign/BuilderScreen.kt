package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.v2.OddsText
import com.rk.betanalyst.v2.BetErrors
import com.rk.betanalyst.v2.BetFlow
import com.rk.betanalyst.v2.PriceState
import com.rk.betanalyst.v2.ServerBetStore
import com.rk.betanalyst.v2.ServerLeg
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Builder (redesign Builder.dc.html). Prices, stake limits and rule errors are the server's (price_builder and place_bet);
 * the phone computes no price for a server match. A Practice bet needs no tournament.
 */
@Composable
fun BuilderScreen(container: AppContainer, onClose: () -> Unit, onViewBets: () -> Unit = {}, onJoin: () -> Unit = {}) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val legs by ServerBetStore.legs.collectAsState()
    val st by BetFlow.state.collectAsState()
    var stakeText by remember { mutableStateOf("50") }
    var showConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { BetFlow.loadTournaments(context) }
    val legKeys = legs.joinToString("|") { it.key }
    // The live preview: the server prices the slip again whenever the picks or the target change, or the price was thrown away.
    // The price state itself is NOT a key: keying on it cancelled the call it had just started and left "Pricing…" forever.
    LaunchedEffect(legKeys, st.selectedTournamentId, st.tournamentsLoaded, st.priceNonce) {
        if (!st.tournamentsLoaded) return@LaunchedEffect
        delay(250)
        BetFlow.reprice(context, legs)
    }

    val stake = BetErrors.parseStake(stakeText)
    val price = BetFlow.priceFor(st, legs)
    val stakeProblem = BetErrors.stakeProblem(stake, price?.limits, st.selected)
    val returns = if (price != null && stake != null) price.odds * stake else null
    // A tournament with a minimum stake: start the field at that minimum instead of a stake the server would refuse.
    val minStake = price?.limits?.minStake?.takeIf { st.selected != null && it > 0.01 }
    LaunchedEffect(minStake) {
        val cur = BetErrors.parseStake(stakeText)
        if (minStake != null && (cur == null || cur < minStake)) stakeText = BetErrors.field(Math.ceil(minStake * 100) / 100)
    }
    val canPlace = legs.isNotEmpty() && price != null && stakeProblem == null && !st.placing && st.signedIn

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
            if (!st.signedIn && st.tournamentsLoaded) {
                Text("Sign in to place a bet. Open your profile on the Matches tab.", color = c.blue, fontSize = 14.sp)
            }
            st.receipt?.let { r ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(r, color = c.text, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("View bet", color = c.green, fontWeight = FontWeight.Bold, modifier = Modifier.height(44.dp).clickable { BetFlow.dismissReceipt(); onViewBets() }.padding(top = 12.dp))
                        Text("Done", color = c.muted, modifier = Modifier.height(44.dp).clickable { BetFlow.dismissReceipt() }.padding(top = 12.dp))
                    }
                }
            }
            // Tournament / Practice switch (server tournaments the user is a member of)
            val chosen = st.selected
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.inner).padding(4.dp)) {
                Segment(chosen?.name ?: "Tournament", chosen != null, Modifier.weight(1f)) {
                    if (chosen == null) st.tournaments.firstOrNull()?.let { BetFlow.select(it.id) }
                }
                Segment("Practice", chosen == null, Modifier.weight(1f)) { BetFlow.select(null) }
            }
            if (st.tournaments.size > 1) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    st.tournaments.forEach { t -> RdChip(t.name, t.id == chosen?.id) { BetFlow.select(t.id) } }
                }
            }
            if (chosen == null) {
                Text(
                    if (st.tournaments.isEmpty()) "You are not in a tournament yet, so this is a Practice bet. No balance is used. Only you see it unless you share it."
                    else "Practice (no tournament). No balance is used. Only you see it unless you share it.",
                    color = c.muted, fontSize = 13.sp,
                )
            }
            if (st.signedIn) {
                Text("Join a tournament with a code", color = c.green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.height(44.dp).clickable { onJoin() }.padding(top = 12.dp))
            }
            if (legs.isEmpty()) {
                Text("No legs yet. Add markets from a match.", color = c.muted, fontSize = 15.sp)
            }
            legs.forEachIndexed { i, l ->
                val shown = price?.legs?.getOrNull(i)?.odds
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.inner).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${l.title}, ${l.matchLabel}" + (shown?.let { ", odds ${BetErrors.odds(it)}" } ?: "") },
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
                    Column(horizontalAlignment = Alignment.End) {
                        // The server's price once it has priced the bet; until then the quote the leg was added at.
                        Text(shown?.let { BetErrors.odds(it) } ?: OddsText.legQuote(l.odds).orEmpty(), color = c.text, fontWeight = FontWeight.Bold)
                        if (shown == null && OddsText.legQuote(l.odds) != null) Text("Quote", color = c.muted, fontSize = 11.sp)
                    }
                    Box(
                        Modifier.size(44.dp).clickable { ServerBetStore.remove(l.key) }.semantics { contentDescription = "Remove ${l.title}" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, contentDescription = null, tint = c.muted) }
                }
            }
            // The server's price
            if (legs.isNotEmpty()) {
                // A price that belongs to another slip (a pick was just added or removed) is shown as "Pricing…", never as this slip's.
                val shownState = if (st.price is PriceState.Ready && price == null) PriceState.Loading else st.price
                when (val p = shownState) {
                    is PriceState.Loading, is PriceState.Idle -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Pricing…", color = c.muted, fontSize = 14.sp)
                        CombinedQuote(legs)
                    }
                    is PriceState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CombinedQuote(legs)
                        // A refusal stands out: it is the reason the bet cannot be placed, so it must not read like a hint.
                        Text(p.message, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.inner)
                                .border(1.dp, c.line, RoundedCornerShape(12.dp)).padding(12.dp))
                        if (p.canRetry) Text("Retry", color = c.green, fontWeight = FontWeight.Bold,
                            modifier = Modifier.height(44.dp).clickable { scope.launch { BetFlow.reprice(context, legs) } }.padding(top = 12.dp))
                    }
                    is PriceState.Ready -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (legs.size > 1) "Combined odds" else "Odds", color = c.muted, fontSize = 14.sp)
                            Text(BetErrors.odds(p.price.odds), color = c.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        if (p.price.capped) {
                            Text(
                                "Capped at ${p.price.cap.toLong()} to 1. ${st.selected?.name ?: "A practice bet"} pays at most ${p.price.cap.toLong()} times the stake on one bet. " +
                                    "Without the cap this bet would be ${BetErrors.odds(p.price.uncappedOdds)}.",
                                color = c.muted, fontSize = 13.sp,
                            )
                        }
                        if (p.price.legs.any { it.source == "model" }) {
                            Text(
                                "Model-priced: some odds were worked out from the model's probability, with a small margin taken off, because there is no bookmaker price to use. " +
                                    "They are usually a little lower than a fair price.",
                                color = c.muted, fontSize = 13.sp,
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Stake", color = c.muted, fontSize = 13.sp)
                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BetErrors.stakeChips(price?.limits, st.selected != null).forEach { s ->
                            val on = stake != null && Math.abs(stake - s) < 0.005
                            Box(
                                Modifier.height(48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) c.green else c.inner)
                                    .clickable { stakeText = BetErrors.field(s) }.padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text(BetErrors.chip(s), color = if (on) c.onGreen else c.text, fontWeight = FontWeight.Bold, maxLines = 1) }
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Returns if all win", color = c.muted, fontSize = 13.sp)
                    Text(returns?.let { String.format(java.util.Locale.US, "€%,.2f", it) } ?: "-", color = c.green, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            OutlinedTextField(
                value = stakeText, onValueChange = { stakeText = it.take(12) }, singleLine = true,
                label = { Text("Stake amount (€)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = c.text, unfocusedTextColor = c.text, focusedBorderColor = c.green, unfocusedBorderColor = c.line,
                    focusedLabelColor = c.muted, unfocusedLabelColor = c.muted, cursorColor = c.green,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (legs.isNotEmpty()) stakeProblem?.let { Text(it, color = c.text, fontSize = 14.sp) }
            price?.limits?.let { l ->
                if (st.selected != null) Text("Your balance in ${st.selected!!.name}: ${BetErrors.num(l.balance)}", color = c.muted, fontSize = 13.sp)
            }
            Text("Virtual money only. Priced from the shared forecast.", color = c.muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            st.notice?.let { Text(it, color = c.blue, fontSize = 14.sp) }
        }
        Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            RdPrimaryButton(
                if (st.placing) "Placing…" else st.selected?.let { "Place bet in ${it.name}" } ?: "Place practice bet",
                enabled = canPlace, onClick = { BetFlow.dismissNotice(); showConfirm = true },
            )
        }
    }

    if (showConfirm && price != null && stake != null) {
        ConfirmDialog(legs, price.odds, stake, st, onDismiss = { showConfirm = false; BetFlow.dismissReconfirm() }) {
            scope.launch {
                BetFlow.place(context, legs, stake)
                // A new price must be confirmed again; every other answer closes the sheet.
                if (BetFlow.state.value.reconfirmFrom == null) showConfirm = false
            }
        }
    }
}

@Composable
private fun ConfirmDialog(legs: List<ServerLeg>, odds: Double, stake: Double, st: BetFlow.State, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = rd()
    val t = st.selected
    val first = legs.minByOrNull { it.kickoffIso }?.kickoffIso
    AlertDialog(
        onDismissRequest = { if (!st.placing) onDismiss() },
        containerColor = c.card,
        title = { Text(if (st.reconfirmFrom != null) "The odds changed" else "Confirm your bet", color = c.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.reconfirmFrom != null) {
                    Text("The odds changed from ${BetErrors.odds(st.reconfirmFrom)} to ${BetErrors.odds(odds)}. Check the new price before you place the bet.", color = c.text)
                }
                legs.forEach { Text("${it.title}  ·  ${it.matchLabel}", color = c.text, fontSize = 14.sp) }
                Text("Odds ${BetErrors.odds(odds)}   Stake ${BetErrors.num(stake)}", color = c.text, fontWeight = FontWeight.Bold)
                Text("Returns if all win ${String.format(java.util.Locale.US, "€%,.2f", odds * stake)}", color = c.green, fontWeight = FontWeight.Bold)
                Text("Priced from the shared forecast.", color = c.muted, fontSize = 13.sp)
                first?.let { Text("You can cancel until ${kickoffLong(it)}, when the first match kicks off.", color = c.muted, fontSize = 13.sp) }
                Text(
                    when {
                        t == null -> "Only you can see this bet unless you share it."
                        legs.map { it.fixtureId }.distinct().size == 1 && first != null ->
                            "Other members of ${t.name} see this bet when the match kicks off (${kickoffLong(first)}). Until then they see only that you have placed a bet."
                        else -> "Other members of ${t.name} see each pick when its match kicks off. Until then they see only that you have placed a bet, and then only the picks that have started."
                    },
                    color = c.muted, fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !st.placing) {
                Text(if (st.placing) "Placing…" else if (st.reconfirmFrom != null) "Confirm at ${BetErrors.odds(odds)}" else "Confirm", color = c.green, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !st.placing) { Text(if (st.reconfirmFrom != null) "Back" else "Cancel", color = c.muted) } },
    )
}

@Composable
private fun Segment(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = rd()
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(18.dp)).background(if (on) c.green else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) c.onGreen else c.muted, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1) }
}

/** Before the server has priced the bet: the quotes multiplied, when every leg is in a different match and has a quote. */
@Composable
private fun CombinedQuote(legs: List<com.rk.betanalyst.v2.ServerLeg>) {
    val c = rd()
    val p = OddsText.combinedPreview(legs) ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Quotes multiplied", color = c.muted, fontSize = 13.sp)
        Text(BetErrors.odds(p), color = c.text, fontWeight = FontWeight.Bold)
    }
}
