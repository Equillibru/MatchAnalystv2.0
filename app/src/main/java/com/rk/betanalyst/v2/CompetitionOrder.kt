package com.rk.betanalyst.v2

import java.text.Normalizer
import java.time.LocalDate
import java.time.ZoneId

/**
 * Grouping of the Matches list by competition inside each day (docs/v2/mobile/GROUPING.md). Pure Kotlin, unit tested on the JVM.
 *
 * Order of the competition headers inside a day, ascending by [CompetitionOrder.orderOf]:
 *   Champions League -3, Europa League -2, Conference League -1  (so the European cups are first, and only on days they are played,
 *   because a header exists only for a competition that has a match that day),
 *   LaLiga 1, Premier League 2, Serie A 3, Bundesliga 4, Ligue 1 5, Primeira Liga 6, Eredivisie 7, Belgian Pro League 8,
 *   Turkish Super Lig 9, Greek Super League 10, Romanian SuperLiga 11, everything else 20.
 * The server's `competitions.display_order` (migration 0006) wins when it is present; the same numbers are built in as the fallback,
 * recognised by football-data code, Odds API sport key or name, so the order is right before the migration is deployed.
 * Competitions with the same number (all the "others") are sorted by name, A to Z. Inside a competition: kickoff, then fixture id.
 */
object CompetitionOrder {
    const val OTHERS = 20
    const val CHAMPIONS = -3
    const val EUROPA = -2
    const val CONFERENCE = -1

    /** The key of a competition in saved state (collapsed sections): case, accents and spacing ignored. */
    fun keyOf(name: String): String = norm(name).ifEmpty { "?" }

    private fun norm(s: String?): String =
        Normalizer.normalize(s.orEmpty(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim().replace(Regex("\\s+"), " ")

    private val byCode: Map<String, Int> = mapOf(
        "cl" to CHAMPIONS, "pd" to 1, "pl" to 2, "sa" to 3, "bl1" to 4, "fl1" to 5, "ppl" to 6, "ded" to 7,
    )
    private val byOddsKey: Map<String, Int> = mapOf(
        "soccer_uefa_champs_league" to CHAMPIONS, "soccer_uefa_europa_league" to EUROPA, "soccer_uefa_europa_conference_league" to CONFERENCE,
        "soccer_spain_la_liga" to 1, "soccer_epl" to 2, "soccer_italy_serie_a" to 3, "soccer_germany_bundesliga" to 4,
        "soccer_france_ligue_one" to 5, "soccer_portugal_primeira_liga" to 6, "soccer_netherlands_eredivisie" to 7,
        "soccer_belgium_first_div" to 8, "soccer_turkey_super_league" to 9, "soccer_greece_super_league" to 10,
    )
    private val byName: Map<String, Int> = mapOf(
        "uefa champions league" to CHAMPIONS, "champions league" to CHAMPIONS,
        "uefa europa league" to EUROPA, "europa league" to EUROPA,
        "uefa conference league" to CONFERENCE, "uefa europa conference league" to CONFERENCE, "conference league" to CONFERENCE,
        "laliga" to 1, "la liga" to 1, "primera division" to 1,
        "premier league" to 2, "english premier league" to 2,
        "serie a" to 3,
        "bundesliga" to 4,
        "ligue 1" to 5,
        "primeira liga" to 6, "liga portugal" to 6,
        "eredivisie" to 7,
        "belgian pro league" to 8, "jupiler pro league" to 8, "pro league" to 8, "belgian first division a" to 8,
        "turkish super lig" to 9, "super lig" to 9, "trendyol super lig" to 9,
        "greek super league" to 10, "super league greece" to 10,
        "romanian superliga" to 11, "superliga romania" to 11, "liga 1 romania" to 11,
    )

    /** The built-in rank of a competition recognised by code, Odds API key or name; null when it is none of the listed ones. */
    fun builtIn(name: String?, footballDataCode: String? = null, oddsSportKey: String? = null): Int? =
        footballDataCode?.lowercase()?.let { byCode[it] } ?: oddsSportKey?.lowercase()?.let { byOddsKey[it] } ?: byName[norm(name)]

    /** The number that orders a competition: the server's `display_order`, else the built-in rank, else [OTHERS]. */
    fun orderOf(info: ServerCompetition?, name: String): Int =
        info?.displayOrder ?: builtIn(info?.name?.takeIf { it.isNotBlank() } ?: name, info?.footballDataCode, info?.oddsSportKey) ?: OTHERS

    /** European club cups (Champions, Europa, Conference League). */
    fun isEuropeanCup(order: Int): Boolean = order < 0

    private val flags: Map<Int, String> = mapOf(
        CHAMPIONS to "🇪🇺", EUROPA to "🇪🇺", CONFERENCE to "🇪🇺",
        1 to "🇪🇸", 2 to "🇬🇧", 3 to "🇮🇹", 4 to "🇩🇪",
        5 to "🇫🇷", 6 to "🇵🇹", 7 to "🇳🇱", 8 to "🇧🇪",
        9 to "🇹🇷", 10 to "🇬🇷", 11 to "🇷🇴",
    )
    private val otherFlags: Map<String, String> = mapOf(
        "danish superliga" to "🇩🇰", "allsvenskan" to "🇸🇪", "eliteserien" to "🇳🇴",
        "championship" to "🇬🇧", "uefa nations league" to "🇪🇺",
        "world cup qualifiers (europe)" to "🇪🇺",
    )

    /** A small flag (Unicode emoji, no image is loaded) for the header; "" when the competition has none. Never needs a new image host. */
    fun flag(info: ServerCompetition?, name: String): String {
        val b = builtIn(info?.name?.takeIf { it.isNotBlank() } ?: name, info?.footballDataCode, info?.oddsSportKey)
        return (b?.let { flags[it] }) ?: otherFlags[norm(name)] ?: ""
    }

    data class CompGroup(val key: String, val name: String, val order: Int, val flag: String, val items: List<FixtureWithForecast>)
    data class DayComps(val date: LocalDate?, val comps: List<CompGroup>) { val count: Int get() = comps.sumOf { it.items.size } }

    /**
     * Matches of one day grouped by competition, headers in the order described above. Items are expected in kickoff order already
     * (they are re-sorted anyway): kickoff, then id. A match with no competition name goes under "Other matches".
     */
    fun group(items: List<FixtureWithForecast>): List<CompGroup> {
        val kick = compareBy<FixtureWithForecast>({ epoch(it.kickoffAt) }, { it.id })
        return items.groupBy { norm(it.competition).ifEmpty { "?" } }.map { (k, list) ->
            val first = list.first()
            val name = first.competition.ifBlank { "Other matches" }
            val order = list.minOf { orderOf(it.competitionInfo, it.competition) }
            CompGroup(k, name, order, flag(first.competitionInfo, first.competition), list.sortedWith(kick))
        }.sortedWith(compareBy<CompGroup>({ it.order }, { norm(it.name) }, { it.key }))
    }

    private fun epoch(iso: String): Long = try { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { Long.MAX_VALUE }

    /** Days ascending (as [MatchRowText.byDay]), each with its competition groups. */
    fun byDayAndCompetition(list: List<FixtureWithForecast>, zone: ZoneId = ZoneId.systemDefault()): List<DayComps> =
        MatchRowText.byDay(list, zone).map { DayComps(it.date, group(it.items)) }
}

/** "Group by competition" (default on), saved on this phone only through the same key-value seam. */
class GroupPref(private val kv: StringKv) {
    fun load(): Boolean = kv.get(KEY) != "0"
    fun save(on: Boolean) = kv.put(KEY, if (on) "1" else "0")
    companion object { const val KEY = "group_by_competition" }
}

object GroupText {
    const val SWITCH = "Group by competition"
    const val NOTE = "Each competition shows all matches of its round, in kickoff order, with their dates. Applies when the list is sorted by kickoff time."
    const val OTHER = "Other matches"

    /** TalkBack text of a competition header. */
    fun spoken(name: String, count: Int): String = "$name, ${MatchRowText.count(count)}"
}
