package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import java.text.Normalizer

/**
 * Derby / rivalry detection (hard rule from the user: skip derbies).
 *  - a configurable list of known rivalries (each side is a list of name aliases, matched as whole words
 *    on accent-free lower-case names), and
 *  - a same-city heuristic: the two club names share a distinctive word (e.g. "Manchester", "Madrid",
 *    "Milan", "Brugge") after removing generic club words (FC, Real, United, Sporting, ...).
 * International matches (national teams, Nations League, World Cup, Euro) are never derbies.
 */
class DerbyDetector(
    private val knownDerbies: List<Pair<List<String>, List<String>>> = DEFAULT_DERBIES,
) {

    fun isInternational(f: Fixture): Boolean {
        val comp = normalise(f.competition)
        if (comp.contains("nations league") || comp.contains("world cup") || comp.contains("euro 20") ||
            comp.contains("european championship") || comp.contains("friendl")
        ) return true
        val hc = f.home.country
        val ac = f.away.country
        if (hc != null && ac != null && normalise(f.home.name) == normalise(hc) && normalise(f.away.name) == normalise(ac)) {
            return true
        }
        return false
    }

    /** Human-readable reason when the fixture is a derby, else null. */
    fun derbyReason(f: Fixture): String? {
        if (isInternational(f)) return null
        val h = normalise(f.home.name)
        val a = normalise(f.away.name)
        if (h.isEmpty() || a.isEmpty() || h == a) return null
        for (pair in knownDerbies) {
            val hFirst = matchesAny(h, pair.first)
            val hSecond = matchesAny(h, pair.second)
            val aFirst = matchesAny(a, pair.first)
            val aSecond = matchesAny(a, pair.second)
            if ((hFirst && aSecond) || (hSecond && aFirst)) {
                return "${f.home.name} v ${f.away.name} is a known rivalry"
            }
        }
        val shared = distinctiveWords(h).intersect(distinctiveWords(a))
        if (shared.isNotEmpty()) {
            return "${f.home.name} and ${f.away.name} share a city (${shared.first()}) — derby"
        }
        return null
    }

    fun isDerby(f: Fixture): Boolean = derbyReason(f) != null

    private fun matchesAny(name: String, aliases: List<String>): Boolean {
        val padded = " $name "
        for (alias in aliases) {
            val al = normalise(alias)
            if (al.isNotEmpty() && padded.contains(" $al ")) return true
        }
        return false
    }

    private fun distinctiveWords(name: String): Set<String> {
        val out = mutableSetOf<String>()
        for (w in name.split(" ")) {
            if (w.length < 3) continue
            if (w.all { it.isDigit() }) continue
            if (GENERIC_WORDS.contains(w)) continue
            out.add(w)
        }
        return out
    }

    companion object {
        private val MARKS = Regex("\\p{Mn}+")
        private val NON_ALNUM = Regex("[^a-z0-9]+")

        fun normalise(s: String): String {
            val decomposed = Normalizer.normalize(s, Normalizer.Form.NFD)
            val noMarks = MARKS.replace(decomposed, "")
            return NON_ALNUM.replace(noMarks.lowercase(), " ").trim()
        }

        val GENERIC_WORDS: Set<String> = setOf(
            "fc", "cf", "ac", "as", "sc", "afc", "ssc", "sv", "vfb", "vfl", "tsg", "fk", "nk", "sk", "bk",
            "cd", "ud", "rc", "rcd", "sd", "ca", "club", "clube", "real", "city", "united", "utd", "town",
            "county", "athletic", "atletico", "athletico", "sporting", "sport", "sports", "olympique",
            "inter", "internazionale", "the", "and", "del", "des", "les", "borussia", "dynamo", "dinamo",
            "lokomotiv", "spartak", "red", "bull", "star", "young", "boys", "rovers", "wanderers", "albion",
            "hotspur", "saint", "royal", "racing", "deportivo", "stade", "union", "national", "nacional",
            "calcio", "football", "futbol", "eintracht", "fortuna", "hellas", "west", "east", "north",
            "south", "rangers", "celtic", "sad", "esporte", "academica",
        )

        val DEFAULT_DERBIES: List<Pair<List<String>, List<String>>> = listOf(
            Pair(listOf("inter", "internazionale", "inter milan"), listOf("ac milan", "milan")),
            Pair(listOf("roma", "as roma"), listOf("lazio", "ss lazio")),
            Pair(listOf("juventus"), listOf("torino")),
            Pair(listOf("juventus"), listOf("inter", "internazionale", "inter milan")),
            Pair(listOf("napoli"), listOf("roma", "as roma")),
            Pair(listOf("celtic"), listOf("rangers")),
            Pair(listOf("arsenal"), listOf("tottenham", "tottenham hotspur", "spurs")),
            Pair(listOf("arsenal"), listOf("chelsea")),
            Pair(listOf("chelsea"), listOf("tottenham", "tottenham hotspur", "spurs")),
            Pair(listOf("liverpool"), listOf("everton")),
            Pair(listOf("liverpool"), listOf("manchester united", "man united", "man utd")),
            Pair(listOf("newcastle", "newcastle united"), listOf("sunderland")),
            Pair(listOf("aston villa"), listOf("birmingham", "birmingham city")),
            Pair(listOf("real madrid"), listOf("barcelona", "fc barcelona")),
            Pair(listOf("real madrid"), listOf("atletico madrid", "atletico de madrid")),
            Pair(listOf("barcelona", "fc barcelona"), listOf("espanyol")),
            Pair(listOf("sevilla"), listOf("real betis", "betis")),
            Pair(listOf("athletic bilbao", "athletic club"), listOf("real sociedad")),
            Pair(listOf("valencia"), listOf("levante")),
            Pair(listOf("benfica", "sl benfica"), listOf("sporting cp", "sporting lisbon", "sporting clube de portugal")),
            Pair(listOf("benfica", "sl benfica"), listOf("porto", "fc porto")),
            Pair(listOf("porto", "fc porto"), listOf("sporting cp", "sporting lisbon", "sporting clube de portugal")),
            Pair(listOf("ajax"), listOf("feyenoord")),
            Pair(listOf("ajax"), listOf("psv", "psv eindhoven")),
            Pair(listOf("feyenoord"), listOf("psv", "psv eindhoven")),
            Pair(listOf("paris saint germain", "psg", "paris sg"), listOf("marseille", "olympique de marseille", "olympique marseille")),
            Pair(listOf("lyon", "olympique lyonnais"), listOf("saint etienne", "st etienne", "as saint etienne")),
            Pair(listOf("nice", "ogc nice"), listOf("monaco", "as monaco")),
            Pair(listOf("lens", "rc lens"), listOf("lille", "losc lille")),
            Pair(listOf("borussia dortmund", "dortmund"), listOf("schalke", "schalke 04")),
            Pair(listOf("bayern", "bayern munich", "bayern munchen", "fc bayern"), listOf("borussia dortmund", "dortmund")),
            Pair(listOf("hamburg", "hamburger sv"), listOf("werder bremen")),
            Pair(listOf("koln", "fc koln", "cologne"), listOf("borussia monchengladbach", "monchengladbach", "gladbach")),
            Pair(listOf("galatasaray"), listOf("fenerbahce")),
            Pair(listOf("galatasaray"), listOf("besiktas")),
            Pair(listOf("fenerbahce"), listOf("besiktas")),
            Pair(listOf("olympiacos", "olympiakos"), listOf("panathinaikos")),
            Pair(listOf("partizan"), listOf("red star", "red star belgrade", "crvena zvezda")),
            Pair(listOf("dinamo zagreb"), listOf("hajduk split")),
            Pair(listOf("anderlecht"), listOf("standard liege", "standard")),
            Pair(listOf("club brugge"), listOf("anderlecht")),
            Pair(listOf("copenhagen", "fc copenhagen", "kobenhavn"), listOf("brondby")),
            Pair(listOf("dynamo kyiv", "dynamo kiev"), listOf("shakhtar", "shakhtar donetsk")),
            Pair(listOf("rapid wien", "rapid vienna"), listOf("austria wien", "austria vienna")),
            Pair(listOf("young boys"), listOf("basel", "fc basel")),
        )
    }
}
