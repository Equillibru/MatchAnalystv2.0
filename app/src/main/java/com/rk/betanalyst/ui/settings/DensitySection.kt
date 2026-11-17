package com.rk.betanalyst.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.ui.common.SectionHeader
import com.rk.betanalyst.ui.redesign.MatchDensityStore
import com.rk.betanalyst.v2.MatchDensity

/** Settings > Match list: Compact (default) or Comfortable. Applies at once; stored on this phone only. */
@Composable
fun DensitySection() {
    val context = LocalContext.current
    remember { MatchDensityStore.init(context) }
    val chosen by MatchDensityStore.id.collectAsState()
    SectionHeader("Match list")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MatchDensity.values().forEach { d ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(selected = d == chosen, role = Role.RadioButton) { MatchDensityStore.set(context, d) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = d == chosen, onClick = null)
                Column(Modifier.weight(1f)) {
                    Text(d.label, style = MaterialTheme.typography.titleSmall)
                    Text(d.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
