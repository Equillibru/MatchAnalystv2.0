package com.rk.betanalyst.ui.common

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * M2: one spoken sentence per card for TalkBack. The visible fragments ("62%", "2.00", "Gap: +4 points") are read as
 * one stop with a sentence that ties them to the match. Pure text builders so they can be unit tested.
 */
object Speak {
    fun percent(p: Double?): String? =
        if (p == null || p.isNaN() || p.isInfinite()) null else "${(p * 100).roundToInt()} percent"

    fun odds(o: Double?): String? =
        if (o == null || o.isNaN() || o.isInfinite()) null else "odds ${Fmt.odds(o)}"

    fun gap(points: Int?): String? = when {
        points == null -> null
        points > 0 -> "gap plus $points ${if (points == 1) "point" else "points"}"
        points < 0 -> "gap minus ${abs(points)} ${if (abs(points) == 1) "point" else "points"}"
        else -> "gap zero points"
    }

    /** Parts joined by commas; blanks and nulls dropped. */
    fun join(vararg parts: String?): String = parts.filter { !it.isNullOrBlank() }.joinToString(", ")

    /** "Arsenal v Chelsea, home win, odds 2.00, model chance 62 percent, gap plus 12 points". */
    fun pick(match: String, pick: String, odds: Double?, modelP: Double?, gapPoints: Int?): String =
        join(match, pick, odds(odds), percent(modelP)?.let { "model chance $it" }, gap(gapPoints))
}

/** Replaces the visible fragments of a group with one sentence for screen readers. Use only on non-interactive groups. */
fun Modifier.speak(text: String): Modifier = clearAndSetSemantics { contentDescription = text }

/** Merges a group into one stop without replacing its text. */
fun Modifier.oneStop(): Modifier = semantics(mergeDescendants = true) {}
