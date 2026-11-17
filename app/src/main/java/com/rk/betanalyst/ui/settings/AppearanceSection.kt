package com.rk.betanalyst.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.theme.AppThemes
import com.rk.betanalyst.ui.theme.ThemeId
import com.rk.betanalyst.ui.theme.ThemeSpec
import com.rk.betanalyst.ui.theme.ThemeStore

/** Settings > Appearance: themes grouped Dark / Light / Warm, each with a swatch strip. Applies at once; stored on this phone only. */
@Composable
fun AppearanceSection() {
    val context = LocalContext.current
    val chosen by ThemeStore.id.collectAsState()
    SectionHeader("Appearance")
    Text(
        "Choose how the app looks. Stored on this phone only.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppThemes.groups.forEach { (group, ids) ->
            Text(
                group.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            ids.forEach { id -> ThemeRow(id, id == chosen) { ThemeStore.set(context, id) } }
        }
        Text(
            "Automatic", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        ThemeRow(ThemeId.FOLLOW, ThemeId.FOLLOW == chosen) { ThemeStore.set(context, ThemeId.FOLLOW) }
    }
}

@Composable
private fun ThemeRow(id: ThemeId, on: Boolean, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .selectable(selected = on, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = on, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(id.label, style = MaterialTheme.typography.titleSmall)
            Text(id.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (id == ThemeId.FOLLOW) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Swatch(AppThemes.pitch); Swatch(AppThemes.daylight)
            }
        } else {
            Swatch(AppThemes.resolve(id, true))
        }
    }
}

/** Five blocks: background, card, text, Shared forecast colour, My model colour. */
@Composable
private fun Swatch(t: ThemeSpec) {
    Row(Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, Color(t.line), RoundedCornerShape(6.dp))) {
        listOf(t.bg, t.card, t.text, t.accent, t.accent2).forEach { c ->
            Box(Modifier.size(width = 16.dp, height = 14.dp).background(Color(c)))
        }
    }
}
