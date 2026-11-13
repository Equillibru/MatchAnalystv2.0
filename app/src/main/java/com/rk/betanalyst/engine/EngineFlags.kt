package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Selection

/**
 * Flag codes written to MatchAnalysis.flags (and copied into SettledSelection.flags by whoever settles).
 * Plain strings so the UI and the AI layer can show/forward them without depending on an enum.
 */
object EngineFlags {
    const val COACH_CHANGE = "COACH_CHANGE"               // hard rule: excluded
    const val DERBY = "DERBY"                             // hard rule: excluded
    const val LOW_INFO = "LOW_INFO"
    const val WEAK_FAVOURITE = "WEAK_FAVOURITE"
    const val DRAW_RISK = "DRAW_RISK"
    const val MISSING_KEY_PLAYERS = "MISSING_KEY_PLAYERS"
    const val NEUTRAL_VENUE = "NEUTRAL_VENUE"
    /** AI news research nudged at least one probability of this match (and, per selection, see selectionFlags). */
    const val AI_ADJ = "AI_ADJ"
    const val MOTIVATION_HOME = "MOTIVATION_HOME"
    const val MOTIVATION_AWAY = "MOTIVATION_AWAY"
    const val DEAD_RUBBER = "DEAD_RUBBER"
    const val BELOW_BREAK_EVEN = "BELOW_BREAK_EVEN"         // v1.3: model probability x odds < 1 (negative expected value)

    /** Reason lines that come from AI news adjustments start with this prefix. */
    const val NEWS_PREFIX = "News: "

    /** Calibration map key holding all AI-adjusted selections (any market). */
    const val AI_CAL_ALL = "AI_ADJ:ALL"

    /** Calibration map key for AI-adjusted selections of one market, e.g. "AI_ADJ:DOUBLE_CHANCE". */
    fun aiCalibrationKey(marketName: String): String = "AI_ADJ:$marketName"

    /*
     * Result flags. The settlement code (work/ package) should add ONE of these to each
     * SettledSelection.flags when it knows the final score, so the learner can tell whether a
     * straight-win pick lost to a draw. Without them draw inflation is simply not adjusted.
     */
    const val RESULT_HOME = "RESULT_HOME"
    const val RESULT_DRAW = "RESULT_DRAW"
    const val RESULT_AWAY = "RESULT_AWAY"

    /** Days within which a coach change excludes a match. */
    const val COACH_CHANGE_DAYS = 14L

    /**
     * Flags the settlement code should copy into SettledSelection.flags for this selection
     * (in addition to one RESULT_* flag): AI_ADJ when this selection was moved by an AI news adjustment.
     */
    fun selectionFlags(s: Selection): List<String> =
        if (s.reasons.any { it.startsWith(NEWS_PREFIX) }) listOf(AI_ADJ) else emptyList()

    fun describe(flag: String): String = when (flag) {
        COACH_CHANGE -> "a coach was changed in the last $COACH_CHANGE_DAYS days (hard rule: skip)"
        DERBY -> "derby / rivalry match (hard rule: skip)"
        LOW_INFO -> "limited data (few recent matches or no bookmaker odds)"
        WEAK_FAVOURITE -> "no clear favourite"
        DRAW_RISK -> "high draw probability"
        MISSING_KEY_PLAYERS -> "3 or more players missing"
        NEUTRAL_VENUE -> "neutral venue (no home advantage applied)"
        AI_ADJ -> "probabilities nudged by AI news research"
        MOTIVATION_HOME -> "home team has a lot at stake"
        MOTIVATION_AWAY -> "away team has a lot at stake"
        DEAD_RUBBER -> "little or nothing at stake"
        else -> flag
    }
}
