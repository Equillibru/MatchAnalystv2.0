package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Palette and small building blocks of the 17 Nov redesign (docs/v2/ux/redesign/README.md).
 * Dark values are the mockup's; the light set keeps the same roles for phones in light mode.
 */
@Immutable
class RdColors(
    val bg: Color, val card: Color, val inner: Color, val line: Color, val text: Color, val muted: Color,
    val green: Color, val blue: Color, val onGreen: Color, val nav: Color,
)

private val RdDark = RdColors(
    bg = Color(0xFF0B100D), card = Color(0xFF151D18), inner = Color(0xFF1C2620), line = Color(0xFF2A372F),
    text = Color(0xFFE9F1EB), muted = Color(0xFFA3B5A9), green = Color(0xFF22C55E), blue = Color(0xFF8FB8FF),
    onGreen = Color(0xFF06210F), nav = Color(0xFF0F1612),
)
private val RdLight = RdColors(
    bg = Color(0xFFF4F8F5), card = Color(0xFFFFFFFF), inner = Color(0xFFE8F0EA), line = Color(0xFFD0DDD3),
    text = Color(0xFF101A13), muted = Color(0xFF55665B), green = Color(0xFF15803D), blue = Color(0xFF2559B8),
    onGreen = Color(0xFFFFFFFF), nav = Color(0xFFFFFFFF),
)

@Composable
fun rd(): RdColors = if (isSystemInDarkTheme()) RdDark else RdLight

private val badgePalette = listOf(0xFF2F4A3A, 0xFF3B4A66, 0xFF7A4E2F, 0xFF5A3B66, 0xFF2F5A58).map { Color(it) }

/** Placeholder badge: initials on a colour taken from the name (real badges need image URLs, M6). */
@Composable
fun TeamBadge(name: String, size: Int = 28, fontSp: Int = 11) {
    val letters = name.filter { it.isLetter() }.take(3).uppercase().ifEmpty { "?" }
    val c = badgePalette[(name.hashCode() and 0x7fffffff) % badgePalette.size]
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(c),
        contentAlignment = Alignment.Center,
    ) { Text(letters, color = Color.White, fontSize = fontSp.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** 24sp title, 13sp muted subtitle, optional trailing content (the profile avatar). */
@Composable
fun ScreenHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val c = rd()
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (subtitle != null) Text(subtitle, color = c.muted, fontSize = 13.sp, maxLines = 2)
        }
        trailing()
    }
}

/** The account circle: initials, 44dp touch target. */
@Composable
fun AvatarButton(initials: String, onClick: () -> Unit) {
    val c = rd()
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color(0xFF2F4A3A))
            .semantics { contentDescription = "Your account"; role = androidx.compose.ui.semantics.Role.Button }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(initials, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
}

/** Three shares of ONE bar: home full, draw 55%, away 30% opacity (mockup). Weights are the probabilities. */
@Composable
fun StackedBar(home: Double?, draw: Double?, away: Double?, color: Color, modifier: Modifier = Modifier) {
    fun w(p: Double?) = ((p ?: 0.0).coerceIn(0.0, 1.0).toFloat()).coerceAtLeast(0.02f)
    Row(
        modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.weight(w(home)).height(8.dp).background(color))
        Box(Modifier.weight(w(draw)).height(8.dp).background(color).alpha(0.55f))
        Box(Modifier.weight(w(away)).height(8.dp).background(color).alpha(0.3f))
    }
}

fun pctText(p: Double?): String = if (p == null || p.isNaN()) "-" else "${(p * 100).roundToInt()}%"

/** "Home 23%   Draw 24%   Away 53%" with the numbers in bold. */
@Composable
fun PercentRow(home: Double?, draw: Double?, away: Double?, sizeSp: Int, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("Home" to home, "Draw" to draw, "Away" to away).forEach { (l, p) ->
            androidx.compose.material3.Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append("$l ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold))
                    append(pctText(p))
                    pop()
                },
                color = color, fontSize = sizeSp.sp,
            )
        }
    }
}

/** One forecast: coloured title, muted sub-label, one stacked bar, three percentages under it. */
@Composable
fun ForecastBlock(
    title: String, subLabel: String, accent: Color,
    home: Double?, draw: Double?, away: Double?,
    big: Boolean, onInfo: (() -> Unit)? = null,
) {
    val c = rd()
    val spoken = "$title. Home ${pctText(home)}, draw ${pctText(draw)}, away ${pctText(away)}"
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().let { if (onInfo != null) it.clickable(onClick = onInfo) else it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("  ", fontSize = 12.sp)
            Text(subLabel, color = c.muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (onInfo != null) Text("ⓘ", color = c.muted, fontSize = 14.sp)
        }
        StackedBar(home, draw, away, accent)
        PercentRow(home, draw, away, if (big) 15 else 14, c.text)
    }
}

/** Primary button: green pill, 52dp. */
@Composable
fun RdPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = rd()
    Box(
        modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp))
            .background(if (enabled) c.green else c.line)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) c.onGreen else c.muted, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
}

/** Small filled chip used for the filters. */
@Composable
fun RdChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = rd()
    Box(
        Modifier.height(44.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) c.green else c.inner)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (selected) c.onGreen else c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
