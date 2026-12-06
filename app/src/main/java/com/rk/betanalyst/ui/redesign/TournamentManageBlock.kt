package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.Res
import com.rk.betanalyst.v2.ServerTournament
import com.rk.betanalyst.v2.TournamentFlow
import com.rk.betanalyst.v2.TournamentManage
import kotlinx.coroutines.launch

/**
 * The Manage row of a server tournament card (0009): the creator gets Edit and Delete, a member gets Leave. Delete and Leave ask
 * first and say what happens; when the server would refuse (an open bet, others have bet) the dialog says why instead.
 */
@Composable
fun TournamentManageActions(t: ServerTournament, creator: Boolean, onEdit: (String) -> Unit) {
    val c = rd()
    val actions = TournamentManage.actions(t, creator)
    if (actions.isEmpty()) return
    var asking by remember(t.id) { mutableStateOf<TournamentManage.Action?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEach { a ->
                val label = when (a) {
                    TournamentManage.Action.EDIT -> TournamentManage.EDIT
                    TournamentManage.Action.DELETE -> TournamentManage.DELETE
                    TournamentManage.Action.LEAVE -> TournamentManage.LEAVE
                }
                RdSecondaryButton(label, onClick = { if (a == TournamentManage.Action.EDIT) onEdit(t.id) else asking = a }, modifier = Modifier.weight(1f))
            }
        }
        if (creator && t.hasBets == true) Text(TournamentManage.LOCKED_NOTE, color = c.muted, fontSize = 12.sp)
    }
    asking?.let { a -> RemoveDialog(t, a) { asking = null } }
}

@Composable
private fun RemoveDialog(t: ServerTournament, action: TournamentManage.Action, onDone: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val leaving = action == TournamentManage.Action.LEAVE
    val blocked = if (leaving) TournamentManage.leaveBlocked(t) else TournamentManage.deleteBlocked(t)
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        containerColor = c.card,
        title = { Text(if (leaving) TournamentManage.leaveTitle(t) else TournamentManage.deleteTitle(t), color = c.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(blocked ?: if (leaving) TournamentManage.LEAVE_TEXT else TournamentManage.deleteText(t), color = c.text, fontSize = 14.sp)
                error?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        },
        confirmButton = {
            if (blocked == null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    when (val r = TournamentFlow.remove(context, t, action)) {
                        is Res.Ok -> onDone()
                        is Res.Err -> { error = r.message; busy = false }
                    }
                }
            }) {
                Text(
                    when {
                        busy && leaving -> "Leaving..."
                        busy -> "Deleting..."
                        leaving -> "Leave tournament"
                        else -> "Delete tournament"
                    },
                    color = c.green, fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text(if (blocked == null) "Keep it" else "OK", color = c.muted) } },
    )
}
