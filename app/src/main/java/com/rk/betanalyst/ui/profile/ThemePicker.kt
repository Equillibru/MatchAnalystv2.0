package com.rk.betanalyst.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.ui.redesign.rd
import com.rk.betanalyst.ui.theme.AppThemes
import com.rk.betanalyst.ui.theme.ThemeId
import com.rk.betanalyst.ui.theme.ThemeSpec
import com.rk.betanalyst.ui.theme.ThemeStore
import com.rk.betanalyst.v2.ProfileText

/**
 * Profile > Theme, compact (owner request 18 Nov): ONE row `Theme: Midnight` with a small swatch. A tap opens a sheet with the
 * swatches, three to a row, grouped Dark, Light, Warm, then Follow phone; one tap applies and saves (on this phone only) and closes.
 */
@Composable
fun ThemeRow(onOpen: () -> Unit) {
    val c = rd()
    val chosen by ThemeStore.id.collectAsState()
    Row(
        Modifier.fillMaxWidth().heightIn(min = ProfileText.THEME_ROW.dp).clip(RoundedCornerShape(14.dp)).background(c.card)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = ProfileText.themeRowSpoken(chosen.label) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Swatch(chosen, Modifier.width(44.dp))
        Text(ProfileText.themeRow(chosen.label), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = c.muted)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThemeSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = rd()
    val chosen by ThemeStore.id.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(ProfileText.THEME_SHEET_TITLE, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            val ids = AppThemes.groups.flatMap { it.second } + ThemeId.FOLLOW
            ids.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { id -> Tile(id, id == chosen, Modifier.weight(1f)) { ThemeStore.set(context, id); onDismiss() } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text(ProfileText.THEME_NOTE, color = c.muted, fontSize = 13.sp)
        }
    }
}

/** A small tile: the palette strip over the theme name. Grows with large text; the name wraps instead of being cut. */
@Composable
private fun Tile(id: ThemeId, on: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val c = rd()
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.heightIn(min = 56.dp).clip(shape).background(c.inner)
            .border(if (on) 3.dp else 1.dp, if (on) c.green else c.line, shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onPick)
            .semantics { contentDescription = "${id.label}. ${id.blurb}" }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Swatch(id, Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(id.label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
            if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = c.green, modifier = Modifier.size(14.dp))
        }
    }
}

/** Five blocks: background, card, text, Shared forecast colour, My model colour. "Follow phone" shows Pitch over Daylight. */
@Composable
private fun Swatch(id: ThemeId, modifier: Modifier) {
    if (id == ThemeId.FOLLOW) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) { Strip(AppThemes.pitch, 9); Strip(AppThemes.daylight, 9) }
    } else Strip(AppThemes.resolve(id, true), 18)
}

@Composable
private fun Strip(t: ThemeSpec, h: Int) {
    Row(Modifier.fillMaxWidth().height(h.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Color(t.line), RoundedCornerShape(6.dp))) {
        listOf(t.bg, t.card, t.text, t.accent, t.accent2).forEach { col -> Box(Modifier.weight(1f).height(h.dp).background(Color(col))) }
    }
}
