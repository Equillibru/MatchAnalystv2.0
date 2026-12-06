package com.rk.betanalyst.ui.redesign

import com.rk.betanalyst.v2.InviteText
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.BetErrors
import com.rk.betanalyst.v2.BetFlow
import com.rk.betanalyst.v2.CorrectableBet
import com.rk.betanalyst.v2.CorrectionApi
import com.rk.betanalyst.v2.DeclutterText
import com.rk.betanalyst.v2.Invite
import com.rk.betanalyst.v2.InviteApi
import com.rk.betanalyst.v2.Res
import com.rk.betanalyst.v2.ServerTournament
import com.rk.betanalyst.v2.SessionStore
import com.rk.betanalyst.v2.TournamentFlow
import com.rk.betanalyst.v2.TournamentLimits
import com.rk.betanalyst.v2.TournamentSentences
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Server tournaments block of the Tournaments tab: create, join, and for each tournament the invite card and (creator only)
 * the settled bets that can be voided. The older tournaments on this phone stay below it, untouched.
 */
@Composable
fun ServerTournamentsSection(onCreate: () -> Unit, onJoin: () -> Unit, onOpenBuilder: () -> Unit = {}, onEdit: (String) -> Unit = {}) {
    val c = rd()
    val context = LocalContext.current
    val st by BetFlow.state.collectAsState()
    val me = remember { SessionStore(context).load()?.userId }
    LaunchedEffect(Unit) { BetFlow.loadTournaments(context) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("With friends", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (!st.signedIn && st.tournamentsLoaded) {
            Text("Sign in to create or join an invite-only tournament. Open your profile on the Matches tab.", color = c.muted, fontSize = 14.sp)
        } else {
            RdPrimaryButton("Create a tournament", onClick = onCreate)
            RdLink("Join with a code", onClick = onJoin)
            if (st.tournamentsLoaded && st.tournaments.isEmpty())
                Text("No tournaments yet. Create one, or join a friend's with their code.", color = c.muted, fontSize = 14.sp)
        }
        st.tournaments.forEach { t -> ServerTournamentCard(t, creator = me != null && t.creatorId == me, onOpenBuilder = onOpenBuilder, onEdit = onEdit) }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

@Composable
private fun ServerTournamentCard(t: ServerTournament, creator: Boolean, onOpenBuilder: () -> Unit, onEdit: (String) -> Unit = {}) {
    val c = rd()
    val context = LocalContext.current
    val flow by TournamentFlow.state.collectAsState()
    val inv = flow.invites[t.id]
    LaunchedEffect(t.id) { TournamentFlow.loadInvite(context, t.id) }
    val ends = runCatching { dayFmt.format(OffsetDateTime.parse(t.endsAt).atZoneSameInstant(ZoneId.systemDefault())) }.getOrNull()
    val status = DeclutterText.status(t.status, t.endsAt, System.currentTimeMillis())
    // The card: name, members, status and the code. Everything else is under Details.
    RdCard {
        Text(t.name, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(listOfNotNull(DeclutterText.members(t.memberCount), status).joinToString("  ·  "), color = c.muted, fontSize = 14.sp)
        val code = inv?.invite?.code
        when {
            code != null -> Text(code, color = c.text, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
            inv == null || !inv.loaded -> Text("Loading...", color = c.muted, fontSize = 14.sp)
            else -> Text(DeclutterText.NO_CODE_SHORT, color = c.muted, fontSize = 14.sp)
        }
        t.balance?.let { Text("Your balance  ${BetErrors.num(it)}", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        TournamentGlanceBlock(t)
        TournamentManageActions(t, creator, onEdit)
        TournamentFeedBlock(t, onOpenBuilder)
        RdMore(DeclutterText.DETAILS) {
            Text(
                "Invite-only" + (ends?.let { "  ·  ends $it" } ?: "") + if (creator) "  ·  you created it" else "",
                color = c.muted, fontSize = 13.sp,
            )
            InviteActions(t, creator)
            if (creator) CorrectionsBlock(t)
        }
    }
}

@Composable
private fun InviteActions(t: ServerTournament, creator: Boolean) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow by TournamentFlow.state.collectAsState()
    val inv = flow.invites[t.id]
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val code: Invite? = inv?.invite
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            inv == null || (!inv.loaded && inv.invite == null) -> Unit
            code != null -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    RdSecondaryButton(if (copied) "Copied" else "Copy code", onClick = { clipboard.setText(AnnotatedString(code.code)); copied = true }, modifier = Modifier.weight(1f))
                    RdSecondaryButton("Share link", onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, InviteApi.shareText(t.name, code)) }
                        context.startActivity(Intent.createChooser(send, "Share invite").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }, modifier = Modifier.weight(1f))
                }
                Text(InviteText.HELP, color = c.muted, fontSize = 13.sp)
                if (creator) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    RdLink("New code", onClick = { copied = false; scope.launch { TournamentFlow.createInvite(context, t.id, revokeOthers = true) } })
                    RdLink("Stop this code", onClick = { copied = false; scope.launch { TournamentFlow.revokeInvite(context, t.id, code) } })
                }
            }
            creator -> {
                Text(InviteText.NO_CODE_CREATOR, color = c.muted, fontSize = 14.sp)
                RdSecondaryButton("Make a code", onClick = { scope.launch { TournamentFlow.createInvite(context, t.id, revokeOthers = false) } }, enabled = !inv.busy)
            }
            else -> Text(InviteText.NO_CODE_MEMBER, color = c.muted, fontSize = 14.sp)
        }
        inv?.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun CorrectionsBlock(t: ServerTournament) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val flow by TournamentFlow.state.collectAsState()
    val cs = flow.corrections[t.id]
    var open by remember { mutableStateOf(false) }
    var voiding by remember { mutableStateOf<CorrectableBet?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RdLink(if (open) "Hide settled bets" else "Settled bets (creator tools)", onClick = {
            open = !open
            if (open) scope.launch { TournamentFlow.loadCorrectable(context, t.id) }
        })
        if (open) {
            notice?.let { Text(it, color = c.blue, fontSize = 14.sp) }
            when {
                cs == null || (cs.loading && cs.bets == null) -> Text("Loading...", color = c.muted, fontSize = 14.sp)
                cs.message != null && cs.bets == null -> Text(cs.message, color = c.text, fontSize = 14.sp)
                cs.bets.isNullOrEmpty() -> Text(InviteText.NONE_TO_CORRECT, color = c.muted, fontSize = 14.sp)
                else -> cs.bets.forEach { b -> CorrectableRow(b) { voiding = b } }
            }
        }
    }
    voiding?.let { b ->
        VoidDialog(
            bet = b,
            onDismiss = { voiding = null },
            onConfirm = { reason ->
                when (val r = TournamentFlow.voidBet(context, t.id, b, reason)) {
                    is Res.Ok -> { voiding = null; notice = "Bet voided. ${b.name ?: "The member"}'s stake was returned. All members can see the correction."; null }
                    is Res.Err -> r.message
                }
            },
        )
    }
}

@Composable
private fun CorrectableRow(b: CorrectableBet, onVoid: () -> Unit) {
    val c = rd()
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.rk.betanalyst.ui.profile.AvatarView(b.avatarId, com.rk.betanalyst.v2.AvatarCatalog.initials(b.name, null), 28.dp)
            Text(b.name ?: "Member", color = c.text, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (b.status == "won") "Won" else "Lost", color = c.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        b.legs.forEach { l -> Text("${legTitle(l.market, l.selection, l.line)}  ·  ${l.label}", color = c.muted, fontSize = 13.sp) }
        Text(
            "Stake ${BetErrors.num(b.stake)}" + (b.odds?.let { "   Odds ${BetErrors.odds(it)}" } ?: "") + "   Paid ${BetErrors.num(b.payout ?: 0.0)}",
            color = c.text, fontSize = 14.sp,
        )
        RdSecondaryButton("Void bet", onClick = onVoid, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun VoidDialog(bet: CorrectableBet, onDismiss: () -> Unit, onConfirm: suspend (String) -> String?) {
    val c = rd()
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val who = bet.name ?: "This member"
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = c.card,
        title = { Text("Void $who's bet?", color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(CorrectionApi.effectText(who, bet), color = c.text, fontSize = 14.sp)
                RdTextField(
                    reason, { reason = it.take(TournamentLimits.REASON_MAX); error = null }, InviteText.REASON_LABEL,
                    singleLine = false, minLines = 2, supporting = InviteText.REASON_HELP,
                )
                error?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && CorrectionApi.reasonProblem(reason) == null, onClick = {
                busy = true
                scope.launch { error = onConfirm(reason); busy = false }
            }) { Text(if (busy) "Voiding..." else "Void bet", color = c.green, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Keep bet", color = c.muted) } },
    )
}
