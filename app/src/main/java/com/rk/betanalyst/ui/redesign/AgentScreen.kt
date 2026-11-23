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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.v2.AgentData
import com.rk.betanalyst.v2.AgentFlow
import com.rk.betanalyst.v2.AgentItem
import com.rk.betanalyst.v2.ServerBetStore
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Agent tab: ask the predictive agent to scan a competition or a match. It answers in words and with bet cards (single-match or
 * multi-match bet builders) that go into the bet slip with one tap. Numbers on a card are the Shared forecast; the server prices
 * the slip and checks the tournament rules.
 */
@Composable
fun AgentScreen(container: AppContainer, onOpenBuilder: () -> Unit, onOpenSettings: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by AgentFlow.state.collectAsState()
    val slip by ServerBetStore.legs.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val hasKey = remember { AgentFlow.hasKey(container) }
    val listState = rememberLazyListState()
    val send: (String) -> Unit = { text ->
        if (text.isNotBlank() && !st.running) {
            input = ""
            scope.launch { AgentFlow.send(context, container, text) }
        }
    }
    LaunchedEffect(st.items.size, st.running) {
        val n = st.items.size + (if (st.running) 1 else 0)
        if (n > 0) listState.animateScrollToItem(n)
    }

    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        ScreenHeader("Agent", "Scans matches and builds bets for you") {
            if (st.items.isNotEmpty() && !st.running) {
                Text(
                    "New chat", color = c.green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable { AgentFlow.clear() }
                        .padding(horizontal = 8.dp, vertical = 14.dp).semantics { role = Role.Button },
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "intro") { Intro(hasKey, onOpenSettings, onPick = send, showChips = st.items.isEmpty() && !st.running) }
            items(st.items, key = { it.id }) { item ->
                when (item) {
                    is AgentItem.User -> Bubble(item.text, mine = true)
                    is AgentItem.Agent -> Bubble(item.text, mine = false)
                    is AgentItem.Status -> Text(item.text, color = if (item.isError) c.text else c.muted, fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (item.isError) c.card else c.bg).padding(10.dp))
                    is AgentItem.Bet -> BetCard(item.proposal, slip.map { it.key }.toSet(), onAdd = { AgentFlow.addToSlip(item.proposal) }, onOpenBuilder = onOpenBuilder)
                }
            }
            if (st.running) item(key = "running") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(4.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = c.green, strokeWidth = 2.dp)
                    Text(st.step ?: "Working…", color = c.muted, fontSize = 14.sp)
                }
            }
        }
        if (st.chatCostUsd > 0) {
            Text(
                "This chat ≈ ${String.format(Locale.US, "$%.3f", st.chatCostUsd)} of Claude use (estimate). Virtual money only.",
                color = c.muted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedTextField(
                value = input, onValueChange = { input = it.take(600) },
                placeholder = { Text("e.g. Scan Serie A this weekend", color = c.muted) },
                enabled = hasKey, maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send(input) }),
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = c.text, unfocusedTextColor = c.text, focusedBorderColor = c.green, unfocusedBorderColor = c.line,
                    cursorColor = c.green, disabledBorderColor = c.line, disabledTextColor = c.muted,
                ),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (input.isNotBlank() && !st.running && hasKey) c.green else c.inner)
                    .clickable(enabled = input.isNotBlank() && !st.running && hasKey) { send(input) }
                    .semantics { contentDescription = "Send"; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null,
                    tint = if (input.isNotBlank() && !st.running && hasKey) c.onGreen else c.muted)
            }
        }
    }
}

@Composable
private fun Intro(hasKey: Boolean, onOpenSettings: () -> Unit, onPick: (String) -> Unit, showChips: Boolean) {
    val c = rd()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Ask me to scan a competition or one match. I suggest a single-match bet builder (several picks in one match) or a " +
                "multi-match bet builder, using the Shared forecast and bookmaker quotes. Tap Add to slip on a bet you like; " +
                "the server prices it and checks your tournament's rules.",
            color = c.muted, fontSize = 14.sp,
        )
        if (!hasKey) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("The agent uses Claude. Add your Anthropic key in Settings to start (paid per use, a few cents per question).", color = c.text, fontSize = 14.sp)
                RdPrimaryButton("Open Settings", onOpenSettings)
            }
        } else if (showChips) {
            AgentFlow.SUGGESTIONS.forEach { s ->
                Text(
                    s, color = c.text, fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(c.inner)
                        .clickable { onPick(s) }.padding(horizontal = 14.dp, vertical = 12.dp).semantics { role = Role.Button },
                )
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    val c = rd()
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            text, color = if (mine) c.onGreen else c.text, fontSize = 15.sp,
            modifier = Modifier.widthIn(max = 320.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp))
                .background(if (mine) c.green else c.card).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun BetCard(p: AgentData.Proposal, inSlip: Set<String>, onAdd: () -> Unit, onOpenBuilder: () -> Unit) {
    val c = rd()
    val added = p.legs.all { it.leg.key in inSlip }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(p.title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(p.kind.label + (p.risk?.let { "  ·  $it risk" } ?: ""), color = c.muted, fontSize = 12.sp)
            }
        }
        p.legs.forEach { l ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.inner).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TeamBadge(l.fixture.homeName, size = 22, fontSp = 9, imageUrl = l.fixture.homeImage)
                    TeamBadge(l.fixture.awayName, size = 22, fontSp = 9, imageUrl = l.fixture.awayImage)
                }
                Column(Modifier.weight(1f)) {
                    Text(l.row.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${l.fixture.homeName} v ${l.fixture.awayName}  ·  ${kickoffShort(l.fixture.kickoffAt)}", color = c.muted, fontSize = 12.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(AgentData.pct(l.row.probability), color = c.green, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    l.row.odds?.let { Text(AgentData.odds(it), color = c.muted, fontSize = 12.sp) }
                }
            }
        }
        Text(AgentData.summary(p), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (p.reasoning.isNotEmpty()) Text(p.reasoning, color = c.muted, fontSize = 13.sp)
        if (added) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("In your bet slip", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                RdSecondaryButton("Open bet slip", onOpenBuilder)
            }
        } else {
            RdPrimaryButton("Add to slip", onAdd)
        }
    }
}
