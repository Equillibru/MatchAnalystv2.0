package com.rk.betanalyst.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.ui.common.AppCard
import com.rk.betanalyst.ui.theme.LocalBetColors

/** Severity of one diagnostics line, from its "OK:" / "WARN:" / "FAIL:" / "INFO:" prefix. */
internal enum class DiagLevel { FAIL, WARN, OK, INFO, OTHER }

internal fun diagLevel(line: String): DiagLevel {
    val t = line.trimStart()
    return when {
        t.startsWith("FAIL:") -> DiagLevel.FAIL
        t.startsWith("WARN:") -> DiagLevel.WARN
        t.startsWith("OK:") -> DiagLevel.OK
        t.startsWith("INFO:") -> DiagLevel.INFO
        else -> DiagLevel.OTHER
    }
}

/** Section by keywords in the line (format owned by work/ScanDiagnostics; unknown lines go to "Other"). */
internal fun diagSection(line: String): String {
    val l = line.lowercase()
    return when {
        l.contains("quota") -> "Quotas"
        l.contains("claude") || l.contains("research") || l.contains("spend") || l.contains("budget") ||
            l.contains("anthropic") -> "Claude and AI research"
        l.contains(" key") -> "API keys"
        l.contains("tournament") -> "Tournament"
        l.contains("fixture") || l.contains("competition") || l.contains("searches") || l.contains(" — ") ->
            "Fixtures and competitions"
        l.contains("notification") || l.contains("battery") || l.contains("schedule") -> "Phone and schedules"
        else -> "Other"
    }
}

private val SECTION_ORDER = listOf(
    "API keys", "Tournament", "Fixtures and competitions", "Quotas", "Claude and AI research", "Phone and schedules", "Other",
)

/** Grouped, collapsible diagnostics with a summary line and "Copy report" (copies the raw lines). */
@Composable
fun DiagnosticsReport(lines: List<String>) {
    val clipboard = LocalClipboardManager.current
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    val counts = lines.groupingBy { diagLevel(it) }.eachCount()
    val groups = lines.groupBy { diagSection(it) }
    val ordered = SECTION_ORDER.mapNotNull { name -> groups[name]?.let { name to it } } +
        groups.filterKeys { it !in SECTION_ORDER }.toList()

    AppCard {
        val fail = counts[DiagLevel.FAIL] ?: 0
        val warn = counts[DiagLevel.WARN] ?: 0
        val ok = counts[DiagLevel.OK] ?: 0
        val info = counts[DiagLevel.INFO] ?: 0
        Text(
            when {
                fail > 0 -> "$fail problem${if (fail == 1) "" else "s"} to fix"
                warn > 0 -> "Working, with $warn warning${if (warn == 1) "" else "s"}"
                else -> "All checks passed"
            },
            style = MaterialTheme.typography.titleMedium,
            color = when {
                fail > 0 -> bc.loss
                warn > 0 -> bc.accent
                else -> bc.win
            },
        )
        Text(
            "$ok OK, $warn warnings, $fail failed, $info info",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ordered.forEach { (name, sectionLines) ->
            HorizontalDivider(color = cs.outlineVariant)
            DiagSection(name, sectionLines)
        }
        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(lines.joinToString("\n"))) }) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Copy report")
        }
    }
}

@Composable
private fun DiagSection(name: String, lines: List<String>) {
    val bc = LocalBetColors.current
    val cs = MaterialTheme.colorScheme
    val fail = lines.count { diagLevel(it) == DiagLevel.FAIL }
    val warn = lines.count { diagLevel(it) == DiagLevel.WARN }
    var open by rememberSaveable(name) { mutableStateOf(fail > 0) }
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        fail > 0 -> "$fail failed" + if (warn > 0) ", $warn warnings" else ""
                        warn > 0 -> "$warn warning${if (warn == 1) "" else "s"}"
                        else -> "${lines.size} check${if (lines.size == 1) "" else "s"}, all fine"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        fail > 0 -> bc.loss
                        warn > 0 -> bc.accent
                        else -> cs.onSurfaceVariant
                    },
                )
            }
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) "Hide" else "Show")
        }
        if (open) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                    lines.forEach { line ->
                        val level = diagLevel(line)
                        val color: Color = when (level) {
                            DiagLevel.OK -> bc.win
                            DiagLevel.WARN -> bc.accent
                            DiagLevel.FAIL -> bc.loss
                            DiagLevel.INFO -> cs.onSurfaceVariant
                            DiagLevel.OTHER -> cs.onSurface
                        }
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (level == DiagLevel.FAIL) FontWeight.Bold else FontWeight.Normal,
                            color = color,
                        )
                    }
                }
            }
        }
    }
}
