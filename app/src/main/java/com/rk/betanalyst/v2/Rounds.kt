package com.rk.betanalyst.v2

import java.time.OffsetDateTime

/**
 * Round sections of the Matches list (docs/v2/mobile/GROUPING.md, backend request docs/v2/backend/ROUND_REQUEST.md).
 * Pure Kotlin, unit tested on the JVM.
 *
 * A section is one competition and one round (matchday). It holds EVERY loaded match of that round, whatever day it is on, in kickoff
 * order; the day filter only decides which sections appear (a section appears when at least one of its matches is on the chosen day).
 *
 * How a round is recognised, per competition, from what the phone has loaded:
 *  1. [Mode.COLUMN]: every loaded match of the competition has a round key: `fixtures.round` (the backend column, when it exists) or,
 *     failing that, a `fixtures.stage` text that carries a number ("Regular Season - 12", written by the API-Football job from
 *     `league.round`). Matches with the same key are one round.
 *  2. [Mode.WINDOW] (fallback, a guess, labelled as such): any match lacks a key (for example football-data's "REGULAR_SEASON"), so
 *     the competition's matches are cut into kickoff windows: a new window starts when the gap to the previous kickoff is more than
 *     [MAX_GAP_HOURS] hours, or when the window would be longer than [MAX_SPAN_HOURS] hours (4 days). A Friday to Monday matchday is one
 *     window; the midweek round after it is another.
 */
object Rounds {
    const val MAX_GAP_HOURS = 40L
    const val MAX_SPAN_HOURS = 96L

    enum class Mode { COLUMN, WINDOW }

    data class Section(
        val key: String,          // competition key (CompetitionOrder.keyOf), also the key of the saved fold state
        val id: String,           // unique id of the section inside the list
        val name: String,
        val flag: String,
        val order: Int,
        val roundLabel: String?,  // "Round 12"; null in window mode (the round is not known)
        val mode: Mode,
        val items: List<FixtureWithForecast>,
    )

    private val trailingNumber = Regex("""[-–:]\s*(\d{1,3})\s*$""")

    /** The round key of one match: `round` when set, else a `stage` that contains a digit; null when neither tells the round. */
    fun keyOf(f: FixtureWithForecast): String? {
        val r = f.round?.trim().orEmpty()
        if (r.isNotEmpty()) return r
        val s = f.stage?.trim().orEmpty()
        return if (s.any { it.isDigit() }) s else null
    }

    /** "Regular Season - 12" becomes "Round 12"; other texts ("Round of 16", "Matchday 5") are shown as they are. */
    fun label(key: String): String {
        val n = trailingNumber.find(key)?.groupValues?.get(1)
        return if (n != null && key.lowercase().let { "season" in it || "round" in it || "matchday" in it || "league" in it || "stage" in it }) "Round $n" else key
    }

    private fun epoch(iso: String): Long = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { Long.MAX_VALUE }
    private val kick = compareBy<FixtureWithForecast>({ epoch(it.kickoffAt) }, { it.id })

    /** The partition of one competition's matches into rounds (kickoff order inside each), and how it was decided. */
    fun partition(comp: List<FixtureWithForecast>): Pair<Mode, List<List<FixtureWithForecast>>> {
        val sorted = comp.sortedWith(kick)
        val keys = sorted.map { keyOf(it) }
        if (sorted.isNotEmpty() && keys.all { it != null }) {
            val byKey = LinkedHashMap<String, MutableList<FixtureWithForecast>>()
            sorted.forEachIndexed { i, f -> byKey.getOrPut(keys[i]!!) { ArrayList() }.add(f) }
            return Mode.COLUMN to byKey.values.toList()
        }
        val out = ArrayList<MutableList<FixtureWithForecast>>()
        var start = 0L
        var prev = 0L
        for (f in sorted) {
            val t = epoch(f.kickoffAt)
            val unreadable = t == Long.MAX_VALUE
            val cut = out.isEmpty() || unreadable != (prev == Long.MAX_VALUE) ||
                (!unreadable && (t - prev > MAX_GAP_HOURS * H || t - start > MAX_SPAN_HOURS * H))
            if (cut) { out.add(ArrayList()); start = t }
            out.last().add(f)
            prev = t
        }
        return Mode.WINDOW to out
    }

    private const val H = 3_600_000L

    /**
     * The sections for the list. [all] is everything loaded (rounds are worked out from it), [visible] what passes the filters other than
     * the day (a section keeps only these), [onDay] says whether a match is on the chosen day. A section appears when one of its visible
     * matches is on the day. Order: competition order (CompetitionOrder), then name, then first kickoff.
     */
    fun sections(all: List<FixtureWithForecast>, visible: Set<Long>, onDay: (FixtureWithForecast) -> Boolean): List<Section> {
        val out = ArrayList<Section>()
        all.groupBy { CompetitionOrder.keyOf(it.competition) }.forEach { (ck, comp) ->
            val (mode, parts) = partition(comp)
            val first = comp.first()
            val name = first.competition.ifBlank { GroupText.OTHER }
            val order = comp.minOf { CompetitionOrder.orderOf(it.competitionInfo, it.competition) }
            val flag = CompetitionOrder.flag(first.competitionInfo, first.competition)
            parts.forEachIndexed { i, p ->
                val items = p.filter { it.id in visible }
                if (items.none(onDay)) return@forEachIndexed
                val lbl = if (mode == Mode.COLUMN) keyOf(p.first())?.let { label(it) } else null
                out.add(Section(ck, "$ck#$i#${p.first().id}", name, flag, order, lbl, mode, items))
            }
        }
        return out.sortedWith(compareBy<Section>({ it.order }, { it.name.lowercase() }, { it.key }, { epoch(it.items.first().kickoffAt) }))
    }

    /** Header text: "Bundesliga" or "Bundesliga · Round 12". */
    fun title(s: Section): String = if (s.roundLabel != null) "${s.name} · ${s.roundLabel}" else s.name
}

/** Which competitions the person folded in the Matches list. Default: everything open. Saved on this phone only. */
class FoldPref(private val kv: StringKv) {
    fun collapsed(): Set<String> = kv.get(KEY)?.split(SEP)?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    private fun save(s: Set<String>) = kv.put(KEY, s.sorted().joinToString(SEP))
    fun set(key: String, collapsed: Boolean): Set<String> = (if (collapsed) collapsed() + key else collapsed() - key).also { save(it) }
    /** Fold or open every competition in [keys]; other saved keys are kept. */
    fun setAll(keys: Collection<String>, collapsed: Boolean): Set<String> = (if (collapsed) collapsed() + keys else collapsed() - keys.toSet()).also { save(it) }
    companion object { const val KEY = "collapsed_competitions"; const val SEP = "\n" }
}

object FoldText {
    const val COLLAPSE_ALL = "Collapse all"
    const val EXPAND_ALL = "Expand all"
    const val SECTION = "Competitions"
    const val FOLD_NOTE = "Tap a competition in the list to fold it. This remembers your choice."
    const val OPEN = "Show matches"
    const val CLOSE = "Hide matches"

    /** TalkBack text of a section header. */
    fun spoken(title: String, count: Int, collapsed: Boolean): String =
        "$title, ${MatchRowText.count(count)}, ${if (collapsed) "collapsed. $OPEN" else "expanded. $CLOSE"}"

    val all = listOf(COLLAPSE_ALL, EXPAND_ALL, SECTION, FOLD_NOTE, OPEN, CLOSE)
}
