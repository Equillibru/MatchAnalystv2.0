package com.rk.betanalyst.v2

import com.rk.betanalyst.ui.common.Speak
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure logic and wording of the dense Matches list (docs/v2/mobile/DENSITY.md): the Compact / Comfortable setting, grouping by day,
 * the one-line forecast summary and the layout fallback for large text. No Android classes, so it is unit tested on the JVM.
 */
enum class MatchDensity(val label: String, val blurb: String) {
    COMPACT("Compact", "One short row per match. Tap the forecast to see both."),
    COMFORTABLE("Comfortable", "A full card per match with both forecasts."),
    ;

    companion object {
        /** An unknown or missing saved value falls back to Compact (the default). */
        fun fromName(name: String?): MatchDensity = values().firstOrNull { it.name == name } ?: COMPACT
    }
}

/** Minimal key-value seam so persistence is testable without Android. */
interface StringKv {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

class MatchDensityPref(private val kv: StringKv) {
    fun load(): MatchDensity = MatchDensity.fromName(kv.get(KEY))
    fun save(d: MatchDensity) = kv.put(KEY, d.name)
    companion object { const val KEY = "match_density" }
}

data class DayGroup(val date: LocalDate?, val items: List<FixtureWithForecast>)

/** The shared forecast's most likely result, for the one-line summary. */
data class Favourite(val label: String, val percent: Int)

object MatchRowText {
    const val NO_FORECAST = "No forecast"
    const val UNDATED = "Date to be confirmed"
    const val SHOW_BOTH = "Show both forecasts"
    const val HIDE_BOTH = "Hide forecasts"
    const val OPEN_MATCH = "Open match"
    const val FILTER_LABEL = "Show matches for"

    private fun epoch(iso: String): Long? = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { null }
    private fun dayOf(iso: String, zone: ZoneId): LocalDate? =
        try { OffsetDateTime.parse(iso).atZoneSameInstant(zone).toLocalDate() } catch (e: Exception) { null }

    /** "15:00" in the phone's time zone; the day sits in the header. Unreadable input is returned as is. */
    fun time(iso: String, zone: ZoneId = ZoneId.systemDefault()): String = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
    } catch (e: Exception) { iso }

    /** Matches grouped by local day, days ascending, kickoff ascending inside a day; unreadable dates last. */
    fun byDay(list: List<FixtureWithForecast>, zone: ZoneId = ZoneId.systemDefault()): List<DayGroup> {
        val sorted = list.sortedWith(compareBy({ epoch(it.kickoffAt) ?: Long.MAX_VALUE }, { it.id }))
        val grouped = sorted.groupBy { dayOf(it.kickoffAt, zone) }
        val dated = grouped.keys.filterNotNull().sorted().map { DayGroup(it, grouped.getValue(it)) }
        val undated = grouped[null]?.let { listOf(DayGroup(null, it)) } ?: emptyList()
        return dated + undated
    }

    /** "Today", "Tomorrow", "Sat 22 Nov". */
    fun dayLabel(d: LocalDate?, today: LocalDate): String = when (d) {
        null -> UNDATED
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> d.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
    }

    fun count(n: Int): String = if (n == 1) "1 match" else "$n matches"

    /** Largest of home / draw / away; ties keep the order Home, Draw, Away. Null when nothing is known. */
    fun favourite(fc: SharedForecast?): Favourite? {
        if (fc == null) return null
        val parts = listOf("Home" to fc.home, "Draw" to fc.draw, "Away" to fc.away)
            .filter { it.second != null && !it.second!!.isNaN() }
        val best = parts.maxByOrNull { it.second!! } ?: return null
        return Favourite(best.first, (best.second!! * 100).roundToInt())
    }

    /** The favourite named for people: the team's name, or "Draw". Null when there is no forecast. */
    fun favouriteName(fc: SharedForecast?, home: String, away: String): String? = when (favourite(fc)?.label) {
        "Home" -> home
        "Away" -> away
        "Draw" -> "Draw"
        else -> null
    }

    /** Everything one compact row prints. Time, home and away are always present, so a row can never be only a forecast. */
    data class RowTexts(val time: String, val home: String, val away: String, val favouriteName: String?, val percent: String?)

    /** [withDate]: flat sorted list, where there is no day header, so the time reads "Sat 21 Nov 15:00". The time is always in it. */
    fun rowTexts(f: FixtureWithForecast, zone: ZoneId = ZoneId.systemDefault(), withDate: Boolean = false): RowTexts {
        val fav = favourite(f.forecast)
        return RowTexts(if (withDate) MatchSortLogic.dateTime(f.kickoffAt, zone) else time(f.kickoffAt, zone), f.homeName, f.awayName, favouriteName(f.forecast, f.homeName, f.awayName), fav?.let { "${it.percent}%" })
    }

    /** Width rules (dp): the forecast cell is fixed, the team column gets the rest and must keep at least [MIN_TEAM_DP]. */
    const val FORECAST_CELL_DP = 104
    const val TIME_DP = 44
    const val MIN_TEAM_DP = 100
    /** Flat sorted list: the left column also carries the date ("Sat 21 Nov" over "15:00"). */
    const val TIME_DP_FLAT = 64
    fun teamColumnDp(screenDp: Int, stacked: Boolean, flat: Boolean = false): Int =
        screenDp - 24 /* list padding */ - 16 /* row padding */ - (if (flat) TIME_DP_FLAT else TIME_DP) - 10 - (if (stacked) 0 else FORECAST_CELL_DP)

    /** "Home 52%". */
    fun favouriteText(fc: SharedForecast?): String = favourite(fc)?.let { "${it.label} ${it.percent}%" } ?: NO_FORECAST

    /** One sentence for TalkBack for the match part of a row (kickoff, teams, the summary). */
    fun spoken(f: FixtureWithForecast, time: String): String {
        val fav = favourite(f.forecast)
        val name = favouriteName(f.forecast, f.homeName, f.awayName)
        val sum = when {
            fav == null || name == null -> "No forecast yet"
            fav.label == "Draw" -> "Shared forecast: draw, ${fav.percent} percent"
            else -> "Shared forecast: $name to win, ${fav.percent} percent"
        }
        return Speak.join("${f.homeName} v ${f.awayName}", "kickoff $time", sum)
    }

    /** Text at or above this scale (or a very narrow screen) puts the forecast under the teams: taller rows, nothing clipped. */
    fun stackedForecast(fontScale: Float, widthDp: Int): Boolean = fontScale >= 1.3f || widthDp < 340
}
