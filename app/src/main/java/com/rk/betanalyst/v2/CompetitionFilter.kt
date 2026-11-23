package com.rk.betanalyst.v2

import java.text.Normalizer

/**
 * "Competitions" in the Filter sheet: which competitions the Matches list (and the tips above it) show. Pure Kotlin, unit tested.
 *
 * The choice is a set of competition keys (the normalised competition name). An empty set means "All competitions". The list of
 * choices is built from the matches already loaded, so a competition only appears when the server has a match for it, and nothing
 * extra is fetched. The choice is saved on this phone only.
 */
object CompetitionFilter {
    const val SECTION = "Competitions"
    const val ALL = "All competitions"
    const val NOTE = "Pick one or more. Tap a selected competition again to remove it."

    enum class Group(val title: String, val rank: Int) {
        EUROPE("European club cups", 0),
        DOMESTIC("Domestic leagues", 1),
        INTERNATIONAL("National teams", 2),
        OTHER("Other competitions", 3),
    }

    data class Choice(val key: String, val name: String, val flag: String, val order: Int, val group: Group, val count: Int)
    data class Section(val group: Group, val choices: List<Choice>)

    fun norm(s: String?): String =
        Normalizer.normalize(s.orEmpty(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim().replace(Regex("\\s+"), " ")

    fun keyOf(f: FixtureWithForecast): String = norm(f.competition).ifEmpty { "?" }

    private val nationalWords = listOf("nations league", "world cup", "euro 20", "european championship", "qualif", "friendl", "africa cup", "copa america")

    fun groupOf(name: String, order: Int): Group = when {
        CompetitionOrder.isEuropeanCup(order) -> Group.EUROPE
        nationalWords.any { norm(name).contains(it) } -> Group.INTERNATIONAL
        order != CompetitionOrder.OTHERS -> Group.DOMESTIC
        else -> Group.OTHER
    }

    /**
     * The choices, grouped and ordered: European cups, domestic leagues (in the Matches list's competition order), national
     * teams, then the rest A to Z. [countIn] gives the number shown beside each name (usually the matches of the chosen day).
     */
    fun sections(all: List<FixtureWithForecast>, countIn: List<FixtureWithForecast> = all): List<Section> {
        val counts = countIn.groupingBy { keyOf(it) }.eachCount()
        val choices = all.groupBy { keyOf(it) }.map { (k, list) ->
            val first = list.first()
            val name = first.competition.ifBlank { GroupText.OTHER }
            val order = list.minOf { CompetitionOrder.orderOf(it.competitionInfo, it.competition) }
            Choice(k, name, CompetitionOrder.flag(first.competitionInfo, first.competition), order, groupOf(name, order), counts[k] ?: 0)
        }
        return choices.groupBy { it.group }.toSortedMap(compareBy { it.rank }).map { (g, cs) ->
            Section(g, cs.sortedWith(compareBy<Choice>({ it.order }, { norm(it.name) })))
        }
    }

    /** True when [f] passes the chosen competitions (an empty choice keeps everything). */
    fun keep(f: FixtureWithForecast, selected: Set<String>): Boolean = selected.isEmpty() || keyOf(f) in selected

    fun apply(list: List<FixtureWithForecast>, selected: Set<String>): List<FixtureWithForecast> =
        if (selected.isEmpty()) list else list.filter { keep(it, selected) }

    /** Tapping a competition: adds it, or removes it when it is already chosen. */
    fun toggle(selected: Set<String>, key: String): Set<String> = if (key in selected) selected - key else selected + key

    /** Choices saved for competitions that no longer have matches are dropped, so the list can never be empty because of them. */
    fun clean(selected: Set<String>, all: List<FixtureWithForecast>?): Set<String> {
        if (all == null || selected.isEmpty()) return selected
        val present = all.map { keyOf(it) }.toSet()
        return selected.filter { it in present }.toSet()
    }

    /** The Filter button with competitions: "Filter: 2" counts every active choice, competitions included. */
    fun filterLabel(sort: MatchSort, selected: Set<String>): String {
        val n = MatchSortLogic.filterCount(sort) + (if (selected.isEmpty()) 0 else 1)
        return when {
            selected.isEmpty() -> MatchSortLogic.filterLabel(sort)
            n == 1 && selected.size == 1 -> "${MatchSortLogic.FILTER_BUTTON}: 1 league"
            n == 1 -> "${MatchSortLogic.FILTER_BUTTON}: ${selected.size} leagues"
            else -> "${MatchSortLogic.FILTER_BUTTON}: $n"
        }
    }

    fun filterSpoken(sort: MatchSort, selected: Set<String>): String {
        val base = MatchSortLogic.filterSpoken(sort)
        return if (selected.isEmpty()) base else "$base. ${selected.size} ${if (selected.size == 1) "competition" else "competitions"} chosen"
    }

    fun spokenRow(c: Choice, on: Boolean): String =
        "${c.name}, ${MatchRowText.count(c.count)}, ${if (on) "selected" else "not selected"}"

    fun encode(selected: Set<String>): String = selected.sorted().joinToString("\n")
    fun decode(s: String?): Set<String> = s.orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

/** The chosen competitions, saved on this phone only through the same key-value seam as the other list settings. */
class CompetitionFilterPref(private val kv: StringKv) {
    fun load(): Set<String> = CompetitionFilter.decode(kv.get(KEY))
    fun save(s: Set<String>) = kv.put(KEY, CompetitionFilter.encode(s))
    companion object { const val KEY = "competitions" }
}
