package com.rk.betanalyst.ui.common

import com.rk.betanalyst.core.Market
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

object Fmt {
    private val dateTimeFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.getDefault())
    private val dayFormat: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

    /** "$12.50", "-$3.00". */
    fun money(v: Double?): String {
        if (v == null || v.isNaN() || v.isInfinite()) return "—"
        val s = String.format(Locale.US, "%,.2f", abs(v))
        return if (v < 0) "-\$$s" else "\$$s"
    }

    fun signedMoney(v: Double): String = if (v > 0.0) "+" + money(v) else money(v)

    /** Whole percent: 0.724 -> "72%". */
    fun pct(p: Double?): String {
        if (p == null || p.isNaN() || p.isInfinite()) return "—"
        return "${(p * 100).roundToInt()}%"
    }

    fun odds(o: Double?): String {
        if (o == null || o.isNaN() || o.isInfinite()) return "—"
        return String.format(Locale.US, "%.2f", o)
    }

    /** "1 in 3.4" / "1 in 27". */
    fun oneIn(p: Double?): String {
        if (p == null || p.isNaN() || p <= 0.0) return "—"
        val n = 1.0 / p
        return if (n < 10.0) "1 in " + String.format(Locale.US, "%.1f", n) else "1 in ${n.roundToInt()}"
    }

    /** Kickoff / timestamps in the device time zone. */
    fun dateTime(epochMs: Long): String =
        dateTimeFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    fun day(epochMs: Long): String =
        dayFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    fun dayOf(d: LocalDate): String = dayFormat.format(d)

    private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

    fun time(epochMs: Long): String =
        timeFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    fun hhmm(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    /** Lenient number parser for text fields ("1,5", "$20"). */
    fun parseNum(s: String): Double? =
        s.trim().replace("$", "").replace(" ", "").replace(',', '.').toDoubleOrNull()

    /** Value for pre-filling an input field. */
    fun plain(v: Double?): String {
        if (v == null || v.isNaN() || v.isInfinite()) return ""
        return if (v == floor(v) && abs(v) < 1e12) v.toLong().toString()
        else String.format(Locale.US, "%.2f", v)
    }

    /** Signed whole percent with a real minus sign: 0.04 -> "+4%", -0.06 -> "−6%". */
    fun signedPct(v: Double?): String {
        if (v == null || v.isNaN() || v.isInfinite()) return "—"
        val r = (v * 100).roundToInt()
        return when {
            r > 0 -> "+$r%"
            r < 0 -> "\u2212${-r}%"
            else -> "0%"
        }
    }

    /** Percent with one decimal: 0.7353 -> "73.5%". */
    fun pct1(p: Double?): String {
        if (p == null || p.isNaN() || p.isInfinite()) return "—"
        return String.format(Locale.US, "%.1f%%", p * 100)
    }

    /** Readable provider name for a SettingsStore/ApiKeys key id. */
    fun provider(key: String): String = when (key.trim().lowercase()) {
        "footballdata", "football-data", "football_data", "footballdata.org" -> "football-data.org"
        "apifootball", "api-football", "api_football" -> "API-Football"
        "oddsapi", "odds-api", "odds_api", "theoddsapi" -> "The Odds API"
        "anthropic", "claude" -> "Claude (Anthropic)"
        else -> key
    }

    fun market(m: Market): String = when (m) {
        Market.MATCH_RESULT -> "Result"
        Market.DOUBLE_CHANCE -> "Double chance"
        Market.TOTAL_GOALS -> "Goals"
        Market.BTTS -> "BTTS"
        Market.TEAM_GOALS -> "Team goals"
        Market.CORNERS_TOTAL -> "Corners"
        Market.TEAM_CORNERS -> "Team corners"
        Market.CARDS_TOTAL -> "Cards"
        Market.TEAM_CARDS -> "Team cards"
        Market.TEAM_SHOTS_ON_TARGET -> "Team SOT"
        Market.PLAYER_SHOTS_ON_TARGET -> "Player SOT"
        Market.PLAYER_SCORE_OR_ASSIST -> "Score/assist"
        Market.TEAM_FOULS -> "Fouls"
        Market.GOALKEEPER_SAVES -> "GK saves"
    }
}
