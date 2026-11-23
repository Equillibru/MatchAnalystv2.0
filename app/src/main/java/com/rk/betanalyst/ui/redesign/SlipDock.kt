package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.v2.OddsText
import com.rk.betanalyst.v2.ServerBetStore
import com.rk.betanalyst.v2.SlipDockText

/**
 * The bet slip, docked above the bottom menu on every screen (option A, owner's choice 23 Nov). Hidden when the slip is empty
 * and on the full bet slip itself. Tap: a panel with every pick (remove each), the combined odds, Clear and Open bet slip.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlipDock(onOpenBuilder: () -> Unit) {
    val c = rd()
    val legs by ServerBetStore.legs.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    val s = SlipDockText.collapsed(legs)
    if (s == null) return

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp)).background(c.card).border(1.dp, c.green, RoundedCornerShape(16.dp))
            .clickable { open = true }
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = s.spoken }
            .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(14.dp)).background(c.green), contentAlignment = Alignment.Center) {
            Text(s.badge, color = c.onGreen, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(s.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.subtitle, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(s.odds, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = c.muted)
    }

    if (open) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { open = false }, sheetState = state, containerColor = c.card) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Your bet · ${if (legs.size == 1) "1 pick" else "${legs.size} picks"}", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                legs.forEach { l ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.inner).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(l.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("${l.matchLabel}  ·  ${kickoffShort(l.kickoffIso)}", color = c.muted, fontSize = 12.sp)
                        }
                        Text(OddsText.legQuote(l.odds) ?: "-", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Box(
                            Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable { if (legs.size == 1) open = false; ServerBetStore.remove(l.key) }
                                .semantics { contentDescription = "Remove ${l.title}"; role = Role.Button },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, contentDescription = null, tint = c.muted) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(SlipDockText.combinedLine(legs), color = c.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(SlipDockText.odds(OddsText.combinedPreview(legs)), color = c.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RdSecondaryButton("Clear", onClick = { ServerBetStore.clear(); open = false }, modifier = Modifier.weight(1f))
                    RdPrimaryButton("Open bet slip", onClick = { open = false; onOpenBuilder() }, modifier = Modifier.weight(2f))
                }
            }
        }
    }
}
