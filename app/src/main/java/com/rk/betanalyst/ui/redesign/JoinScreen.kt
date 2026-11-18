package com.rk.betanalyst.ui.redesign

import com.rk.betanalyst.v2.DeclutterText
import com.rk.betanalyst.v2.JoinText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.InviteApi
import com.rk.betanalyst.v2.InvitePreview
import com.rk.betanalyst.v2.JoinLink
import com.rk.betanalyst.v2.Res
import com.rk.betanalyst.v2.TournamentFlow
import com.rk.betanalyst.v2.TournamentSentences
import kotlinx.coroutines.launch
import java.time.ZoneId

/** Join by code or by link (FLOWS 5.2, 5.3): find, read the rules, then join. Nothing is joined without the second tap. */
@Composable
fun JoinScreen(onClose: () -> Unit, onJoined: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by JoinLink.code.collectAsState()
    var code by rememberSaveable { mutableStateOf(link ?: "") }
    var preview by remember { mutableStateOf<InvitePreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }

    fun find() {
        if (busy) return
        busy = true; error = null; preview = null
        scope.launch {
            when (val r = TournamentFlow.preview(context, code)) {
                is Res.Ok -> preview = r.value
                is Res.Err -> error = r.message
            }
            busy = false
        }
    }
    // An invite link opens this screen with the code filled in: show the rules at once, join only on the second tap.
    LaunchedEffect(link) { link?.let { code = it; find() } }

    fun finish() { JoinLink.set(null); onJoined() }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        RdFormHeader("Join a tournament", "Invite-only  ·  virtual money", onClose = { JoinLink.set(null); onClose() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (preview == null) Text(JoinText.INTRO, color = c.muted, fontSize = 14.sp)
            RdTextField(code, { code = it.take(24); error = null; preview = null }, "Invite code")
            error?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            preview?.let { p ->
                RdCard(heading = p.name) {
                    val by = p.creatorName?.let { "Created by $it" } ?: "Created by a member"
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.rk.betanalyst.ui.profile.AvatarView(p.creatorAvatarId, com.rk.betanalyst.v2.AvatarCatalog.initials(p.creatorName, null), 28.dp)
                        Text("$by  ·  ${p.memberCount} ${if (p.memberCount == 1) "member" else "members"}", color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                    if (p.alreadyMember) Text(JoinText.alreadyIn(p.name), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    else Text("You start with ${TournamentSentences.amount(p.startingBalance)} of virtual money.", color = c.text, fontSize = 15.sp)
                }
                RdMore(DeclutterText.JOIN_RULES) {
                    TournamentSentences.fromPreview(p, zone).forEach { Text(it, color = c.text, fontSize = 14.sp) }
                    if (!p.alreadyMember) Text("These rules cannot change.", color = c.muted, fontSize = 13.sp)
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val p = preview
            if (p == null) {
                RdPrimaryButton(if (busy) "Looking..." else "Find", enabled = !busy && InviteApi.normalizeCode(code).length >= 4, onClick = { find() })
            } else if (p.alreadyMember) {
                RdPrimaryButton("Open ${p.name}", onClick = { scope.launch { TournamentFlow.join(context, code); finish() } })
            } else {
                RdPrimaryButton(if (busy) "Joining..." else "Join ${p.name}", enabled = !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        val e = TournamentFlow.join(context, code)
                        busy = false
                        if (e == null) finish() else { error = e; preview = null }
                    }
                })
            }
        }
    }
}
