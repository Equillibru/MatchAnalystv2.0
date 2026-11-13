package com.rk.betanalyst.ai

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.NewsInsight
import com.rk.betanalyst.core.TeamNews
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Pure helpers for AI research: building the candidate list into the instruction, extracting the JSON object
 * from Claude's final text, and validating it into a NewsInsight. No Android, no network.
 */
object ResearchParser {

    const val MAX_ADJUSTMENT = 0.05
    private const val CANDIDATES_PREFIX = "CANDIDATES:"
    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Adds the engine's candidate "MARKET|pick" keys to the user's instruction (one line, separated by " ;; "). */
    fun researchInstruction(userInstruction: String, candidateKeys: List<String>): String {
        val keys = candidateKeys.map { it.trim() }.filter { it.contains('|') }.distinct()
        return userInstruction.trim() + "\n" + CANDIDATES_PREFIX + " " + keys.joinToString(" ;; ")
    }

    /** Reads the candidate keys back; also returns the instruction without that line. */
    fun splitInstruction(instruction: String): Pair<String, List<String>> {
        val lines = instruction.lines()
        val keys = ArrayList<String>()
        val rest = ArrayList<String>()
        for (l in lines) {
            if (l.trimStart().startsWith(CANDIDATES_PREFIX)) {
                l.trimStart().removePrefix(CANDIDATES_PREFIX).split(";;").map { it.trim() }
                    .filter { it.contains('|') }.forEach { keys.add(it) }
            } else {
                rest.add(l)
            }
        }
        return Pair(rest.joinToString("\n").trim(), keys.distinct())
    }

    /** The first balanced {...} that parses as a JSON object, searching from each '{' (handles prose and ``` fences). */
    fun extractJsonObject(text: String): JsonObject? {
        var start = text.indexOf('{')
        var attempts = 0
        while (start >= 0 && attempts < 20) {
            attempts++
            val end = matchingBrace(text, start)
            if (end > start) {
                val candidate = text.substring(start, end + 1)
                val parsed = try {
                    lenient.parseToJsonElement(candidate) as? JsonObject
                } catch (t: Throwable) {
                    null
                }
                if (parsed != null) return parsed
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    /** Index of the brace closing the one at [open], respecting JSON strings; -1 if unbalanced. */
    private fun matchingBrace(s: String, open: Int): Int {
        var depth = 0
        var inString = false
        var escape = false
        var i = open
        while (i < s.length) {
            val c = s[i]
            if (inString) {
                if (escape) escape = false
                else if (c == '\\') escape = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    /**
     * Validates Claude's JSON into a NewsInsight.
     *  - adjustments: key must be one of [candidates] (when given), |delta| clamped to 0.05, needs a non-blank
     *    reason AND a source URL that appears in [retrievedUrls] (citations or search results); otherwise dropped.
     *  - confidence clamped to 0..1 (default 0.5); missing players trimmed (max 15 per team).
     *  - coach appointment "YYYY-MM-DD" -> coachChangedAt (UTC midnight), ignored if after [now] or unparseable.
     *  - sources = citation URLs plus URLs backing kept adjustments (only URLs actually retrieved).
     * Returns null when nothing usable is present.
     */
    fun toInsight(
        obj: JsonObject,
        fixture: Fixture,
        candidates: List<String>,
        citationUrls: Set<String>,
        retrievedUrls: Set<String>,
        now: Long,
        dropped: MutableList<String>,
    ): NewsInsight? {
        val home = teamNews(obj["home"], fixture.home.id, now)
        val away = teamNews(obj["away"], fixture.away.id, now)

        val adjustments = LinkedHashMap<String, Double>()
        val reasons = LinkedHashMap<String, String>()
        val usedSources = LinkedHashSet<String>()
        val candidateSet = candidates.toSet()
        val arr = obj["adjustments"] as? JsonArray
        if (arr != null) {
            for (el in arr) {
                val a = el as? JsonObject ?: continue
                val key = str(a["key"])?.trim().orEmpty()
                val delta = num(a["delta"])
                val reason = str(a["reason"])?.trim().orEmpty()
                val source = str(a["source"])?.trim().orEmpty()
                when {
                    key.isEmpty() || !key.contains('|') -> dropped.add("adjustment without a valid key")
                    candidateSet.isNotEmpty() && key !in candidateSet -> dropped.add("$key: not an engine candidate")
                    delta == null || delta.isNaN() || delta.isInfinite() || delta == 0.0 -> dropped.add("$key: no usable delta")
                    reason.isEmpty() -> dropped.add("$key: no reason")
                    !source.startsWith("http") -> dropped.add("$key: no source URL")
                    !urlKnown(source, retrievedUrls) -> dropped.add("$key: source not among the pages Claude actually retrieved")
                    else -> {
                        adjustments[key] = delta.coerceIn(-MAX_ADJUSTMENT, MAX_ADJUSTMENT)
                        reasons[key] = reason.take(300)
                        usedSources.add(source)
                    }
                }
            }
        }

        val confidence = (num(obj["confidence"]) ?: 0.5).let { if (it.isNaN()) 0.5 else it.coerceIn(0.0, 1.0) }
        val motivation = str(obj["motivation"])?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() != "null" }?.take(300)
        val summary = str(obj["summary"])?.trim().orEmpty().take(600)
        val lineups = (obj["expectedLineupsConfirmed"] as? JsonPrimitive)?.booleanOrNull ?: false
        val sources = (citationUrls + usedSources).filter { it.startsWith("http") }.distinct().take(20)

        val nothing = home == null && away == null && adjustments.isEmpty() && motivation == null && summary.isEmpty()
        if (nothing) return null
        return NewsInsight(
            fixtureId = fixture.id,
            researchedAt = now,
            homeNews = home,
            awayNews = away,
            expectedLineupsConfirmed = lineups,
            motivation = motivation,
            adjustments = adjustments,
            adjustmentReasons = reasons,
            sources = sources,
            summary = summary,
            confidence = confidence,
        )
    }

    private fun urlKnown(url: String, known: Set<String>): Boolean {
        val n = normUrl(url)
        return known.any { normUrl(it) == n }
    }

    private fun normUrl(u: String): String =
        u.trim().removeSuffix("/").removePrefix("https://").removePrefix("http://").removePrefix("www.").lowercase()

    private fun teamNews(el: JsonElement?, teamId: String, now: Long): TeamNews? {
        val o = el as? JsonObject ?: return null
        val missing = (o["missingPlayers"] as? JsonArray).orEmpty()
            .mapNotNull { str(it)?.trim() }.filter { it.isNotEmpty() }.distinct().take(15)
        val notes = (o["notes"] as? JsonArray).orEmpty()
            .mapNotNull { str(it)?.trim() }.filter { it.isNotEmpty() }.map { it.take(200) }.take(6)
        val coach = str(o["coachAppointed"])?.trim()?.let { parseDay(it, now) }
        if (missing.isEmpty() && notes.isEmpty() && coach == null) return null
        return TeamNews(teamId = teamId, missingPlayers = missing, coachChangedAt = coach, notes = notes)
    }

    private fun parseDay(s: String, now: Long): Long? = try {
        val ms = LocalDate.parse(s.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        if (ms > now) null else ms
    } catch (t: Throwable) {
        null
    }

    private fun str(el: JsonElement?): String? {
        val p = el as? JsonPrimitive ?: return null
        return if (p.isString) p.content else if (p.content == "null") null else p.content
    }

    private fun num(el: JsonElement?): Double? {
        val p = el as? JsonPrimitive ?: return null
        return p.doubleOrNull ?: p.content.trim().toDoubleOrNull()
    }
}
