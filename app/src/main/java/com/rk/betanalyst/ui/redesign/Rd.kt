package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.rk.betanalyst.ui.theme.AppThemes
import com.rk.betanalyst.ui.theme.ThemeSpec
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
    /** Accent role: Shared forecast, primary buttons, selected tab. */
    val green: Color,
    /** Second role: My model (always a different lightness from [green]). */
    val blue: Color,
    val onGreen: Color, val nav: Color,
    val badges: List<Color>, val onBadge: Color, val dark: Boolean,
)

fun ThemeSpec.toRd(): RdColors = RdColors(
    bg = Color(bg), card = Color(card), inner = Color(inner), line = Color(line), text = Color(text), muted = Color(muted),
    green = Color(accent), blue = Color(accent2), onGreen = Color(onAccent), nav = Color(nav),
    badges = badges.map { Color(it) }, onBadge = Color(onBadge), dark = dark,
)

val LocalRd = staticCompositionLocalOf { AppThemes.pitch.toRd() }

/** The colours of the current theme. Every redesigned screen reads its colours from here and nowhere else. */
@Composable
fun rd(): RdColors = LocalRd.current

/**
 * Club badge or national flag (M6). [imageUrl] is teams.image_url from the server; football-data crests may be SVG
 * (decoded by coil-svg, set up in BetAnalystApp). While loading, when the address is missing and when loading fails,
 * the initials circle is shown. The image is decorative: the team name is always next to it and spoken with the card.
 */
@Composable
fun TeamBadge(name: String, size: Int = 28, fontSp: Int = 11, imageUrl: String? = null) {
    // One fixed slot: the crest and the initials circle occupy exactly the same square, so rows do not shift when an image arrives.
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        if (imageUrl.isNullOrBlank()) { InitialsBadge(name, size, fontSp); return@Box }
        coil.compose.SubcomposeAsyncImage(
            model = imageUrl,
            contentDescription = null,
            modifier = Modifier.size(size.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            loading = { InitialsBadge(name, size, fontSp) },
            error = { InitialsBadge(name, size, fontSp) },
        )
    }
}

/** The initials circle: the fallback for every badge. Text scales with the circle so 3 letters never touch its edge. */
@Composable
fun InitialsBadge(name: String, size: Int = 28, fontSp: Int = 11) {
    val letters = badgeLetters(name)
    val pal = rd()
    val c = pal.badges[(name.hashCode() and 0x7fffffff) % pal.badges.size]
    val sp = (if (letters.length >= 3) fontSp * 0.9f else fontSp.toFloat())
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(c),
        contentAlignment = Alignment.Center,
    ) { Text(letters, color = pal.onBadge, fontSize = sp.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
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

/**
 * The account circle in the title row: the chosen preset avatar when signed in (preset 1, the default, shows initials),
 * otherwise the initials passed in. 44dp touch target. Opens the profile screen.
 */
@Composable
fun AvatarButton(initials: String, onClick: () -> Unit) {
    val p by com.rk.betanalyst.v2.ProfileStore.state.collectAsState()
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .semantics { contentDescription = "Your profile, themes and settings"; role = androidx.compose.ui.semantics.Role.Button }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val photo by com.rk.betanalyst.v2.LocalPhotoStore.bitmap.collectAsState()
        com.rk.betanalyst.ui.profile.AvatarView(
            if (p.signedIn) p.avatarId else com.rk.betanalyst.v2.AvatarCatalog.DEFAULT_ID,
            if (p.signedIn && p.displayName != null) p.initials else initials,
            44.dp,
            photo = if (p.signedIn) photo else null,
        )
    }
}

/** Three shares of ONE bar: home full, draw 55%, away 30% opacity (mockup). Weights are the probabilities. */
@Composable
fun StackedBar(home: Double?, draw: Double?, away: Double?, color: Color, modifier: Modifier = Modifier, barHeight: androidx.compose.ui.unit.Dp = 8.dp) {
    fun w(p: Double?) = ((p ?: 0.0).coerceIn(0.0, 1.0).toFloat()).coerceAtLeast(0.02f)
    Row(
        modifier.fillMaxWidth().height(barHeight).clip(RoundedCornerShape(4.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.weight(w(home)).height(barHeight).background(color))
        Box(Modifier.weight(w(draw)).height(barHeight).background(color).alpha(0.55f))
        Box(Modifier.weight(w(away)).height(barHeight).background(color).alpha(0.3f))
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
