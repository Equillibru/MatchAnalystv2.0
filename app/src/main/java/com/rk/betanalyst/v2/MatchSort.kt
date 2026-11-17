package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Sorting of the Matches list by forecast percentage (docs/v2/mobile/SORTING.md). Pure Kotlin, unit tested on the JVM.
 *
 * Both forecasts are only read here. My model numbers come from the phone (the [MlProbs] lookup) and are never sent anywhere;
 * sorting is a local re-ordering of the list that is already loaded, so it makes no network call.
 */
enum class SortSource { KICKOFF, SHARED, MY_MODEL }

/** Which number is ranked: the favourite's (largest of the three) or one fixed outcome. */
enum class SortOutcome(val menuLabel: String) {
    FAVOURITE("Strongest favourite"),
    HOME("Home win"),
    DRAW("Draw"),
    AWAY("Away win"),
}

data class MatchSort(val source: SortSource = SortSource.KICKOFF, val outcome: SortOutcome = SortOutcome.FAVOURITE) {
    val isDefault: Boolean get() = source == SortSource.KICKOFF

    /** Saved form: "KICKOFF" or "SHARED:HOME". */
    fun encode(): String = if (isDefault) SortSource.KICKOFF.name else "${source.name}:${outcome.name}"

    companion object {
        val DEFAULT = MatchSort()
        val ALL: List<MatchSort> = listOf(DEFAULT) +
            listOf(SortSource.SHARED, SortSource.MY_MODEL).flatMap { s -> SortOutcome.values().map { MatchSort(s, it) } }

        /** Unknown, empty or damaged saved values fall back to kickoff order. */
        fun decode(s: String?): MatchSort {
            if (s == null) return DEFAULT
            val parts = s.split(':')
            val src = SortSource.values().firstOrNull { it.name == parts[0] } ?: return DEFAULT
            if (src == SortSource.KICKOFF) return DEFAULT
            val out = SortOutcome.values().firstOrNull { it.name == parts.getOrNull(1) } ?: SortOutcome.FAVOURITE
            return MatchSort(src, out)
        }
    }
}

/** Remembers the chosen sort on this phone only, through the same key-value seam as the density setting. */
class MatchSortPref(private val kv: StringKv) {
    fun load(): MatchSort = MatchSort.decode(kv.get(KEY))
    fun save(s: MatchSort) = kv.put(KEY, s.encode())
    companion object { const val KEY = "match_sort" }
}

/** Three probabilities of one forecast; any may be missing. */
data class Probs3(val home: Double?, val draw: Double?, val away: Double?)

/** What one row shows for the ranked number: "Arsenal" / "Draw" over "58%". */
data class SortedValue(val name: String, val percent: Int)

object MatchSortLogic {
    const val NA_MY_MODEL = "My model n/a"
    const val NAME_KICKOFF = "Kickoff time (default)"
    const val BACK_TO_KICKOFF = "Kickoff order"
    const val MENU_SHARED = "Shared forecast"
    const val MENU_MY_MODEL = "My model"
    const val SORT_WORD = "Sort"

    private fun ok(p: Double?): Double? = if (p == null || p.isNaN()) null else p

    fun shared(f: FixtureWithForecast): Probs3? = f.forecast?.let { Probs3(it.home, it.draw, it.away) }
    fun mine(p: MlProbs?): Probs3? = p?.let { Probs3(it.home, it.draw, it.away) }

    /** The ranked number as shown (whole percent), or null when this forecast cannot be ranked. Never invented. */
    fun value(p: Probs3?, outcome: SortOutcome, home: String, away: String): SortedValue? {
        if (p == null) return null
        val h = ok(p.home); val d = ok(p.draw); val a = ok(p.away)
        fun pc(x: Double) = (x * 100).roundToInt()
        return when (outcome) {
            SortOutcome.HOME -> h?.let { SortedValue(home, pc(it)) }
            SortOutcome.DRAW -> d?.let { SortedValue("Draw", pc(it)) }
            SortOutcome.AWAY -> a?.let { SortedValue(away, pc(it)) }
            SortOutcome.FAVOURITE -> {
                // Ties keep the order Home, Draw, Away (same rule as the row summary).
                val best = listOf(h?.let { Triple(home, it, 0) }, d?.let { Triple("Draw", it, 1) }, a?.let { Triple(away, it, 2) })
                    .filterNotNull().maxWithOrNull(compareBy<Triple<String, Double, Int>>({ it.second }, { -it.third }))
                best?.let { SortedValue(it.first, pc(it.second)) }
            }
        }
    }

    private fun epoch(iso: String): Long = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { Long.MAX_VALUE }

    /** The forecast of the chosen source for this match; null for kickoff order or when there is none. */
    fun probsFor(f: FixtureWithForecast, sort: MatchSort, myProbs: (Long) -> MlProbs?): Probs3? = when (sort.source) {
        SortSource.KICKOFF -> null
        SortSource.SHARED -> shared(f)
        SortSource.MY_MODEL -> mine(myProbs(f.id))
    }

    fun valueFor(f: FixtureWithForecast, sort: MatchSort, myProbs: (Long) -> MlProbs?): SortedValue? =
        value(probsFor(f, sort, myProbs), sort.outcome, f.homeName, f.awayName)

    /**
     * Flat order for a forecast sort: highest ranked percentage first (compared as displayed, whole percent), ties by kickoff, then id.
     * Matches without that forecast go to the end, in kickoff order. Kickoff sort returns plain kickoff order.
     * Pure re-ordering of [list]: nothing is added, removed or fetched.
     */
    fun sort(list: List<FixtureWithForecast>, sort: MatchSort, myProbs: (Long) -> MlProbs?): List<FixtureWithForecast> {
        val byKickoff = compareBy<FixtureWithForecast>({ epoch(it.kickoffAt) }, { it.id })
        if (sort.isDefault) return list.sortedWith(byKickoff)
        val keyed = list.map { it to valueFor(it, sort, myProbs)?.percent }
        val cmp = Comparator<Pair<FixtureWithForecast, Int?>> { a, b ->
            val x = a.second; val y = b.second
            when {
                x != null && y == null -> -1
                x == null && y != null -> 1
                x != null && y != null && x != y -> y.compareTo(x)
                else -> byKickoff.compare(a.first, b.first)
            }
        }
        return keyed.sortedWith(cmp).map { it.first }
    }

    /** "Sat 21 Nov 15:00" for flat lists, where the day header is gone. Unreadable input is returned as is. */
    fun dateTime(iso: String, zone: ZoneId = ZoneId.systemDefault()): String = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH))
    } catch (e: Exception) { iso }

    /** The pill: "Sort" by default, "Sort: My model" / "Sort: Shared" when a forecast sort is on. */
    fun pillLabel(s: MatchSort): String = when (s.source) {
        SortSource.KICKOFF -> SORT_WORD
        SortSource.SHARED -> "$SORT_WORD: Shared"
        SortSource.MY_MODEL -> "$SORT_WORD: My model"
    }

    /** "Strongest favourite, My model" for the line above the flat list. */
    fun describe(s: MatchSort): String = when (s.source) {
        SortSource.KICKOFF -> NAME_KICKOFF
        SortSource.SHARED -> "${s.outcome.menuLabel}, Shared"
        SortSource.MY_MODEL -> "${s.outcome.menuLabel}, My model"
    }

    /** TalkBack text of a menu entry. */
    fun menuSpoken(s: MatchSort): String = when (s.source) {
        SortSource.KICKOFF -> NAME_KICKOFF
        SortSource.SHARED -> "Sort by shared forecast: ${s.outcome.menuLabel}"
        SortSource.MY_MODEL -> "Sort by my model: ${s.outcome.menuLabel}"
    }

    /** The sort control moves to a second line of the top bar when it would crowd the title: large text, narrow screen, or a long active label. */
    fun sortOnSecondLine(fontScale: Float, widthDp: Int, active: Boolean): Boolean =
        fontScale >= 1.15f || widthDp < 360 || (active && widthDp < 440)

    /** Why a match has no My model number, in a few words, for the row ("My model n/a"; "loading" while the phone is working). */
    fun noMyModelNote(phase: MyModelPhase): String = when (phase) {
        MyModelPhase.Loading -> "My model loading"
        is MyModelPhase.CatchingUp -> "My model catching up"
        else -> NA_MY_MODEL
    }

    val allStrings: List<String>
        get() = listOf(NA_MY_MODEL, NAME_KICKOFF, BACK_TO_KICKOFF, MENU_SHARED, MENU_MY_MODEL, SORT_WORD) +
            MatchSort.ALL.flatMap { listOf(pillLabel(it), describe(it), menuSpoken(it)) } +
            SortOutcome.values().map { it.menuLabel } +
            listOf(noMyModelNote(MyModelPhase.Loading), noMyModelNote(MyModelPhase.CatchingUp(3)), noMyModelNote(MyModelPhase.Error))
}
