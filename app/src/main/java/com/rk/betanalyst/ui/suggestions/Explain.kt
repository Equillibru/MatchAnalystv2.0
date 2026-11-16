package com.rk.betanalyst.ui.suggestions

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.ui.common.NeutralText
import com.rk.betanalyst.ui.theme.LocalBetColors

// ---------------- text helpers (pure) ----------------

private val URL_REGEX = Regex("""https?://[^\s)\]>"',]+""")

fun urlsIn(text: String): List<String> = URL_REGEX.findAll(text).map { it.value.trimEnd('.', ';', ':') }.toList()

fun withoutUrls(text: String): String =
    URL_REGEX.replace(text, "").replace(Regex("""\(\s*\)|\[\s*]"""), "").replace(Regex("""\s{2,}"""), " ").trim().trimEnd(':', '—', '-').trim()

fun isNewsLine(line: String): Boolean = line.trimStart().startsWith("News:", ignoreCase = true)

/** Plain-word meaning of engine flag codes. */
fun flagText(code: String): String? = when {
    code == "COACH_CHANGE" -> "A team changed coach recently (rule: skip within 14 days)."
    code == "DERBY" -> "Derby: form counts for less, results are less predictable."
    code == "LOW_INFO" -> "Little reliable data on this match: estimate is rougher."
    code == "DRAW_RISK" -> "A draw is a real possibility here."
    code == "WEAK_FAVOURITE" -> "The favourite is only slightly stronger."
    code == "MISSING_KEY_PLAYERS" -> "Key players are missing."
    code == "AI_ADJ" -> "Probability adjusted by news research."
    code == "BELOW_BREAK_EVEN" -> "The model's chance is below the chance the bookmaker's price implies."
    code == "DEAD_RUBBER" -> "Little at stake for at least one team (dead rubber)."
    code == "MOTIVATION_HOME" -> "Home team has extra motivation."
    code == "MOTIVATION_AWAY" -> "Away team has extra motivation."
    code.startsWith("MOTIVATION_") -> "Motivation factor: " + code.removePrefix("MOTIVATION_").lowercase().replace('_', ' ') + "."
    else -> null
}

private val FLAG_REGEX = Regex("""\b(BELOW_BREAK_EVEN|COACH_CHANGE|DERBY|LOW_INFO|DRAW_RISK|WEAK_FAVOURITE|MISSING_KEY_PLAYERS|AI_ADJ|DEAD_RUBBER|MOTIVATION_[A-Z_]+)\b""")

fun flagsIn(lines: List<String>): List<String> =
    lines.flatMap { l -> FLAG_REGEX.findAll(l).map { it.value }.toList() }.distinct()

/** All flag codes of a pick: the v1.3 Selection.flags field plus codes found in older reason/risk text. */
fun flagsOf(sel: Selection): List<String> = (sel.flags + flagsIn(sel.reasons + sel.risks)).distinct()

/** True when the engine marked the pick below break-even (flag or risk text), or its own EV is negative. */
fun isWeakPick(sel: Selection): Boolean {
    if ("BELOW_BREAK_EVEN" in flagsOf(sel)) return true
    val o = sel.odds ?: return false
    return o > 1.0 && sel.modelProbability * o - 1.0 < 0.0
}

/** Notes that explain a builder (expected value / rationale), matched by title, tier or same-game wording. */
fun builderNotes(b: Builder, notes: List<String>): List<String> {
    val explains = Regex("""\bEV\b|expected value|rationale|why|value""", RegexOption.IGNORE_CASE)
    return notes.filter { n ->
        val aboutIt = when {
            b.title.isNotBlank() && n.contains(b.title, ignoreCase = true) -> true
            b.tier != null -> Regex("""\b${b.tier?.name ?: "-"}\b""", RegexOption.IGNORE_CASE).containsMatchIn(n) &&
                (n.contains("multi", ignoreCase = true) || n.contains("builder", ignoreCase = true))
            else -> n.contains("same-game", ignoreCase = true) || n.contains("same game", ignoreCase = true) ||
                n.contains("SGB", ignoreCase = false)
        }
        aboutIt && explains.containsMatchIn(n)
    }
}

/** Leg-level EV / rationale lines (reasons mentioning EV or expected value). */
fun legRationale(b: Builder): List<String> {
    val ev = Regex("""\bEV\b|expected value|rationale""", RegexOption.IGNORE_CASE)
    return b.legs.flatMap { leg -> leg.reasons.filter { ev.containsMatchIn(it) }.map { "${leg.pick}: $it" } }.distinct()
}

fun isResearchNote(n: String): Boolean {
    val l = n.lowercase()
    return l.startsWith("research") || l.contains("researched") || l.contains("web search") ||
        l.contains("spend") || l.contains("news research") || l.startsWith("ai ") || urlsIn(n).isNotEmpty()
}

// ---------------- composables ----------------

@Composable
fun LinkChips(urls: List<String>) {
    if (urls.isEmpty()) return
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(start = 22.dp)) {
        urls.distinct().forEach { url ->
            val host = Uri.parse(url).host?.removePrefix("www.") ?: url
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        // no browser: ignore
                    }
                }.padding(vertical = 3.dp),
            ) {
                Icon(Icons.Filled.Link, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    host,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One explanation line: icon/prefix, text without raw URLs, then tappable source links. */
@Composable
fun ExplainLine(text: String, prefix: String, prefixColor: Color, news: Boolean = false) {
    val bc = LocalBetColors.current
    val clean = NeutralText.clean(if (news) withoutUrls(text).removePrefix("News:").removePrefix("news:").trim() else withoutUrls(text))
    Column(Modifier.padding(vertical = 2.dp)) {
        Row {
            if (news) {
                Icon(Icons.Filled.Newspaper, contentDescription = "News", tint = bc.accent, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                Spacer(Modifier.width(4.dp))
            } else {
                Text(prefix, color = prefixColor, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(18.dp))
            }
            Text(
                clean.ifEmpty { text },
                style = MaterialTheme.typography.bodyMedium,
                color = if (news) bc.accent else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (news) FontWeight.Medium else FontWeight.Normal,
            )
        }
        LinkChips(urlsIn(text))
    }
}

/** News lines first (amber, newspaper icon), then the short reason list. */
@Composable
fun ReasonsBlock(sel: Selection) {
    val news = sel.reasons.filter { isNewsLine(it) }
    news.forEach { ExplainLine(it, "", Color.Unspecified, news = true) }
}

/** Expandable "Why this pick": reasons, risks and flags in plain words. */
@Composable
fun WhyThisPick(sel: Selection, title: String = "Why this pick") {
    var open by rememberSaveable(sel.fixtureId + sel.pick) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val reasons = sel.reasons.filter { !isNewsLine(it) }
    val flags = flagsOf(sel)
    Column {
        HorizontalDivider(color = cs.outlineVariant)
        Row(
            modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$title (${reasons.size + sel.risks.size + flags.size})",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = if (open) "Hide" else "Show")
        }
        if (open) {
            if (reasons.isNotEmpty()) {
                Text("For", style = MaterialTheme.typography.labelLarge, color = LocalBetColors.current.win)
                reasons.forEach { ExplainLine(it, "+", LocalBetColors.current.win) }
            }
            if (sel.risks.isNotEmpty()) {
                Text("Against", style = MaterialTheme.typography.labelLarge, color = LocalBetColors.current.loss, modifier = Modifier.padding(top = 4.dp))
                sel.risks.forEach { ExplainLine(it, "–", LocalBetColors.current.loss) }
            }
            if (flags.isNotEmpty()) {
                Text("Flags", style = MaterialTheme.typography.labelLarge, color = cs.tertiary, modifier = Modifier.padding(top = 4.dp))
                flags.forEach { f -> ExplainLine(flagText(f) ?: f, "!", cs.tertiary) }
            }
            if (reasons.isEmpty() && sel.risks.isEmpty() && flags.isEmpty()) {
                Text("No details given for this pick.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

/** Builder EV + rationale, from notes and leg reasons. */
@Composable
fun BuilderRationale(b: Builder, notes: List<String>) {
    val lines = (builderNotes(b, notes) + legRationale(b)).distinct()
    val newsLegs = b.legs.flatMap { leg -> leg.reasons.filter { isNewsLine(it) }.map { leg.matchLabel to it } }
    if (lines.isEmpty() && newsLegs.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (lines.isNotEmpty()) {
            Text("Rationale", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            lines.forEach { ExplainLine(it, "›", MaterialTheme.colorScheme.primary) }
        }
        newsLegs.distinctBy { it.second }.forEach { (_, line) -> ExplainLine(line, "", Color.Unspecified, news = true) }
    }
}

/** Notes card body: research notes first (with sources), then other notes. */
@Composable
fun NotesBlock(notes: List<String>) {
    val research = notes.filter { isResearchNote(it) }
    val other = notes.filter { !isResearchNote(it) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (research.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.TravelExplore, contentDescription = null, tint = LocalBetColors.current.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("News research", style = MaterialTheme.typography.labelLarge, color = LocalBetColors.current.accent)
            }
            research.forEach { ExplainLine(it, "•", LocalBetColors.current.accent) }
        }
        if (other.isNotEmpty()) {
            if (research.isNotEmpty()) Spacer(Modifier.width(4.dp))
            other.forEach { ExplainLine(it, "•", MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
