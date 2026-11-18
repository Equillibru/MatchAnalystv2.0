package com.rk.betanalyst.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.ui.redesign.rd
import com.rk.betanalyst.ui.theme.AppThemes
import com.rk.betanalyst.ui.theme.ThemeId
import com.rk.betanalyst.ui.theme.ThemeSpec
import com.rk.betanalyst.ui.theme.ThemeStore

/**
 * Profile > Theme: swatch tiles grouped Dark / Light / Warm / Automatic, two to a row. One tap applies and saves (on this phone
 * only). Each tile previews its own palette: background, card, text, Shared forecast colour and My model colour. Labels wrap
 * at large font sizes; the tile grows, nothing is cut.
 */
@Composable
fun ThemePicker() {
    val context = LocalContext.current
    val c = rd()
    val chosen by ThemeStore.id.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppThemes.groups.forEach { (group, ids) ->
            GroupLabel(group.label)
            TileRows(ids, chosen) { ThemeStore.set(context, it) }
        }
        GroupLabel("Automatic")
        TileRows(listOf(ThemeId.FOLLOW), chosen) { ThemeStore.set(context, it) }
        Text("Stored on this phone only.", color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(text, color = rd().muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun TileRows(ids: List<ThemeId>, chosen: ThemeId, onPick: (ThemeId) -> Unit) {
    ids.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { id -> ThemeTile(id, id == chosen, Modifier.weight(1f)) { onPick(id) } }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ThemeTile(id: ThemeId, on: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val c = rd()
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.heightIn(min = 72.dp).clip(shape).background(c.card)
            .border(if (on) 3.dp else 1.dp, if (on) c.green else c.line, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onPick)
            .semantics { contentDescription = "${id.label}. ${id.blurb}" }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (id == ThemeId.FOLLOW) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Strip(AppThemes.pitch); Strip(AppThemes.daylight) }
        } else {
            Strip(AppThemes.resolve(id, true))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(id.label, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
            if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = c.green, modifier = Modifier.size(18.dp))
        }
    }
}

/** Five blocks: background, card, text, Shared forecast colour, My model colour. */
@Composable
private fun Strip(t: ThemeSpec) {
    Row(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, Color(t.line), RoundedCornerShape(8.dp))) {
        listOf(t.bg, t.card, t.text, t.accent, t.accent2).forEach { col ->
            Box(Modifier.weight(1f).height(26.dp).background(Color(col)))
        }
    }
}
