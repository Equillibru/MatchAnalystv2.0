package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.Speak
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.roundToInt

/** Pure wording for the match card (POLISH_PLAN M5, mockup 1). No Android imports so it is unit tested. */
object MatchCardText {
    private fun parse(iso: String?): Long? = try {
        if (iso == null) null else OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    } catch (e: Exception) { null }

    /** "Kickoff in 1 day", "Kickoff in 3 hours", "Kickoff in 20 minutes", "Kickoff soon", "Kicked off". */
    fun kickoffIn(nowMs: Long, kickoffIso: String): String {
        val k = parse(kickoffIso) ?: return ""
        val mins = Duration.ofMillis(k - nowMs).toMinutes()
        return when {
            mins < 0 -> "Kicked off"
            mins < 2 -> "Kickoff soon"
            mins < 60 -> "Kickoff in $mins minutes"
            mins < 48 * 60 -> {
                val h = (mins / 60.0).roundToInt()
                if (mins >= 24 * 60 && mins < 36 * 60) "Kickoff in 1 day" else "Kickoff in $h ${if (h == 1) "hour" else "hours"}"
            }
            else -> {
                val d = (mins / (24 * 60.0)).roundToInt()
                "Kickoff in $d days"
            }
        }
    }

    /** "Odds updated 12 min ago", "Odds updated 3 hours ago", "No bookmaker odds yet". */
    fun oddsAge(nowMs: Long, odds: ServerOdds?): String {
        val seen = parse(odds?.lastSeenAt ?: odds?.fetchedAt) ?: return "No bookmaker odds yet"
        val mins = Duration.ofMillis(nowMs - seen).toMinutes().coerceAtLeast(0)
        return when {
            mins < 1 -> "Odds updated just now"
            mins < 60 -> "Odds updated $mins min ago"
            mins < 48 * 60 -> {
                val h = (mins / 60.0).roundToInt()
                "Odds updated $h ${if (h == 1) "hour" else "hours"} ago"
            }
            else -> "Odds updated ${(mins / (24 * 60.0)).roundToInt()} days ago"
        }
    }

    /** "Home win pays 2.10" from the server's market odds row, or null. */
    fun homePays(odds: ServerOdds?): String? = odds?.home?.takeIf { it > 1.0 }?.let { "Home win pays ${Fmt.odds(it)}" }

    /** Three letters for the placeholder badge ("Arsenal FC" -> "ARS"). Real badges need image URLs (M6). */
    fun initials(name: String): String {
        val letters = name.filter { it.isLetter() }
        return if (letters.isEmpty()) "?" else letters.take(3).uppercase()
    }

    /** One sentence for TalkBack covering the whole card. */
    fun spoken(f: FixtureWithForecast, shared: SharedForecast, mine: MlProbs?): String {
        fun triple(h: Double?, d: Double?, a: Double?) =
            "home ${Speak.percent(h) ?: "unknown"}, draw ${Speak.percent(d) ?: "unknown"}, away ${Speak.percent(a) ?: "unknown"}"
        val sh = "Shared forecast: " + triple(shared.home, shared.draw, shared.away)
        val my = if (mine != null) "My model: " + triple(mine.home, mine.draw, mine.away) else null
        return Speak.join("${f.homeName} v ${f.awayName}", f.competition, sh, my)
    }
}
