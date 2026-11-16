@file:OptIn(ExperimentalLayoutApi::class)

package com.rk.betanalyst.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.core.BetStatus
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Tier
import com.rk.betanalyst.ui.theme.LocalBetColors

/** The one card style used everywhere. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = container)
    if (onClick != null) {
        Card(onClick = onClick, colors = colors, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    } else {
        Card(colors = colors, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    }
}

@Composable
fun Pill(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(50),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

/** Probability chip: whole percent, one neutral colour everywhere (S5). */
@Composable
fun ProbChip(p: Double?, modifier: Modifier = Modifier, suffix: String = "") {
    val cs = MaterialTheme.colorScheme
    Pill(Fmt.pct(p) + suffix, cs.secondaryContainer, cs.onSecondaryContainer, modifier)
}

@Composable
fun StatusPill(status: BetStatus) {
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    when (status) {
        BetStatus.PENDING -> Pill("Pending", cs.secondaryContainer, cs.onSecondaryContainer)
        BetStatus.WON -> Pill("Won", bc.high, bc.onHigh)
        BetStatus.LOST -> Pill("Lost", cs.errorContainer, cs.onErrorContainer)
        BetStatus.VOID -> Pill("Void", cs.surfaceVariant, cs.onSurfaceVariant)
        BetStatus.CASHED_OUT -> Pill("Cashed out", bc.mid, bc.onMid)
    }
}

@Composable
fun TierPill(tier: Tier?) {
    val cs = MaterialTheme.colorScheme
    val bc = LocalBetColors.current
    when (tier) {
        Tier.LOW -> Pill("LOW risk", bc.high, bc.onHigh)
        Tier.MEDIUM -> Pill("MEDIUM", bc.mid, bc.onMid)
        Tier.HIGH -> Pill("HIGH risk", cs.errorContainer, cs.onErrorContainer)
        null -> Pill("Same game", cs.secondaryContainer, cs.onSecondaryContainer)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

/** Numbered header for the three suggestion parts. */
@Composable
fun PartHeader(number: Int, title: String, subtitle: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(30.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)) {}
            Text(
                number.toString(),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun KeyValue(label: String, value: String, modifier: Modifier = Modifier, strong: Boolean = false) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.End,
        )
    }
}

/** Big number with a small caption underneath. */
@Composable
fun Stat(value: String, caption: String, modifier: Modifier = Modifier, valueColor: Color = Color.Unspecified) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Bullets(items: List<String>, prefix: String = "•", color: Color = Color.Unspecified) {
    Column {
        items.forEach { line ->
            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                Text(prefix, color = color, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(16.dp))
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    decimal: Boolean = true,
    supportingText: String? = null,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        isError = isError,
        supportingText = if (supportingText != null) {
            { Text(supportingText) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** Simple error card with one optional action. */
@Composable
fun ErrorCard(message: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    AppCard(container = MaterialTheme.colorScheme.errorContainer) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/**
 * Detailed, copyable error. Shows the full text, a "Copy error" button, and for a missing API key
 * an "Open Settings" button naming the provider.
 */
@Composable
fun DetailedErrorCard(
    title: String,
    message: String,
    missingKey: String? = null,
    onOpenSettings: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    val provider = missingKey?.let { Fmt.provider(it) }
    val fullText = buildString {
        append(title)
        append('\n')
        append(message)
        if (provider != null) append("\nMissing key: ").append(provider)
    }
    AppCard(container = MaterialTheme.colorScheme.errorContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        if (provider != null) {
            Text(
                "Add your $provider key in Settings.",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
        SelectionContainer {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if ((provider != null || message.contains("key", ignoreCase = true)) && onOpenSettings != null) {
                Button(onClick = onOpenSettings) { Text("Open Settings") }
            }
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(fullText)) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy error")
            }
            if (onDismiss != null) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(36.dp))
                }
            }
        }
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

// ---------------- v1.3: expected value ----------------

/**
 * Expected value per unit staked: p × odds − 1. Null unless both a probability and a real price above 1.0
 * are known (fair odds give EV 0 by definition, so they are never used here).
 */
fun expectedValue(p: Double?, odds: Double?): Double? {
    if (p == null || odds == null || p.isNaN() || odds.isNaN() || odds <= 1.0) return null
    return p * odds - 1.0
}

/** EV of a builder, only when every leg has a bookmaker price (otherwise combinedOdds contains fair prices). */
fun builderValue(b: Builder): Double? =
    if (b.legs.isNotEmpty() && b.legs.all { it.odds != null }) expectedValue(b.combinedProbability, b.combinedOdds) else null

/** A builder's gap needs a price on every leg (otherwise the combined odds contain fair prices). */
fun builderGapPoints(b: Builder): Int? =
    if (b.legs.isNotEmpty() && b.legs.all { it.odds != null }) Fmt.gapPoints(b.combinedProbability, b.combinedOdds) else null

/**
 * "Gap: +4 points" in normal text colour with a "?" that opens a plain explanation (M1, owner decision D1a).
 * No verdict, no colour for good or bad. Nothing when the gap is unknown.
 */
@Composable
fun GapLine(points: Int?, odds: Double?, modifier: Modifier = Modifier) {
    if (points == null) return
    var help by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Text(
            Fmt.gapText(points),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        IconButton(onClick = { help = true }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = "What does the gap mean?")
        }
    }
    if (help) GapHelpDialog(odds) { help = false }
}

@Composable
fun GapHelpDialog(odds: Double?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("What the gap means") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "The gap is the model's chance minus the chance the bookmaker's price implies, in percentage points. " +
                        "It shows how far the two estimates are apart. It is not a recommendation, and either estimate can be wrong.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "The bookmaker's price is the odds. A price of 1 divided by the chance pays back what you stake and no more" +
                        (if (odds != null && odds > 1.0) ": at these odds that chance is ${Fmt.impliedPct(odds)}." else "."),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("A positive gap means the model gives a higher chance than the price implies; a negative gap, a lower one.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
