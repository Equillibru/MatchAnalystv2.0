package com.rk.betanalyst.data.remote

import java.text.Normalizer

/**
 * Team-name normalisation for cross-provider matching (The Odds API events <-> fixtures).
 * lowercase, strip accents, unify common aliases ("Türkiye" -> "turkey"), drop club suffixes ("FC", "CF"...).
 */
internal object TeamNames {

    private val marks = Regex("\\p{Mn}+")
    private val nonAlnum = Regex("[^a-z0-9]+")

    private val stopTokens = setOf(
        "fc", "cf", "afc", "sc", "ac", "ssc", "as", "cd", "sl", "ud", "rc", "rcd", "sv", "vfb", "vfl",
        "tsg", "fk", "sk", "bk", "club", "calcio", "the", "de", "1", "04", "05", "1899", "1900", "1909",
        "1846", "1848", "1907", "1910", "1913", "if", "nk", "hnk", "gnk", "ss", "us", "sad",
    )

    /** Whole-name aliases applied after accent stripping (keys and values already normalised). */
    private val aliases = mapOf(
        "turkiye" to "turkey",
        "czechia" to "czech republic",
        "korea republic" to "south korea",
        "republic of ireland" to "ireland",
        "rep of ireland" to "ireland",
        "ir iran" to "iran",
        "usa" to "united states",
        "bosnia herzegovina" to "bosnia and herzegovina",
        "bosnia" to "bosnia and herzegovina",
        "north macedonia" to "macedonia",
        "fyr macedonia" to "macedonia",
        "internazionale milano" to "inter milan",
        "sporting clube portugal" to "sporting lisbon",
        "milan" to "ac milan",
        "bayern" to "bayern munich",
        "man utd" to "manchester united",
        "man united" to "manchester united",
        "man city" to "manchester city",
        "spurs" to "tottenham hotspur",
        "tottenham" to "tottenham hotspur",
        "wolves" to "wolverhampton wanderers",
        "wolverhampton" to "wolverhampton wanderers",
        "nottm forest" to "nottingham forest",
        "newcastle" to "newcastle united",
        "west ham" to "west ham united",
        "brighton and hove albion" to "brighton",
        "brighton hove albion" to "brighton",
        "psg" to "paris saint germain",
        "paris sg" to "paris saint germain",
        "paris st germain" to "paris saint germain",
        "bayern munchen" to "bayern munich",
        "internazionale" to "inter milan",
        "inter" to "inter milan",
        "atletico de madrid" to "atletico madrid",
        "athletic club" to "athletic bilbao",
        "sporting cp" to "sporting lisbon",
        "sporting clube de portugal" to "sporting lisbon",
        "sporting" to "sporting lisbon",
        "leverkusen" to "bayer leverkusen",
        "gladbach" to "borussia monchengladbach",
        "monchengladbach" to "borussia monchengladbach",
        "red star belgrade" to "crvena zvezda",
        "fk crvena zvezda" to "crvena zvezda",
        "psv" to "psv eindhoven",
        "az" to "az alkmaar",
        "fenerbahce sk" to "fenerbahce",
        "galatasaray sk" to "galatasaray",
        "besiktas jk" to "besiktas",
        "olympiacos piraeus" to "olympiacos",
        "olympiakos" to "olympiacos",
        "salzburg" to "red bull salzburg",
        "rb salzburg" to "red bull salzburg",
        "rb leipzig" to "leipzig",
        "rasenballsport leipzig" to "leipzig",
        "qarabag agdam" to "qarabag",
        // football-data.org long names whose The Odds API name shares no token (would never match otherwise)
        "olympique lyonnais" to "lyon",
        "stade rennais" to "rennes",
        "stade rennais 1901" to "rennes",
        "stade brestois" to "brest",
        "stade brestois 29" to "brest",
        "vitoria guimaraes" to "vitoria",
        "vitoria sc" to "vitoria",
        "sl benfica" to "benfica",
        "afc ajax" to "ajax",
        "ajax amsterdam" to "ajax",
    )

    fun normalise(raw: String): String {
        var s = raw.lowercase()
            .replace("ß", "ss").replace("ø", "o").replace("æ", "ae").replace("ł", "l")
            .replace("ı", "i").replace("đ", "d").replace("&", " and ")
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "")
        s = s.replace(nonAlnum, " ").trim()
        s = aliases[s] ?: s
        val tokens = s.split(' ').filter { it.isNotEmpty() && it !in stopTokens }
        val joined = tokens.joinToString(" ").ifEmpty { s }
        return aliases[joined] ?: joined
    }

    private fun tokens(s: String): Set<String> = normalise(s).split(' ').filter { it.isNotEmpty() }.toSet()

    /** 1.0 identical, 0.85 one name's tokens contained in the other's, else Jaccard similarity. */
    fun similarity(a: String, b: String): Double {
        val na = normalise(a)
        val nb = normalise(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val ta = tokens(a)
        val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        if (tb.containsAll(ta) || ta.containsAll(tb)) return 0.85
        val inter = ta.intersect(tb).size.toDouble()
        val union = ta.union(tb).size.toDouble()
        return if (union == 0.0) 0.0 else inter / union
    }

    const val MATCH_THRESHOLD = 0.5
}
