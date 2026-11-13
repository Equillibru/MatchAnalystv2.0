package com.rk.betanalyst.data.remote

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset

/** One competition with its id on each provider (null = provider does not cover it on the free tier). */
data class CompetitionInfo(
    val name: String,              // canonical name, as in core.DEFAULT_COMPETITIONS
    val afLeague: Int?,            // API-Football league id
    val fdCode: String?,           // football-data.org competition code (free tier)
    val oddsSport: String?,        // The Odds API sport key (null = none known; see oddsKeywords)
    val aliases: List<String> = emptyList(),
    /**
     * Words to look for in The Odds API's free /v4/sports list (key/title/description) when [oddsSport] is null
     * or not listed there. Empty = no runtime discovery.
     */
    val oddsKeywords: List<String> = emptyList(),
)

object Competitions {
    val all: List<CompetitionInfo> = listOf(
        CompetitionInfo("UEFA Champions League", 2, "CL", "soccer_uefa_champs_league",
            listOf("champions league", "ucl", "cl")),
        CompetitionInfo("UEFA Europa League", 3, null, "soccer_uefa_europa_league",
            listOf("europa league", "uel", "el")),
        CompetitionInfo("UEFA Conference League", 848, null, "soccer_uefa_europa_conference_league",
            listOf("conference league", "uefa europa conference league", "europa conference league", "uecl", "ecl")),
        CompetitionInfo("UEFA Nations League", 5, null, "soccer_uefa_nations_league",
            listOf("nations league", "unl")),
        CompetitionInfo("Premier League", 39, "PL", "soccer_epl",
            listOf("epl", "english premier league", "pl")),
        CompetitionInfo("LaLiga", 140, "PD", "soccer_spain_la_liga",
            listOf("la liga", "primera division", "laliga ea sports")),
        CompetitionInfo("Serie A", 135, "SA", "soccer_italy_serie_a",
            listOf("italian serie a")),
        CompetitionInfo("Bundesliga", 78, "BL1", "soccer_germany_bundesliga",
            listOf("german bundesliga", "1. bundesliga")),
        CompetitionInfo("Ligue 1", 61, "FL1", "soccer_france_ligue_one",
            listOf("ligue one", "french ligue 1")),
        CompetitionInfo("Primeira Liga", 94, "PPL", "soccer_portugal_primeira_liga",
            listOf("liga portugal", "portuguese primeira liga", "liga nos")),
        CompetitionInfo("Eredivisie", 88, "DED", "soccer_netherlands_eredivisie",
            listOf("dutch eredivisie")),
        CompetitionInfo("Belgian Pro League", 144, null, "soccer_belgium_first_div",
            listOf("jupiler pro league", "pro league", "belgian first division a", "first division a", "belgium first div"),
            oddsKeywords = listOf("belgium")),
        CompetitionInfo("Romanian SuperLiga", 283, null, null,
            listOf("superliga", "liga 1", "liga i", "romanian liga 1", "romania superliga", "romanian liga i"),
            oddsKeywords = listOf("romania")),
        CompetitionInfo("Turkish Super Lig", 203, null, "soccer_turkey_super_league",
            listOf("super lig", "turkey super lig", "turkish super league", "trendyol super lig"),
            oddsKeywords = listOf("turkey", "turkiye")),
        CompetitionInfo("Greek Super League", 197, null, "soccer_greece_super_league",
            listOf("super league greece", "super league 1", "greece super league", "stoiximan super league"),
            oddsKeywords = listOf("greece")),
    )

    fun resolve(name: String): CompetitionInfo? {
        val n = norm(name.trim().removeSuffix(" (demo)"))
        if (n.isEmpty()) return null
        return all.firstOrNull { norm(it.name) == n }
            ?: all.firstOrNull { c -> c.aliases.any { norm(it) == n } }
    }

    /** lowercase, accents stripped ("Süper Lig" -> "super lig"), whitespace collapsed. */
    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase().replace("ı", "i"), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * True when The Odds API has no known sport key for this competition (verified 2026-11: Romania is not listed).
     * UI: show "no free odds source". The gateway still tries keyword discovery at runtime in case it gets added.
     */
    fun noFreeOddsSource(name: String): Boolean = resolve(name)?.oddsSport == null

    fun byAfLeague(id: Int?): CompetitionInfo? = if (id == null) null else all.firstOrNull { it.afLeague == id }

    fun byFdCode(code: String?): CompetitionInfo? = if (code == null) null else all.firstOrNull { it.fdCode == code }

    /**
     * Season year as used by API-Football: European club seasons start in summer, so a date in
     * July..December belongs to that year's season, January..June to the previous year's
     * (Nov 2026 -> 2026 for 2026/27). The Nations League follows the same pattern (2026/27 -> 2026).
     */
    fun seasonFor(epochMillis: Long): Int {
        val d = Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC).toLocalDate()
        return if (d.monthValue >= 7) d.year else d.year - 1
    }
}
