package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.NewsInsight
import com.rk.betanalyst.core.ProviderPrediction
import com.rk.betanalyst.core.StandingsContext
import com.rk.betanalyst.core.TeamNews

/** Motivation flags and sentences from standings + AI motivation text. Never changes numbers. */
data class Motivation(
    val flags: List<String>,
    val homeLines: List<String>,
    val awayLines: List<String>,
    val risks: List<String>,
)

/**
 * Helpers for the extra MatchInput context: merging AI news into team news, provider prediction blend,
 * and standings-based motivation.
 */
object MatchContext {

    /**
     * Weight of the provider prediction (e.g. API-Football /predictions) in the 1X2 blend:
     * p = (1 - 0.10) * (market/model blend) + 0.10 * provider. Constant because LearnedParams has no field
     * for it (contract change needed to learn it).
     */
    const val PROVIDER_WEIGHT = 0.10

    /** Union of missing players (case-insensitive), most recent coach change, union of notes. */
    fun mergeNews(base: TeamNews?, extra: TeamNews?): TeamNews? {
        if (extra == null) return base
        if (base == null) return extra
        val missing = mutableListOf<String>()
        for (n in base.missingPlayers + extra.missingPlayers) {
            val t = n.trim()
            if (t.isEmpty()) continue
            if (missing.none { it.equals(t, ignoreCase = true) }) missing.add(t)
        }
        val a = base.coachChangedAt
        val b = extra.coachChangedAt
        val coach = if (a == null) b else if (b == null) a else maxOf(a, b)
        return base.copy(missingPlayers = missing, coachChangedAt = coach, notes = (base.notes + extra.notes).distinct())
    }

    fun homeNews(base: TeamNews?, insight: NewsInsight?): TeamNews? = mergeNews(base, insight?.homeNews)

    fun awayNews(base: TeamNews?, insight: NewsInsight?): TeamNews? = mergeNews(base, insight?.awayNews)

    /** Provider 1X2 normalised to sum 1 (accepts 0..1 or percentages), or null when incomplete. */
    fun providerTriplet(p: ProviderPrediction?): DoubleArray? {
        if (p == null) return null
        val h = p.pHome ?: return null
        val d = p.pDraw ?: return null
        val a = p.pAway ?: return null
        if (h < 0.0 || d < 0.0 || a < 0.0) return null
        val s = h + d + a
        if (s <= 0.0) return null
        return doubleArrayOf(h / s, d / s, a / s)
    }

    private val DEAD_WORDS = listOf("dead rubber", "nothing to play for", "nothing at stake", "already decided", "meaningless")
    private val NEED_WORDS = listOf("need", "must win", "must-win", "relegation", "title race", "qualif", "survival", "promotion", "top spot")

    /**
     * Rules (documented, no numeric effect):
     *  - DEAD_RUBBER when the standings note or the AI motivation text says so (dead rubber, nothing at stake ...).
     *  - MOTIVATION_HOME/AWAY when the team is in the top 3 or bottom 3 of a table of >= 6 teams, or the text names
     *    the team together with a need word (need, must win, relegation, qualification, title race ...).
     */
    fun motivation(f: Fixture, standings: StandingsContext?, insight: NewsInsight?): Motivation {
        val flags = mutableListOf<String>()
        val homeLines = mutableListOf<String>()
        val awayLines = mutableListOf<String>()
        val risks = mutableListOf<String>()
        val note = standings?.note?.trim().orEmpty()
        val mot = insight?.motivation?.trim().orEmpty()
        val text = ("$note $mot").lowercase()
        val homeName = f.home.name
        val awayName = f.away.name

        if (DEAD_WORDS.any { text.contains(it) }) {
            flags.add(EngineFlags.DEAD_RUBBER)
            val src = if (mot.isNotEmpty()) mot else note
            risks.add("DEAD_RUBBER: little at stake ($src) — rotation and low intensity are possible.")
        }
        val size = standings?.groupSize
        val homeTable = tableNeed(standings?.homePosition, size)
        val awayTable = tableNeed(standings?.awayPosition, size)
        val homeText = text.contains(homeName.lowercase()) && NEED_WORDS.any { text.contains(it) }
        val awayText = text.contains(awayName.lowercase()) && NEED_WORDS.any { text.contains(it) }
        if (!flags.contains(EngineFlags.DEAD_RUBBER)) {
            if (homeTable || homeText) {
                flags.add(EngineFlags.MOTIVATION_HOME)
                homeLines.add("MOTIVATION_HOME: " + describe(homeName, standings?.homePosition, size, standings?.homePoints, mot))
            }
            if (awayTable || awayText) {
                flags.add(EngineFlags.MOTIVATION_AWAY)
                awayLines.add("MOTIVATION_AWAY: " + describe(awayName, standings?.awayPosition, size, standings?.awayPoints, mot))
            }
        }
        return Motivation(flags, homeLines, awayLines, risks)
    }

    private fun tableNeed(pos: Int?, size: Int?): Boolean {
        if (pos == null || size == null || size < 6) return false
        return pos <= 3 || pos >= size - 2
    }

    private fun describe(name: String, pos: Int?, size: Int?, points: Int?, mot: String): String {
        val parts = mutableListOf<String>()
        if (pos != null && size != null) {
            val pts = if (points != null) ", $points pts" else ""
            parts.add("$name are ${ordinal(pos)} of $size$pts — a result matters for them")
        } else {
            parts.add("$name have a lot at stake")
        }
        if (mot.isNotEmpty()) parts.add("($mot)")
        return parts.joinToString(" ") + " (context only, no probability change)."
    }

    fun ordinal(n: Int): String {
        val mod100 = n % 100
        val suffix = if (mod100 in 11..13) "th" else when (n % 10) {
            1 -> "st"
            2 -> "nd"
            3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }
}
