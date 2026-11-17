package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Sorting and filtering of the Matches list by forecast percentage (docs/v2/mobile/SORTING.md). Pure Kotlin, unit tested on the JVM.
 *
 * Both forecasts are only read here. My model numbers come from the phone (the [MlProbs] lookup) and are never sent anywhere;
 * sorting and filtering are a local re-ordering and narrowing of the list that is already loaded, so they make no network call.
 */
enum class SortSource { SHARED, MY_MODEL }

/** Which number is ranked: the favourite's (largest of the three) or one forecast market. */
enum class SortMarket(
    /** Chip text in the sheet. */
    val menuLabel: String,
    /** Small label over the percentage in a row, when it is not a team name. */
    val cellLabel: String,
) {
    FAVOURITE("Strongest favourite", "Favourite"),
    HOME("Home win", "Home win"),
    DRAW("Draw", "Draw"),
    AWAY("Away win", "Away win"),
    DC_1X("Home or draw (1X)", "Home or draw"),
    DC_X2("Draw or away (X2)", "Draw or away"),
    DC_12("Home or away (12)", "Home or away"),
    OVER25("Over 2.5 goals", "Over 2.5"),
    UNDER25("Under 2.5 goals", "Under 2.5"),
    BTTS("Both teams to score", "Both score"),
}

enum class SortOrder(val label: String) { HIGH_FIRST("High to low"), LOW_FIRST("Low to high") }

/** The minimum-percentage chips. 0 means "Any". */
object MinPercent {
    val CHOICES: List<Int> = listOf(0, 40, 50, 60, 70)
    fun label(p: Int): String = if (p == 0) "Any" else "$p%"
    fun clean(p: Int?): Int = if (p != null && p in CHOICES) p else 0
}

/**
 * The whole Sort / filter choice. [market] null means "kickoff order, no number ranked". [minPercent] and [order] only count when a
 * market is chosen. [onlyCovered] keeps only matches that have a My model forecast, whatever the source.
 */
data class MatchSort(
    val source: SortSource = SortSource.SHARED,
    val market: SortMarket? = null,
    val order: SortOrder = SortOrder.HIGH_FIRST,
    val minPercent: Int = 0,
    val onlyCovered: Boolean = false,
) {
    /** A market is ranked: the list becomes flat and each row shows that market's percentage. */
    val ranking: Boolean get() = market != null

    /** Nothing chosen: the plain day-by-day list. */
    val isDefault: Boolean get() = market == null && !onlyCovered

    val minActive: Boolean get() = market != null && minPercent > 0

    /** Settings that cannot count without a market are cleared, so equal choices are equal values. */
    fun normalised(): MatchSort = if (market == null) copy(order = SortOrder.HIGH_FIRST, minPercent = 0) else copy(minPercent = MinPercent.clean(minPercent))

    /** Saved form, always five fields: "MY_MODEL:OVER25:HIGH:60:1". */
    fun encode(): String {
        val n = normalised()
        return "${n.source.name}:${n.market?.name ?: NONE}:${n.order.name}:${n.minPercent}:${if (n.onlyCovered) 1 else 0}"
    }

    companion object {
        private const val NONE = "NONE"
        val DEFAULT = MatchSort()

        /**
         * Unknown, empty or damaged saved values fall back to the default. The first version saved "KICKOFF" or "SHARED:HOME"
         * (source and outcome); those are still read.
         */
        fun decode(s: String?): MatchSort {
            if (s.isNullOrBlank()) return DEFAULT
            val parts = s.split(':')
            if (parts[0] == "KICKOFF") return DEFAULT
            val src = SortSource.values().firstOrNull { it.name == parts[0] } ?: return DEFAULT
            val mk = parts.getOrNull(1) ?: return DEFAULT
            val market = if (mk == NONE) null else SortMarket.values().firstOrNull { it.name == mk } ?: return DEFAULT
            val order = SortOrder.values().firstOrNull { it.name == parts.getOrNull(2) } ?: SortOrder.HIGH_FIRST
            val min = MinPercent.clean(parts.getOrNull(3)?.toIntOrNull())
            val cov = parts.getOrNull(4) == "1"
            return MatchSort(src, market, order, min, cov).normalised()
        }
    }
}

/** Remembers the chosen sort and filters on this phone only, through the same key-value seam as the density setting. */
class MatchSortPref(private val kv: StringKv) {
    fun load(): MatchSort = MatchSort.decode(kv.get(KEY))
    fun save(s: MatchSort) = kv.put(KEY, s.encode())
    companion object { const val KEY = "match_sort" }
}

/** Every forecast market one forecast holds; any may be missing. Home/draw/away stay first for the three-way outcome. */
data class Probs3(
    val home: Double?, val draw: Double?, val away: Double?,
    val dc1X: Double? = null, val dcX2: Double? = null, val dc12: Double? = null,
    val over25: Double? = null, val under25: Double? = null, val bttsYes: Double? = null,
)

/** What one row shows for the ranked number: "Arsenal" / "Draw" / "Over 2.5" over "58%". */
data class SortedValue(val name: String, val percent: Int)

/** One removable chip of the line under the title bar. */
data class ActiveChip(val kind: Kind, val text: String, val spoken: String) {
    enum class Kind { MARKET, ORDER, MIN, COVERED }
}

object MatchSortLogic {
    const val NA_MY_MODEL = "My model n/a"
    const val NO_NUMBER = "No number"
    const val NAME_KICKOFF = "Kickoff time (default)"
    const val BACK_TO_KICKOFF = "Kickoff order"
    const val SHEET_TITLE = "Sort / filter"
    const val PILL = "Sort / filter"
    const val SECTION_SOURCE = "Source"
    const val SECTION_MARKET = "Market"
    const val SECTION_ORDER = "Order"
    const val SECTION_MIN = "Minimum chance"
    const val CHIP_SHARED = "Shared forecast"
    const val CHIP_MY_MODEL = "My model"
    const val CHIP_KICKOFF = "Kickoff time"
    const val COVERED_SWITCH = "Only matches My model covers"
    const val COVERED_CHIP = "My model covers it"
    const val RESET = "Reset"
    const val PICK_MARKET_FIRST = "Choose a market to order or filter by its chance."
    const val NOTHING_SHOWN = "No match fits these choices. Tap Reset to see all matches."
    const val MY_MODEL_WORKING = "My model is still getting ready on this phone. Matches will appear when it is done."
    const val MISSING_NOTE = "A match without that number goes last, or is left out when you ask for a minimum."

    private fun ok(p: Double?): Double? = if (p == null || p.isNaN()) null else p

    fun shared(f: FixtureWithForecast): Probs3? = f.forecast?.let {
        Probs3(it.home, it.draw, it.away, it.dc1X, it.dcX2, it.dc12, it.over25, it.under25, it.bttsYes)
    }
    fun mine(p: MlProbs?): Probs3? = p?.let { Probs3(it.home, it.draw, it.away, it.dc1X, it.dcX2, it.dc12, it.over25, it.under25, it.bttsYes) }

    private fun pc(x: Double) = (x * 100).roundToInt()

    /** The ranked number as shown (whole percent), or null when this forecast cannot be ranked. Never invented. */
    fun value(p: Probs3?, market: SortMarket, home: String, away: String): SortedValue? {
        if (p == null) return null
        fun named(label: String, x: Double?) = ok(x)?.let { SortedValue(label, pc(it)) }
        return when (market) {
            SortMarket.HOME -> named(home, p.home)
            SortMarket.DRAW -> named("Draw", p.draw)
            SortMarket.AWAY -> named(away, p.away)
            SortMarket.DC_1X -> named(market.cellLabel, p.dc1X)
            SortMarket.DC_X2 -> named(market.cellLabel, p.dcX2)
            SortMarket.DC_12 -> named(market.cellLabel, p.dc12)
            SortMarket.OVER25 -> named(market.cellLabel, p.over25)
            SortMarket.UNDER25 -> named(market.cellLabel, p.under25)
            SortMarket.BTTS -> named(market.cellLabel, p.bttsYes)
            SortMarket.FAVOURITE -> {
                // Ties keep the order Home, Draw, Away (same rule as the row summary).
                val best = listOf(ok(p.home)?.let { Triple(home, it, 0) }, ok(p.draw)?.let { Triple("Draw", it, 1) }, ok(p.away)?.let { Triple(away, it, 2) })
                    .filterNotNull().maxWithOrNull(compareBy<Triple<String, Double, Int>>({ it.second }, { -it.third }))
                best?.let { SortedValue(it.first, pc(it.second)) }
            }
        }
    }

    private fun epoch(iso: String): Long = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { Long.MAX_VALUE }

    /** The forecast of the chosen source for this match; null when there is none. */
    fun probsFor(f: FixtureWithForecast, source: SortSource, myProbs: (Long) -> MlProbs?): Probs3? = when (source) {
        SortSource.SHARED -> shared(f)
        SortSource.MY_MODEL -> mine(myProbs(f.id))
    }

    /** The number of the chosen market and source for a row; null when no market is ranked or the number does not exist. */
    fun valueFor(f: FixtureWithForecast, sort: MatchSort, myProbs: (Long) -> MlProbs?): SortedValue? {
        val m = sort.market ?: return null
        return value(probsFor(f, sort.source, myProbs), m, f.homeName, f.awayName)
    }

    /** True when the phone has a My model forecast for this match. */
    fun covered(f: FixtureWithForecast, myProbs: (Long) -> MlProbs?): Boolean = myProbs(f.id) != null

    /** Filters first (only covered, minimum chance), then orders. Pure: nothing is added, invented or fetched. */
    fun apply(list: List<FixtureWithForecast>, sort: MatchSort, myProbs: (Long) -> MlProbs?): List<FixtureWithForecast> {
        val byKickoff = compareBy<FixtureWithForecast>({ epoch(it.kickoffAt) }, { it.id })
        val kept = if (sort.onlyCovered) list.filter { covered(it, myProbs) } else list
        if (!sort.ranking) return kept.sortedWith(byKickoff)
        val keyed = kept.map { it to valueFor(it, sort, myProbs)?.percent }
            // A minimum cannot be met by a number that does not exist: such matches are left out, not guessed.
            .filter { !sort.minActive || (it.second != null && it.second!! >= sort.minPercent) }
        val high = sort.order == SortOrder.HIGH_FIRST
        val cmp = Comparator<Pair<FixtureWithForecast, Int?>> { a, b ->
            val x = a.second; val y = b.second
            when {
                x != null && y == null -> -1
                x == null && y != null -> 1
                x != null && y != null && x != y -> if (high) y.compareTo(x) else x.compareTo(y)
                else -> byKickoff.compare(a.first, b.first)
            }
        }
        return keyed.sortedWith(cmp).map { it.first }
    }

    /** "Sat 21 Nov 15:00" for flat lists, where the day header is gone. Unreadable input is returned as is. */
    fun dateTime(iso: String, zone: ZoneId = ZoneId.systemDefault()): String = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH))
    } catch (e: Exception) { iso }

    private fun sourceName(s: SortSource) = if (s == SortSource.SHARED) "Shared" else "My model"

    /** The chip for the market: "Shared: Over 2.5 goals". */
    fun marketChip(s: MatchSort): String? = s.market?.let { "${sourceName(s.source)}: ${it.menuLabel}" }

    /** The pill is always "Sort / filter"; it turns green and carries the number of active choices. */
    fun activeCount(s: MatchSort): Int = activeChips(s).size

    fun pillLabel(s: MatchSort): String = if (s.isDefault) PILL else "$PILL (${activeCount(s)})"

    /** The removable chips under the title bar, in a fixed order: market, order (only when reversed), minimum, covered. */
    fun activeChips(s: MatchSort): List<ActiveChip> {
        val out = ArrayList<ActiveChip>()
        s.market?.let {
            out.add(ActiveChip(ActiveChip.Kind.MARKET, marketChip(s)!!, "Sorted by ${sourceName(s.source)} ${it.menuLabel}"))
            if (s.order == SortOrder.LOW_FIRST) out.add(ActiveChip(ActiveChip.Kind.ORDER, s.order.label, "Order: ${s.order.label}"))
            if (s.minPercent > 0) out.add(ActiveChip(ActiveChip.Kind.MIN, "At least ${s.minPercent}%", "Only chances of at least ${s.minPercent} percent"))
        }
        if (s.onlyCovered) out.add(ActiveChip(ActiveChip.Kind.COVERED, COVERED_CHIP, COVERED_SWITCH))
        return out
    }

    /** What removing one chip does. Removing the market also drops the minimum and the order, which only mean something with it. */
    fun remove(s: MatchSort, kind: ActiveChip.Kind): MatchSort = when (kind) {
        ActiveChip.Kind.MARKET -> s.copy(market = null).normalised()
        ActiveChip.Kind.ORDER -> s.copy(order = SortOrder.HIGH_FIRST)
        ActiveChip.Kind.MIN -> s.copy(minPercent = 0)
        ActiveChip.Kind.COVERED -> s.copy(onlyCovered = false)
    }

    /** Choosing a market for the first time starts from the Shared forecast unless a source was already chosen. */
    fun setMarket(s: MatchSort, m: SortMarket?): MatchSort = s.copy(market = m).normalised()

    /** "Over 2.5 goals, My model  ·  at least 60%" for the line above the flat list. */
    fun describe(s: MatchSort): String {
        val m = s.market ?: return if (s.onlyCovered) COVERED_CHIP else NAME_KICKOFF
        val base = "${m.menuLabel}, ${sourceName(s.source)}"
        val ord = if (s.order == SortOrder.LOW_FIRST) ", low to high" else ""
        val min = if (s.minPercent > 0) ", at least ${s.minPercent}%" else ""
        return base + ord + min
    }

    /** TalkBack text of the whole control. */
    fun pillSpoken(s: MatchSort): String =
        if (s.isDefault) "Sort and filter matches. Now: $NAME_KICKOFF" else "Sort and filter matches. Now: ${activeChips(s).joinToString(". ") { it.spoken }}"

    /** The sort control moves to a second line of the top bar: always on phone widths, because its label is long. */
    fun sortOnSecondLine(fontScale: Float, widthDp: Int, active: Boolean): Boolean =
        fontScale >= 1.15f || widthDp < 440 || active

    /** Why a match has no My model number, in a few words, for the row ("My model n/a"; "loading" while the phone is working). */
    fun noMyModelNote(phase: MyModelPhase): String = when (phase) {
        MyModelPhase.Loading -> "My model loading"
        is MyModelPhase.CatchingUp -> "My model catching up"
        else -> NA_MY_MODEL
    }

    /** The text in the right cell when the ranked number is missing. */
    fun missingNote(sort: MatchSort, phase: MyModelPhase): String =
        if (sort.source == SortSource.MY_MODEL) noMyModelNote(phase) else NO_NUMBER

    /** TalkBack text of the ranked number of a row: "My model, Over 2.5 goals: 61 percent" (the favourite is named). */
    fun rankedSpoken(sort: MatchSort, v: SortedValue?, phase: MyModelPhase): String {
        val m = sort.market ?: return ""
        val src = if (sort.source == SortSource.SHARED) "Shared forecast" else "My model"
        if (v == null) return if (sort.source == SortSource.MY_MODEL) "My model: not available for this match" else "$src, ${m.menuLabel}: no number"
        return "$src, ${m.menuLabel}: ${v.percent} percent" + (if (m == SortMarket.FAVOURITE) ", ${v.name}" else "")
    }

    /** What the empty list says: while My model is still working, that; otherwise that nothing fits. */
    fun emptyMessage(sort: MatchSort, phase: MyModelPhase): String {
        val needsMine = sort.onlyCovered || (sort.ranking && sort.source == SortSource.MY_MODEL)
        val working = phase == MyModelPhase.Loading || phase is MyModelPhase.CatchingUp
        return if (needsMine && working) MY_MODEL_WORKING else NOTHING_SHOWN
    }

    /** "Show 12 matches" on the sheet's main button. */
    fun showButton(n: Int): String = if (n == 1) "Show 1 match" else "Show $n matches"

    val allStrings: List<String>
        get() = listOf(
            NA_MY_MODEL, NO_NUMBER, NAME_KICKOFF, BACK_TO_KICKOFF, SHEET_TITLE, PILL, SECTION_SOURCE, SECTION_MARKET, SECTION_ORDER, SECTION_MIN,
            CHIP_SHARED, CHIP_MY_MODEL, CHIP_KICKOFF, COVERED_SWITCH, COVERED_CHIP, RESET, PICK_MARKET_FIRST, NOTHING_SHOWN, MY_MODEL_WORKING, MISSING_NOTE,
            showButton(1), showButton(12),
        ) + SortMarket.values().flatMap { listOf(it.menuLabel, it.cellLabel) } +
            SortOrder.values().map { it.label } + MinPercent.CHOICES.map { MinPercent.label(it) } +
            SortSource.values().flatMap { src -> SortMarket.values().flatMap { m ->
                val s = MatchSort(src, m, SortOrder.LOW_FIRST, 60, true)
                activeChips(s).flatMap { listOf(it.text, it.spoken) } + listOf(describe(s), pillLabel(s), pillSpoken(s))
            } } +
            listOf(noMyModelNote(MyModelPhase.Loading), noMyModelNote(MyModelPhase.CatchingUp(3)), noMyModelNote(MyModelPhase.Error))
}
