package com.rk.betanalyst.v2

import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure logic and wording of the 17 Nov declutter (docs/v2/mobile/DECLUTTER.md): the create-tournament steps, the short review
 * and the short sentences used instead of long paragraphs. No Android classes, so it is unit tested on the JVM.
 */
enum class CreateStep(val title: String, val fields: Set<String>) {
    NAME_DATES("Name and dates", setOf("name", "dates")),
    COMPETITIONS("Competitions", setOf("competition_ids")),
    RULES("Rules", setOf("starting_balance", "allowed_markets", "staking_rule", "odds_cap", "prizes")),
    REVIEW("Review", emptySet());

    val number: Int get() = ordinal + 1
    fun next(): CreateStep? = values().getOrNull(ordinal + 1)
    fun previous(): CreateStep? = values().getOrNull(ordinal - 1)

    companion object {
        const val COUNT = 4
        fun fromIndex(i: Int): CreateStep = values().getOrNull(i) ?: NAME_DATES
    }
}

object CreateSteps {
    /** "Step 2 of 4  ·  Competitions" */
    fun progress(step: CreateStep) = "Step ${step.number} of ${CreateStep.COUNT}  ·  ${step.title}"

    /** Only the problems that belong to the fields on [step]. */
    fun problemsFor(step: CreateStep, all: List<FormProblem>): List<FormProblem> = all.filter { it.field in step.fields }

    /** The step that shows [field] (a server answer can name any field). Unknown fields go to the first step. */
    fun stepOfField(field: String): CreateStep = CreateStep.values().firstOrNull { field in it.fields } ?: CreateStep.NAME_DATES

    /** The earliest step that has a problem, or null when the whole form is valid. */
    fun firstStepWithProblem(all: List<FormProblem>): CreateStep? =
        CreateStep.values().firstOrNull { s -> all.any { it.field in s.fields } }

    /** Competition presets for the one-tap choices. [international] is the set of ids of national-team competitions. */
    fun preset(all: List<Int>, international: Set<Int>, which: Preset): Set<Int> = when (which) {
        Preset.ALL -> all.toSet()
        Preset.CLUBS -> all.filter { it !in international }.toSet()
        Preset.NATIONAL -> all.filter { it in international }.toSet()
    }
    enum class Preset { ALL, CLUBS, NATIONAL }

    /** True when every rule is still the default offered by the form. */
    fun isStandard(f: TournamentForm): Boolean {
        val d = TournamentForm.initial(f.startDate)
        return f.startingBalance.trim() == d.startingBalance && f.markets == d.markets && !f.staking &&
            f.oddsCap.trim() == d.oddsCap && TournamentForms.cleanPrizes(f.prizes).isEmpty()
    }

    /** Four short lines for the Rules step; the same words whether or not the user changed anything. */
    fun rulesInShort(f: TournamentForm): List<String> {
        val bal = TournamentForms.parseAmount(f.startingBalance)?.toDouble()
        val n = f.markets.size
        return listOf(
            if (bal != null) "Everyone starts with ${TournamentSentences.amount(bal)} of virtual money." else "Choose a starting balance.",
            when (n) { 0 -> "No bet types are allowed yet."; TOURNAMENT_MARKETS.size -> "All ${TOURNAMENT_MARKETS.size} bet types are allowed."; else -> "$n of ${TOURNAMENT_MARKETS.size} bet types are allowed." },
            if (f.staking) "Every bet must stake a minimum share of the balance." else "Members choose any stake up to their balance.",
            "One bet can pay at most ${TournamentForms.parseAmount(f.oddsCap)?.toDouble()?.let { TournamentSentences.amount(it) } ?: "?"} times its stake.",
        )
    }

    private val day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** The three lines at the top of the Review step. The full rules sit under "All the rules". */
    fun reviewHeadline(f: TournamentForm, competitionCount: Int): List<String> {
        val bal = TournamentForms.parseAmount(f.startingBalance)?.toDouble() ?: 0.0
        return listOf(
            "Runs from ${day.format(f.startDate)} to ${day.format(f.endDate)}.",
            if (competitionCount == 1) "1 competition." else "$competitionCount competitions.",
            "Everyone starts with ${TournamentSentences.amount(bal)} of virtual money.",
        )
    }
}

/** Short wording added by the declutter. Kept here so the banned-word test can read it. */
object DeclutterText {
    const val TERMS_SHORT = "Match Analyst is a game. All money in it is virtual and cannot be exchanged for anything real. The app does not place bets with any bookmaker."
    const val TERMS_READ = "Read the terms"
    const val SHORTCUT = "Use the standard setup"
    const val CHANGE_RULES = "Change the rules"
    const val PRIZES = "Prizes (optional)"
    const val ALL_RULES = "All the rules"
    const val DETAILS = "Details"
    const val MORE = "More"
    const val JOIN_RULES = "See the rules"
    const val RULES_NOTE_SHORT = "Rules cannot be changed after you create the tournament."
    const val MATCH_MORE = "More ways to find matches"
    const val NO_CODE_SHORT = "No invite code yet."

    val all: List<String> = listOf(
        TERMS_SHORT, TERMS_READ, SHORTCUT, CHANGE_RULES, PRIZES, ALL_RULES, DETAILS, MORE, JOIN_RULES, RULES_NOTE_SHORT, MATCH_MORE, NO_CODE_SHORT,
    )

    /** Tournament card status, from the server status and the end date. */
    fun status(serverStatus: String, endsAtIso: String, nowMs: Long): String {
        if (serverStatus != "open") return "Ended"
        val end = runCatching { java.time.OffsetDateTime.parse(endsAtIso).toInstant().toEpochMilli() }.getOrNull()
        return if (end != null && end < nowMs) "Ended" else "Open"
    }

    fun members(n: Int?): String? = n?.let { "$it ${if (it == 1) "member" else "members"}" }
}

/** Route-independent helper for the zone name shown once, on the review step. */
fun zoneLine(zone: ZoneId): String = "Times use your phone's time zone (${zone.id})."

/** Sections of the Markets list on match detail: the match result first, the rest closed until opened. */
object MarketGroups {
    private val order = listOf(
        "match_result" to "Match result",
        "double_chance" to "Double chance",
        "total_goals" to "Goals",
        "btts" to "Both teams to score",
    )

    /** Section title and its rows, in the fixed order above. Sections with no row are left out; unknown markets go last. */
    fun group(rows: List<MarketRow>): List<Pair<String, List<MarketRow>>> {
        val out = ArrayList<Pair<String, List<MarketRow>>>()
        for ((key, title) in order) rows.filter { it.market == key }.takeIf { it.isNotEmpty() }?.let { out.add(title to it) }
        val rest = rows.filter { r -> order.none { it.first == r.market } }
        if (rest.isNotEmpty()) out.add("Other" to rest)
        return out
    }

    /** Section title with the number of picks made in it: "Goals  ·  1 chosen". */
    fun title(base: String, chosen: Int): String = if (chosen > 0) "$base  ·  $chosen chosen" else base
}
