package com.rk.betanalyst.engine

import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.InstructionParser
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.TournamentRules
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Rule-based instruction parser (no network). Recognises:
 *  - competitions and aliases (CL/UCL, UEL/Europa, UECL/Conference, UNL/Nations League, EPL/PL, LaLiga,
 *    Serie A, Bundesliga, Ligue 1, Primeira, Eredivisie, "all UEFA");
 *  - time words: today, tonight, tomorrow, (this/next) weekend, this week, next week, next N days,
 *    dates like "14 Nov", "Nov 14", "14/11", "14.11.2026", "2026-11-14" (in the device time zone);
 *  - wants: "only singles", "no builders", "no multis", "only builders", "same game only", "no ai".
 *  Risk words ("safe", "high risk") stay in ScanRequest.instruction; the engine reads them there.
 * Defaults: rules.allowedCompetitions, now..now+2 days, all three parts, useAi = true.
 */
class DefaultInstructionParser(
    private val zone: ZoneId = ZoneId.systemDefault(),
) : InstructionParser {

    companion object {
        private const val DAY_MS = 86_400_000L
        /** Longest window one instruction can ask for (quota protection). */
        const val MAX_SPAN_DAYS = 14L
        private val MARKS = Regex("\\p{Mn}+")
        private val CLEAN = Regex("[^a-z0-9/.:\\-]+")
        private const val MONTHS =
            "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"

        /** Order matters: more specific aliases first; matched text is removed before the next check. */
        val COMPETITION_ALIASES: List<Pair<String, List<String>>> = listOf(
            Pair("UEFA Conference League", listOf("europa conference league", "conference league", "uecl", "ecl", "conference")),
            Pair("UEFA Europa League", listOf("europa league", "uel", "europa")),
            Pair("UEFA Champions League", listOf("champions league", "ucl", "cl", "champions")),
            Pair("UEFA Nations League", listOf("nations league", "unl", "nations")),
            Pair("Belgian Pro League", listOf("belgian pro league", "jupiler pro league", "jupiler", "belgian league")),
            Pair("Romanian SuperLiga", listOf("romanian superliga", "superliga", "romanian league")),
            Pair("Turkish Super Lig", listOf("turkish super lig", "super lig", "turkish league")),
            Pair("Greek Super League", listOf("greek super league", "super league greece", "greek league")),
            Pair("Primeira Liga", listOf("primeira liga", "liga portugal", "primeira", "portuguese league")),
            Pair("LaLiga", listOf("la liga", "laliga", "spanish league", "liga")),
            Pair("Premier League", listOf("premier league", "epl", "pl", "premier", "english league")),
            Pair("Serie A", listOf("serie a", "seriea", "italian league")),
            Pair("Bundesliga", listOf("bundesliga", "german league")),
            Pair("Ligue 1", listOf("ligue 1", "ligue1", "ligue un", "french league")),
            Pair("Eredivisie", listOf("eredivisie", "dutch league")),
        )
        private val UEFA_GROUP = listOf("all uefa", "uefa competitions", "uefa cups", "european cups", "european competitions", "all european")
        private val UEFA_COMPS = listOf("UEFA Champions League", "UEFA Europa League", "UEFA Conference League", "UEFA Nations League")
        private val NUMBER_WORDS = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
            "eight" to 8, "nine" to 9, "ten" to 10, "fourteen" to 14,
        )

        fun normalise(text: String): String {
            val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
            val noMarks = MARKS.replace(decomposed, "")
            return " " + CLEAN.replace(noMarks.lowercase(), " ").trim() + " "
        }

        private fun wordRegex(phrase: String): Regex = Regex("\\b" + Regex.escape(phrase) + "\\b")
    }

    override fun parse(text: String, tournamentId: Long, now: Long, defaults: TournamentRules): ScanRequest {
        val norm = normalise(text)
        val compResult = competitions(norm)
        val comps = when {
            compResult.first.isNotEmpty() -> compResult.first
            defaults.allowedCompetitions.isNotEmpty() -> defaults.allowedCompetitions
            else -> DEFAULT_COMPETITIONS
        }
        val window = timeWindow(compResult.second, now)
        val wants = wants(norm)
        return ScanRequest(
            tournamentId = tournamentId,
            instruction = text,
            competitions = comps,
            fromTime = window.first,
            toTime = window.second,
            wantSingle = wants[0],
            wantSameGameBuilder = wants[1],
            wantMultiBuilders = wants[2],
            useAi = wants[3],
        )
    }

    /** Returns (competitions in DEFAULT_COMPETITIONS order, text with competition names removed). */
    fun competitions(norm: String): Pair<List<String>, String> {
        var rest = norm
        val found = mutableSetOf<String>()
        for (g in UEFA_GROUP) {
            val r = wordRegex(g)
            if (r.containsMatchIn(rest)) {
                found.addAll(UEFA_COMPS)
                rest = r.replace(rest, " ")
            }
        }
        for (entry in COMPETITION_ALIASES) {
            for (alias in entry.second) {
                val r = wordRegex(alias)
                if (r.containsMatchIn(rest)) {
                    found.add(entry.first)
                    rest = r.replace(rest, " ")
                }
            }
        }
        val ordered = mutableListOf<String>()
        for (c in DEFAULT_COMPETITIONS) if (found.contains(c)) ordered.add(c)
        for (c in found) if (!ordered.contains(c)) ordered.add(c)
        return Pair(ordered, rest)
    }

    private fun startOf(d: LocalDate): Long = d.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun endOf(d: LocalDate): Long = startOf(d.plusDays(1)) - 1L

    private fun dayWindow(d: LocalDate, now: Long): Pair<Long, Long> {
        val start = startOf(d)
        val end = endOf(d)
        return Pair(if (now in start..end) now else start, end)
    }

    /**
     * Returns (fromTime, toTime) in epoch millis. Every time expression in the text is collected and the
     * union is returned (earliest start .. latest end), so "tomorrow, this weekend, this week" covers the
     * whole span instead of stopping at the first word. The span is capped at [MAX_SPAN_DAYS] days and
     * never starts in the past; with no time words (or only past dates) the default is now .. now + 2 days.
     */
    fun timeWindow(norm: String, now: Long): Pair<Long, Long> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val windows = mutableListOf<Pair<Long, Long>>()

        val date = explicitDate(norm, today)
        if (date != null) windows.add(dayWindow(date, now))

        if (wordRegex("tonight").containsMatchIn(norm)) {
            val evening = startOf(today) + 17L * 3_600_000L
            windows.add(Pair(if (now > evening) now else evening, endOf(today)))
        }
        if (wordRegex("today").containsMatchIn(norm)) windows.add(Pair(now, endOf(today)))
        if (wordRegex("tomorrow").containsMatchIn(norm)) windows.add(dayWindow(today.plusDays(1), now))

        if (wordRegex("weekend").containsMatchIn(norm)) {
            val dow = today.dayOfWeek
            var saturday = when (dow) {
                DayOfWeek.SATURDAY -> today
                DayOfWeek.SUNDAY -> today.minusDays(1)
                else -> today.plusDays((DayOfWeek.SATURDAY.value - dow.value).toLong())
            }
            if (wordRegex("next weekend").containsMatchIn(norm) &&
                (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY)
            ) saturday = saturday.plusDays(7)
            val start = startOf(saturday)
            windows.add(Pair(if (now > start) now else start, endOf(saturday.plusDays(1))))
        }

        val nDays = Regex("\\b(?:next|coming)\\s+([0-9]{1,2}|[a-z]+)\\s+days?\\b").find(norm)
            ?: Regex("\\b([0-9]{1,2})\\s+days?\\b").find(norm)
        if (nDays != null) {
            val raw = nDays.groupValues[1]
            val n = raw.toIntOrNull() ?: NUMBER_WORDS[raw]
            if (n != null && n in 1..30) windows.add(Pair(now, now + n.toLong() * DAY_MS))
        }
        if (wordRegex("next week").containsMatchIn(norm)) windows.add(Pair(now, now + 7L * DAY_MS))
        if (wordRegex("this week").containsMatchIn(norm)) {
            val daysToSunday = (DayOfWeek.SUNDAY.value - today.dayOfWeek.value).toLong()
            windows.add(Pair(now, endOf(today.plusDays(daysToSunday))))
        }

        val fallback = Pair(now, now + 2L * DAY_MS)
        if (windows.isEmpty()) return fallback
        var from = windows.minOf { it.first }
        var to = windows.maxOf { it.second }
        if (from < now) from = now
        if (to > from + MAX_SPAN_DAYS * DAY_MS) to = from + MAX_SPAN_DAYS * DAY_MS
        return if (to > from) Pair(from, to) else fallback
    }

    private fun monthIndex(m: String): Int {
        val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        return months.indexOf(m.take(3)) + 1
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? =
        try {
            LocalDate.of(year, month, day)
        } catch (e: Exception) {
            null
        }

    /** Dates without a year are this year, or next year when already in the past. */
    private fun withYear(yearText: String, month: Int, day: Int, today: LocalDate): LocalDate? {
        val y = yearText.toIntOrNull()
        if (y != null) {
            val full = if (y < 100) 2000 + y else y
            return safeDate(full, month, day)
        }
        val d = safeDate(today.year, month, day) ?: return null
        return if (d.isBefore(today)) safeDate(today.year + 1, month, day) else d
    }

    fun explicitDate(norm: String, today: LocalDate): LocalDate? {
        val iso = Regex("\\b([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})\\b").find(norm)
        if (iso != null) {
            val g = iso.groupValues
            return safeDate(g[1].toInt(), g[2].toInt(), g[3].toInt())
        }
        val dotted = Regex("\\b([0-9]{1,2})\\.([0-9]{1,2})\\.([0-9]{4})\\b").find(norm)
        if (dotted != null) {
            val g = dotted.groupValues
            return safeDate(g[3].toInt(), g[2].toInt(), g[1].toInt())
        }
        val slash = Regex("\\b([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{2,4}))?\\b").find(norm)
        if (slash != null) {
            val g = slash.groupValues
            return withYear(g[3], g[2].toInt(), g[1].toInt(), today)
        }
        val dayFirst = Regex("\\b([0-9]{1,2})(?:st|nd|rd|th)?\\s*(?:of\\s+)?" + MONTHS + "\\b\\.?(?:\\s+([0-9]{4}))?").find(norm)
        if (dayFirst != null) {
            val g = dayFirst.groupValues
            return withYear(g[3], monthIndex(g[2]), g[1].toInt(), today)
        }
        val monthFirst = Regex("\\b" + MONTHS + "\\b\\.?\\s+([0-9]{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s+([0-9]{4}))?").find(norm)
        if (monthFirst != null) {
            val g = monthFirst.groupValues
            return withYear(g[3], monthIndex(g[1]), g[2].toInt(), today)
        }
        return null
    }

    /** [wantSingle, wantSameGameBuilder, wantMultiBuilders, useAi]. */
    fun wants(norm: String): BooleanArray {
        var single = true
        var sameGame = true
        var multi = true
        var ai = true
        fun has(pattern: String): Boolean = Regex(pattern).containsMatchIn(norm)

        val onlySingles = has("\\b(only|just)\\s+(a\\s+|the\\s+)?singles?\\b") || has("\\bsingles?\\s+only\\b")
        val onlyBuilders = has("\\b(only|just)\\s+(bet\\s+)?builders?\\b") || has("\\bbuilders?\\s+only\\b")
        val onlySameGame = has("\\b(only|just)\\s+(a\\s+|the\\s+)?same[ -]?game\\b") || has("\\bsame[ -]?game(\\s+builder)?\\s+only\\b")
        val onlyMulti = has("\\b(only|just)\\s+(multis?|accas?|accumulators?|parlays?)\\b") || has("\\b(multis?|accas?|accumulators?)\\s+only\\b")

        when {
            onlySingles -> { sameGame = false; multi = false }
            onlySameGame -> { single = false; multi = false }
            onlyMulti -> { single = false; sameGame = false }
            onlyBuilders -> { single = false }
        }
        if (has("\\b(no|without)\\s+(bet\\s+)?builders?\\b")) { sameGame = false; multi = false }
        if (has("\\b(no|without)\\s+(multis?|accas?|accumulators?|parlays?|multi\\s+builders?)\\b")) multi = false
        if (has("\\b(no|without)\\s+(same[ -]?game)\\b")) sameGame = false
        if (has("\\b(no|without)\\s+singles?\\b")) single = false
        if (has("\\b(no|without)\\s+(ai|claude)\\b") || has("\\boffline\\b")) ai = false
        if (!single && !sameGame && !multi) { single = true; sameGame = true; multi = true }
        return booleanArrayOf(single, sameGame, multi, ai)
    }
}
