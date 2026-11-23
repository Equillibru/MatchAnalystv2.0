package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The data side of the AI agent (Agent tab). Pure Kotlin, unit tested on the JVM.
 *
 * The agent never makes a number up and never changes one: every probability it sees and every probability shown on a proposal
 * is the Shared forecast already loaded on the Matches tab (and My model where the phone has one). The agent only CHOOSES picks
 * and explains them. A proposal goes into the normal bet slip, where the server prices it and checks the tournament rules.
 */
object AgentData {
    /** Pick codes the agent may use. They are the keys of [MarketRows.of]. */
    val PICK_CODES = listOf("1", "X", "2", "1X", "X2", "12", "o25", "btts")
    const val MAX_FIXTURES = 25
    const val MAX_LEGS = 12

    private fun r3(x: Double): Double = (x * 1000).roundToInt() / 1000.0
    private fun r2(x: Double): Double = (x * 100).roundToInt() / 100.0

    fun epoch(iso: String): Long = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { Long.MAX_VALUE }

    private fun localTime(iso: String, zone: ZoneId): String = try {
        OffsetDateTime.parse(iso).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH))
    } catch (e: Exception) { iso }

    /** Matches still to be played, in kickoff order. */
    fun upcoming(all: List<FixtureWithForecast>, nowMs: Long): List<FixtureWithForecast> =
        all.filter { epoch(it.kickoffAt) > nowMs }.sortedWith(compareBy({ epoch(it.kickoffAt) }, { it.id }))

    // ---------------- tools ----------------

    /** list_competitions: every competition with matches to come, how many, and the first kickoff. */
    fun listCompetitions(all: List<FixtureWithForecast>, nowMs: Long, zone: ZoneId): JsonObject {
        val up = upcoming(all, nowMs)
        val groups = CompetitionFilter.sections(up).flatMap { it.choices }
        return buildJsonObject {
            putJsonArray("competitions") {
                groups.forEach { ch ->
                    val first = up.firstOrNull { CompetitionFilter.keyOf(it) == ch.key }
                    add(buildJsonObject {
                        put("name", ch.name)
                        put("group", ch.group.title)
                        put("matches", ch.count)
                        first?.let { put("first_kickoff", localTime(it.kickoffAt, zone)) }
                    })
                }
            }
            if (groups.isEmpty()) put("note", "No upcoming matches are loaded. The user may need to sign in or refresh the Matches tab.")
        }
    }

    /** Competitions whose name contains every word of [query] (accents and case ignored). */
    fun matchCompetition(all: List<FixtureWithForecast>, query: String): Set<String> {
        val words = CompetitionFilter.norm(query).split(' ').filter { it.isNotEmpty() && it !in setOf("the", "league", "uefa") }
        val keys = all.map { CompetitionFilter.keyOf(it) }.toSet()
        if (words.isEmpty()) return emptySet()
        val exact = keys.filter { it == CompetitionFilter.norm(query) }.toSet()
        if (exact.isNotEmpty()) return exact
        return keys.filter { k -> words.all { k.contains(it) } }.toSet()
    }

    /** scan_competition: the matches of a competition (or of every competition for "all") in the next [daysAhead] days. */
    fun scanCompetition(
        all: List<FixtureWithForecast>, competition: String, daysAhead: Int, nowMs: Long, zone: ZoneId, my: (Long) -> MlProbs?,
    ): JsonObject {
        val up = upcoming(all, nowMs)
        val until = nowMs + daysAhead.coerceIn(1, 14) * 86_400_000L
        val wantAll = CompetitionFilter.norm(competition).let { it.isEmpty() || it == "all" || it == "any" }
        val keys = if (wantAll) emptySet() else matchCompetition(up, competition)
        if (!wantAll && keys.isEmpty()) {
            return buildJsonObject {
                put("error", "No competition matches \"$competition\". Call list_competitions to see the names.")
            }
        }
        val list = up.filter { (wantAll || CompetitionFilter.keyOf(it) in keys) && epoch(it.kickoffAt) <= until }
        return fixturesResult(list, zone, my, "No matches in the next ${daysAhead.coerceIn(1, 14)} days for that competition.")
    }

    /** find_match: matches whose home or away team name contains the query (or each side of "A v B"). */
    fun findMatch(all: List<FixtureWithForecast>, query: String, nowMs: Long, zone: ZoneId, my: (Long) -> MlProbs?): JsonObject {
        val up = upcoming(all, nowMs)
        val sides = query.split(Regex("\\s+(?:v|vs|vs\\.|-|against)\\s+", RegexOption.IGNORE_CASE)).map { CompetitionFilter.norm(it) }.filter { it.isNotEmpty() }
        val list = up.filter { f ->
            val h = CompetitionFilter.norm(f.homeName); val a = CompetitionFilter.norm(f.awayName)
            sides.isNotEmpty() && sides.all { s -> h.contains(s) || a.contains(s) || s.contains(h) || s.contains(a) }
        }
        return fixturesResult(list, zone, my, "No upcoming match found for \"$query\". Try one team name, or scan its competition.")
    }

    private fun fixturesResult(list: List<FixtureWithForecast>, zone: ZoneId, my: (Long) -> MlProbs?, emptyNote: String): JsonObject =
        buildJsonObject {
            val shown = list.take(MAX_FIXTURES)
            putJsonArray("matches") { shown.forEach { add(fixtureJson(it, zone, my(it.id))) } }
            if (list.size > shown.size) put("note", "Only the first ${shown.size} of ${list.size} matches are listed. Narrow the request.")
            if (list.isEmpty()) put("note", emptyNote)
        }

    /** One match for the agent: ids, names, kickoff and every market with the Shared forecast, the quote and its value. */
    fun fixtureJson(f: FixtureWithForecast, zone: ZoneId, my: MlProbs?): JsonObject = buildJsonObject {
        put("fixture_id", f.id)
        put("match", "${f.homeName} v ${f.awayName}")
        put("competition", f.competition)
        put("kickoff", localTime(f.kickoffAt, zone))
        val rows = MarketRows.of(f)
        if (rows.isEmpty()) put("note", "No Shared forecast for this match yet; it cannot be proposed.")
        putJsonArray("markets") {
            rows.forEach { r ->
                add(buildJsonObject {
                    put("pick", r.key)
                    put("label", r.title)
                    put("chance", r3(r.probability))
                    if (r.odds != null) {
                        put("quote", r2(r.odds))
                        put("value", r3(r.probability * r.odds - 1.0))
                    }
                })
            }
        }
        if (my != null) put("my_model", buildJsonObject {
            put("1", r3(my.home)); put("X", r3(my.draw)); put("2", r3(my.away))
            put("o25", r3(my.over25)); put("btts", r3(my.bttsYes))
        })
    }

    // ---------------- proposals ----------------

    enum class Kind(val label: String) { SINGLE_MATCH("Single-match bet builder"), MULTI_MATCH("Multi-match bet builder") }

    data class ProposedLeg(val fixture: FixtureWithForecast, val row: MarketRow) {
        val leg: ServerLeg get() = MarketRows.leg(fixture, row)
    }

    data class Proposal(
        val kind: Kind,
        val title: String,
        val legs: List<ProposedLeg>,
        val reasoning: String,
        val risk: String?,
        /** Chance that every leg wins, from the Shared forecast; null when it cannot be worked out exactly on the phone. */
        val chance: Double?,
        /** The bookmaker quotes multiplied (different matches only); null when a quote is missing or two legs share a match. */
        val quotes: Double?,
    ) {
        val fairOdds: Double? get() = chance?.takeIf { it > 0 }?.let { 1.0 / it }
    }

    sealed interface Checked {
        data class Ok(val proposal: Proposal) : Checked
        data class Rejected(val problems: List<String>) : Checked
    }

    /** The outcomes of the 90-minute result each result-type pick covers. Null for picks that are not about the result. */
    fun outcomes(code: String): Set<Char>? = when (code) {
        "1" -> setOf('1'); "X" -> setOf('X'); "2" -> setOf('2')
        "1X" -> setOf('1', 'X'); "X2" -> setOf('X', '2'); "12" -> setOf('1', '2')
        else -> null
    }

    /**
     * Chance that all [rows] of ONE match win, from the Shared forecast. Exact only when every leg is about the result (the
     * outcomes are intersected and summed) or there is one leg. Goals and both-teams-score legs mixed with others need the
     * scoreline grid, which only the server has, so the answer is then null (never a guessed product).
     */
    fun sameMatchChance(f: FixtureWithForecast, rows: List<MarketRow>): Double? {
        if (rows.size == 1) return rows[0].probability
        val sets = rows.map { outcomes(it.key) }
        if (sets.any { it == null }) return null
        val both = sets.filterNotNull().reduce { a, b -> a intersect b }
        val fc = f.forecast ?: return null
        var p = 0.0
        for (o in both) p += when (o) { '1' -> fc.home; 'X' -> fc.draw; else -> fc.away } ?: return null
        return p
    }

    /** Checks a proposal from the agent against the loaded matches. Every problem is named so the agent can correct it. */
    fun check(
        all: List<FixtureWithForecast>, kindText: String?, title: String?, legsJson: JsonArray?, reasoning: String?, risk: String?, nowMs: Long,
    ): Checked {
        val problems = ArrayList<String>()
        val kind = when (kindText?.lowercase(Locale.ROOT)) {
            "single_match", "single-match", "single" -> Kind.SINGLE_MATCH
            "multi_match", "multi-match", "multi" -> Kind.MULTI_MATCH
            else -> { problems.add("type must be single_match or multi_match"); null }
        }
        val byId = all.associateBy { it.id }
        val legs = ArrayList<ProposedLeg>()
        val raw = legsJson ?: JsonArray(emptyList())
        if (raw.isEmpty()) problems.add("legs is empty")
        if (raw.size > MAX_LEGS) problems.add("at most $MAX_LEGS legs")
        raw.forEachIndexed { i, e ->
            val o = e as? JsonObject
            val id = (o?.get("fixture_id") as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
            val code = (o?.get("pick") as? JsonPrimitive)?.contentOrNull?.trim()
            val f = id?.let { byId[it] }
            if (f == null) { problems.add("leg ${i + 1}: unknown fixture_id $id"); return@forEachIndexed }
            if (code == null || code !in PICK_CODES) { problems.add("leg ${i + 1}: pick must be one of ${PICK_CODES.joinToString()}"); return@forEachIndexed }
            if (epoch(f.kickoffAt) <= nowMs) { problems.add("leg ${i + 1}: ${f.homeName} v ${f.awayName} has already kicked off"); return@forEachIndexed }
            val row = MarketRows.of(f).firstOrNull { it.key == code }
            when {
                row == null -> problems.add("leg ${i + 1}: no Shared forecast for pick $code in ${f.homeName} v ${f.awayName}")
                legs.any { it.fixture.id == f.id && it.row.key == code } -> problems.add("leg ${i + 1}: the same pick twice")
                else -> legs.add(ProposedLeg(f, row))
            }
        }
        val byFixture = legs.groupBy { it.fixture.id }
        byFixture.values.forEach { ls ->
            val sets = ls.mapNotNull { outcomes(it.row.key) }
            if (sets.size > 1 && sets.reduce { a, b -> a intersect b }.isEmpty()) {
                problems.add("${ls[0].fixture.homeName} v ${ls[0].fixture.awayName}: ${ls.joinToString(" and ") { it.row.key }} cannot all win")
            }
        }
        if (kind == Kind.SINGLE_MATCH && byFixture.size > 1) problems.add("a single_match builder must use one match only")
        if (kind == Kind.MULTI_MATCH && byFixture.size < 2 && legs.isNotEmpty()) problems.add("a multi_match builder needs at least two different matches")
        if (problems.isNotEmpty() || kind == null) return Checked.Rejected(problems)

        val perMatch = byFixture.values.map { ls -> sameMatchChance(ls[0].fixture, ls.map { it.row }) }
        val chance = if (perMatch.any { it == null }) null else perMatch.fold(1.0) { a, b -> a * b!! }
        val quotes = if (byFixture.values.all { it.size == 1 } && legs.all { it.row.odds != null }) legs.fold(1.0) { a, l -> a * l.row.odds!! } else null
        return Checked.Ok(
            Proposal(
                kind, title?.trim().takeUnless { it.isNullOrEmpty() } ?: kind.label, legs,
                reasoning?.trim().orEmpty(), risk?.trim()?.lowercase(Locale.ROOT)?.takeIf { it in setOf("low", "medium", "high") }, chance, quotes,
            ),
        )
    }

    /** What propose_bet answers the agent: accepted with the numbers the user sees, or the problems to fix. */
    fun checkedJson(c: Checked): JsonObject = when (c) {
        is Checked.Rejected -> buildJsonObject {
            put("accepted", false)
            putJsonArray("problems") { c.problems.forEach { add(JsonPrimitive(it)) } }
        }
        is Checked.Ok -> buildJsonObject {
            put("accepted", true)
            put("shown_to_user", true)
            c.proposal.chance?.let { put("chance_all_win", r3(it)) }
            c.proposal.fairOdds?.let { put("fair_odds", r2(it)) }
            c.proposal.quotes?.let { put("quotes_multiplied", r2(it)) }
            if (c.proposal.chance == null) put("note", "The phone cannot combine these same-match legs exactly; the server prices them in the bet slip.")
        }
    }

    // ---------------- wording ----------------

    fun pct(p: Double): String = "${(p * 100).roundToInt()}%"
    fun odds(o: Double): String = String.format(Locale.US, "%.2f", o)

    /** One line under a proposal: chance, fair price and quotes, only the numbers that exist. */
    fun summary(p: Proposal): String {
        val parts = ArrayList<String>()
        p.chance?.let { parts.add("Chance all win ${pct(it)}") }
        p.fairOdds?.let { parts.add("fair ${odds(it)}") }
        p.quotes?.let { parts.add("quotes ${odds(it)}") }
        if (p.chance == null) parts.add("the server prices this combination")
        return parts.joinToString("  ·  ")
    }

    fun intOf(o: JsonObject, key: String): Int? = (o[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
    fun strOf(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull

    /** The tool definitions sent to Claude. */
    fun toolsJson(): JsonArray = buildJsonArray {
        add(tool("list_competitions", "List the competitions that have upcoming matches loaded in the app, with match counts.", buildJsonObject {
            put("type", "object"); put("properties", buildJsonObject { })
        }))
        add(tool(
            "scan_competition",
            "Scan one competition (or \"all\") for the next days. Returns each match with fixture_id and every market: pick code, " +
                "Shared forecast chance, bookmaker quote and value (chance x quote - 1; above 0 means the quote beats the forecast).",
            buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("competition", buildJsonObject { put("type", "string"); put("description", "Competition name or part of it, e.g. \"Premier League\", or \"all\"") })
                    put("days_ahead", buildJsonObject { put("type", "integer"); put("description", "1 to 14, default 7") })
                })
                putJsonArray("required") { add(JsonPrimitive("competition")) }
            },
        ))
        add(tool(
            "find_match",
            "Find an upcoming match by team name (\"Arsenal\" or \"Arsenal v Chelsea\"). Returns the same data as scan_competition.",
            buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { put("query", buildJsonObject { put("type", "string") }) })
                putJsonArray("required") { add(JsonPrimitive("query")) }
            },
        ))
        add(tool(
            "propose_bet",
            "Show the user a bet they can add to their bet slip with one tap. Use it for every bet you recommend. type single_match = " +
                "several picks in ONE match; multi_match = picks across two or more matches. Each leg is a fixture_id and a pick code " +
                "(${PICK_CODES.joinToString()}). The app checks it and answers with the combined chance, or with problems to fix.",
            buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("type", buildJsonObject { put("type", "string"); putJsonArray("enum") { add(JsonPrimitive("single_match")); add(JsonPrimitive("multi_match")) } })
                    put("title", buildJsonObject { put("type", "string"); put("description", "Short name, e.g. \"Safer Saturday treble\"") })
                    put("legs", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("fixture_id", buildJsonObject { put("type", "integer") })
                                put("pick", buildJsonObject { put("type", "string"); putJsonArray("enum") { PICK_CODES.forEach { add(JsonPrimitive(it)) } } })
                            })
                            putJsonArray("required") { add(JsonPrimitive("fixture_id")); add(JsonPrimitive("pick")) }
                        })
                    })
                    put("risk", buildJsonObject { put("type", "string"); putJsonArray("enum") { add(JsonPrimitive("low")); add(JsonPrimitive("medium")); add(JsonPrimitive("high")) } })
                    put("reasoning", buildJsonObject { put("type", "string"); put("description", "Two or three short sentences, using only numbers from the tools") })
                })
                putJsonArray("required") { add(JsonPrimitive("type")); add(JsonPrimitive("legs")); add(JsonPrimitive("reasoning")) }
            },
        ))
    }

    private fun tool(name: String, description: String, schema: JsonElement): JsonObject = buildJsonObject {
        put("name", name); put("description", description); put("input_schema", schema)
    }

    fun systemPrompt(today: String): String = """
You are the Bet Analyst agent inside an Android app for a football betting game played with friends for VIRTUAL money only.
Today is $today (the user's local time). You help the user scan a competition or a specific match and build either a
single-match bet builder (several picks in one match) or a multi-match bet builder (picks across several matches).

How to work:
- Use the tools for every fact. list_competitions shows what is loaded; scan_competition and find_match return matches with
  fixture_id and markets. Never invent a match, a number, an injury or news. If the data is missing, say so.
- "chance" is the Shared forecast, the same for every user; bets in the app are priced from it. "quote" is a bookmaker price
  and may be missing. "value" above 0 means the quote pays more than the forecast says it is worth. "my_model" is the user's
  on-phone model, a second opinion only.
- Every bet you recommend MUST be sent with propose_bet so the user can add it to the slip in one tap. If propose_bet answers
  with problems, fix them and call it again.
- Prefer double chance (1X, X2) over a straight win when the straight win is close to a coin flip; draws are the main risk.
  Singles below odds 1.35 are poor in this game. Each extra leg lowers the chance; say the combined chance plainly.
- For a multi-match builder offer at most three proposals (for example lower, medium and higher risk) unless asked for more.
- Only these markets exist: result (1, X, 2), double chance (1X, X2, 12), over 2.5 goals (o25), both teams to score (btts).
  Corners, cards and player markets are not available.
- Final prices, stake limits and the tournament's rules are checked by the server in the bet slip; tell the user that briefly
  when it matters. Never encourage chasing losses or bigger stakes.
- Answer in short plain sentences for a phone screen. No tables. Give percentages as whole numbers.
- Send at most ONE propose_bet call per reply, with reasoning of at most two short sentences; after it is accepted you may
  propose the next one. Keep each reply under about 120 words.
""".trim()
}
