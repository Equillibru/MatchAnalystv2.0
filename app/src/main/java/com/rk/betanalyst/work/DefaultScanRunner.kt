package com.rk.betanalyst.work

import android.content.Context
import android.util.Log
import com.rk.betanalyst.ai.ClaudeAnalyst
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.NewsInsight
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.Market
import com.rk.betanalyst.ai.ResearchParser
import com.rk.betanalyst.ai.AiSettings
import com.rk.betanalyst.core.AiAnalyst
import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.FootballDataGateway
import com.rk.betanalyst.core.LearnedParams
import com.rk.betanalyst.core.Learner
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.PredictionEngine
import com.rk.betanalyst.core.ScanRepository
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanRunner
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TrackerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * End-to-end scan: save request -> fixtures -> match inputs -> analyse -> suggest -> AI review -> save -> notify.
 * Never throws (except coroutine cancellation): every failure comes back as DataResult.Err whose message names
 * the stage that failed and why. Problems that only affect part of the scan become notes on the SuggestionSet.
 * All failures are logged with tag "Scan".
 */
class DefaultScanRunner(
    private val context: Context,
    private val football: FootballDataGateway,
    private val engine: PredictionEngine,
    private val learner: Learner,
    private val ai: AiAnalyst,
    private val tracker: TrackerRepository,
    private val scans: ScanRepository,
) : ScanRunner {

    private val _progress = MutableStateFlow<String?>(null)

    /** Human-readable progress of the scan in flight ("Analysing 3 of 12: A v B"), null when idle. Optional for the UI. */
    val progress: StateFlow<String?> = _progress.asStateFlow()

    override suspend fun run(request: ScanRequest, notify: Boolean): DataResult<SuggestionSet> =
        run(request, notify, DEFAULT_ALERT_THRESHOLD, null)

    /**
     * Same as [run] but with the schedule's alert threshold. [alertTitle] overrides the notification title.
     * Used by ScanWorker; the ScanRunner interface has no threshold parameter.
     */
    suspend fun run(
        request: ScanRequest,
        notify: Boolean,
        alertThreshold: Double,
        alertTitle: String?,
    ): DataResult<SuggestionSet> {
        return try {
            runInternal(request, notify, alertThreshold, alertTitle)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Scan failed (unexpected)", t)
            DataResult.Err("Scan failed unexpectedly: ${describe(t)}")
        } finally {
            _progress.value = null
        }
    }

    /** Thrown inside the runner to stop at a stage with a readable message. */
    private class StageFailure(val err: DataResult.Err) : Exception(err.message)

    /** Runs one stage; any exception becomes "<stage> failed: <reason>". */
    private suspend fun <T> stage(name: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: StageFailure) {
        throw e
    } catch (t: Throwable) {
        Log.e(TAG, "Stage '$name' failed", t)
        throw StageFailure(DataResult.Err("$name failed: ${describe(t)}"))
    }

    private suspend fun runInternal(
        request: ScanRequest,
        notify: Boolean,
        alertThreshold: Double,
        alertTitle: String?,
    ): DataResult<SuggestionSet> = try {
        scan(request, notify, alertThreshold, alertTitle)
    } catch (e: StageFailure) {
        e.err
    }

    private suspend fun scan(
        request: ScanRequest,
        notify: Boolean,
        alertThreshold: Double,
        alertTitle: String?,
    ): DataResult<SuggestionSet> {
        val now = System.currentTimeMillis()
        val started = now
        _progress.value = "Preparing scan…"

        // ---- 0. tournament + request
        val tournament: Tournament = stage("Loading the tournament") { tracker.tournament(request.tournamentId) }
            ?: return DataResult.Err("Tournament not found. Create or select a tournament first.")
        val rules = tournament.rules
        val competitions = request.competitions.ifEmpty { rules.allowedCompetitions }
        // Sane window: never in the past, never empty.
        val from = maxOf(request.fromTime, now - 30L * MINUTE_MS)
        val to = if (request.toTime > from) request.toTime else from + 2L * DAY_MS
        val normalized = request.copy(competitions = competitions, fromTime = from, toTime = to)
        val requestId = stage("Saving the scan request") { scans.saveRequest(normalized) }
        val saved = normalized.copy(id = requestId)

        val notes = ArrayList<String>()

        // ---- 1. fixtures
        _progress.value = "Loading fixtures…"
        val fixturesResult = stage("Loading fixtures") { football.fixtures(competitions, from, to) }
        var gatewayWarnings: List<String> = emptyList()
        val fixtures: List<Fixture> = when (fixturesResult) {
            is DataResult.Err -> {
                Log.e(TAG, "fixtures: ${fixturesResult.message}")
                return DataResult.Err(
                    "Could not load fixtures for ${compLabel(competitions)} (${windowLabel(from, to)}): " + friendly(fixturesResult),
                    fixturesResult.missingKey,
                )
            }
            is DataResult.Ok -> {
                gatewayWarnings = fixturesResult.warnings
                notes.addAll(fixturesResult.warnings)
                fixturesResult.value
            }
        }

        val wanted: List<Fixture> = if (saved.fixtureIds.isNotEmpty()) {
            val ids = saved.fixtureIds.toSet()
            val chosen = fixtures.filter { it.id in ids }.sortedBy { it.kickoff }
            val missing = ids.size - chosen.size
            if (missing > 0) notes.add("$missing of the ${ids.size} chosen fixtures were not returned by the data providers for this window.")
            chosen.filter { it.status != FixtureStatus.FINISHED && it.status != FixtureStatus.CANCELLED }
        } else {
            fixtures.filter { isUpcoming(it, now) }.sortedBy { it.kickoff }
        }

        if (wanted.isEmpty()) {
            val msg = StringBuilder()
            if (saved.fixtureIds.isNotEmpty()) {
                msg.append("None of the ${saved.fixtureIds.size} chosen fixtures could be found (or they have finished) between ${windowLabel(from, to)}.")
            } else if (fixtures.isNotEmpty()) {
                msg.append("Found ${fixtures.size} fixtures for ${compLabel(competitions)} between ${windowLabel(from, to)}, but all have already started, finished or been postponed.")
            } else {
                msg.append("No ${fixtureNoun(competitions)} between ${windowLabel(from, to)}.")
            }
            if (gatewayWarnings.isNotEmpty()) {
                msg.append("\nData source notes:\n")
                msg.append(gatewayWarnings.distinct().take(8).joinToString("\n") { "• $it" })
            } else {
                msg.append("\nTry a longer period (e.g. \"next 7 days\") or other competitions.")
            }
            Log.e(TAG, msg.toString())
            return DataResult.Err(msg.toString())
        }

        val capped = if (saved.fixtureIds.isNotEmpty()) wanted.take(MAX_CHOSEN_FIXTURES) else wanted.take(MAX_FIXTURES)
        if (wanted.size > capped.size) {
            notes.add("Only the first ${capped.size} of ${wanted.size} fixtures were analysed to save API quota.")
        }

        // ---- 2. analyse each fixture
        val params: LearnedParams = try {
            scans.learnedParams()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "learnedParams failed, using defaults", t)
            notes.add("Learned parameters could not be loaded (${describe(t)}); default model settings used.")
            LearnedParams()
        }
        val analyses = ArrayList<MatchAnalysis>()
        val inputs = ArrayList<MatchInput>()   // parallel to analyses (same index)
        val inputErrors = ArrayList<DataResult.Err>()
        for ((index, fixture) in capped.withIndex()) {
            val label = "${fixture.home.name} v ${fixture.away.name}"
            if (System.currentTimeMillis() - started > MAX_ANALYSIS_MS) {
                notes.add("Time limit reached: ${capped.size - index} fixtures were not analysed (provider rate limits). Scan fewer competitions or a shorter period.")
                break
            }
            _progress.value = "Analysing ${index + 1} of ${capped.size}: $label"
            val input = try {
                football.matchInput(fixture)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "matchInput crashed for $label", t)
                DataResult.Err("data loading crashed (${describe(t)})")
            }
            when (input) {
                is DataResult.Err -> {
                    inputErrors.add(input)
                    notes.add("$label skipped: ${input.message}")
                }
                is DataResult.Ok -> {
                    input.warnings.forEach { w -> notes.add("$label: $w") }
                    try {
                        val a = engine.analyse(input.value, params, rules, now)
                        analyses.add(a)
                        inputs.add(input.value)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "analyse failed for $label", t)
                        notes.add("$label skipped: analysis error (${describe(t)}).")
                    }
                }
            }
        }
        if (analyses.isEmpty()) {
            val first = inputErrors.firstOrNull()
            val header = "Found ${capped.size} fixtures, but none could be analysed."
            val details = notes.filter { it.contains("skipped") }.distinct().take(6).joinToString("\n") { "• $it" }
            return if (first != null) {
                DataResult.Err("$header\n${friendly(first)}" + if (details.isNotEmpty()) "\n$details" else "", first.missingKey)
            } else {
                DataResult.Err(if (details.isNotEmpty()) "$header\n$details" else header)
            }
        }

        // ---- 3. suggest
        _progress.value = "Building suggestions…"
        val balance = try {
            tracker.currentBalance(tournament.id)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "currentBalance failed", t)
            notes.add("Balance could not be read (${describe(t)}); stake suggestion uses the start balance.")
            tournament.startBalance
        }
        // ---- 2b. optional AI web research on the fixtures that matter most, then re-analyse them
        if (saved.useAiResearch) {
            if (System.currentTimeMillis() - started > MAX_RESEARCH_START_MS) {
                notes.add("AI research skipped: the data stage already took too long (time limit).")
            } else {
                try {
                    researchFixtures(saved, rules, balance, now, params, inputs, analyses, notes)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.e(TAG, "AI research stage failed", t)
                    notes.add("AI research failed: ${describe(t)}. Suggestions use the data providers only.")
                }
            }
            _progress.value = "Building suggestions…"
        }

        var set: SuggestionSet = stage("Building suggestions") {
            engine.suggest(saved, analyses, rules, balance, now)
        }
        val allNotes = ArrayList<String>()
        if (set.single == null && set.sameGameBuilder == null && set.multiBuilders.isEmpty()) {
            val excluded = analyses.count { it.excluded }
            allNotes.add(
                "No picks passed the rules: ${analyses.size} matches analysed" +
                    (if (excluded > 0) ", $excluded excluded by hard rules (coach change / derby)" else "") +
                    ". See the notes below for the reasons (often missing odds or too few eligible matches)."
            )
        }
        allNotes.addAll(set.notes)
        allNotes.addAll(notes)
        set = set.copy(
            scanRequestId = requestId,
            tournamentId = tournament.id,
            notes = allNotes.distinct().take(MAX_NOTES),
        )

        // ---- 4. optional AI review (never fails the scan)
        if (saved.useAi) {
            _progress.value = "Asking Claude for a review…"
            val lessons = try {
                learner.lessons(params, scans.settledSince(now - LESSON_WINDOW_MS))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "lessons failed", t)
                emptyList()
            }
            val review = try {
                ai.review(set, analyses, lessons, saved.instruction)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "AI review crashed", t)
                null
            }
            set = if (review != null) {
                set.copy(aiReview = review)
            } else {
                val why = (ai as? ClaudeAnalyst)?.lastError
                    ?: "not signed in, refused by the server, or the request failed"
                set.copy(notes = set.notes + "AI review not available: $why.")
            }
        }

        // ---- 5. save
        _progress.value = "Saving…"
        val toSave = set
        val id = stage("Saving the suggestions") { scans.saveSuggestions(toSave) }
        set = set.copy(id = id)

        // ---- 6. notify (never fails the scan)
        if (notify) {
            try {
                val best = bestProbability(set)
                if (best != null && best >= alertThreshold) {
                    val title = alertTitle ?: "Pick above ${pct(alertThreshold)}: ${tournament.name}"
                    Notifications.showSuggestionAlert(context, set, title)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "notification failed", t)
            }
        }
        return DataResult.Ok(set, set.notes)
    }

    /**
     * Researches up to AiSettings.maxFixturesResearchedPerScan fixtures with Claude web search:
     * the fixtures used by a preliminary suggestion set first (single, alternatives, builder legs), then the
     * remaining non-excluded fixtures by their best probability. Each researched input gets the insight and
     * merged team news, and is re-analysed in place.
     */
    private suspend fun researchFixtures(
        request: ScanRequest,
        rules: TournamentRules,
        balance: Double,
        now: Long,
        params: LearnedParams,
        inputs: MutableList<MatchInput>,
        analyses: MutableList<MatchAnalysis>,
        notes: MutableList<String>,
    ) {
        val claude = ai as? ClaudeAnalyst
        if (claude != null && !claude.hasKey()) {
            notes.add("AI research skipped: sign in to use Claude.")
            return
        }
        val aiSettings = claude?.aiSettings ?: AiSettings(context)
        if (!aiSettings.researchEnabled) {
            notes.add("AI research is switched off in the AI settings.")
            return
        }
        val limit = aiSettings.maxFixturesResearchedPerScan
        if (limit <= 0) return
        if (aiSettings.overBudget()) {
            notes.add("AI research skipped: monthly AI budget reached. ${aiSettings.spendLine()}.")
            return
        }
        val preliminary: SuggestionSet? = try {
            engine.suggest(request, analyses, rules, balance, now)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "preliminary suggest failed", t)
            null
        }
        val order = researchOrder(preliminary, analyses, limit)
        if (order.isEmpty()) {
            notes.add("AI research: no eligible fixtures to research.")
            return
        }

        val researched = ArrayList<String>()
        val failures = ArrayList<String>()
        var cost = 0.0
        var cachedCount = 0
        val researchStarted = System.currentTimeMillis()
        for ((n, idx) in order.withIndex()) {
            val input = inputs[idx]
            val label = "${input.fixture.home.name} v ${input.fixture.away.name}"
            if (System.currentTimeMillis() - researchStarted > MAX_RESEARCH_MS) {
                failures.add("time limit reached; ${order.size - n} fixtures not researched")
                break
            }
            _progress.value = "Researching $label (${n + 1}/${order.size})…"
            val keys = candidateKeys(preliminary, analyses[idx])
            val instruction = ResearchParser.researchInstruction(request.instruction, keys)
            val insight = try {
                ai.research(input, instruction)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "research crashed for $label", t)
                null
            }
            if (claude != null) {
                cost += claude.lastResearchCostUsd
                if (claude.lastResearchCached) cachedCount++
            }
            if (insight == null) {
                val why = claude?.lastResearchError ?: "no result"
                failures.add("$label: $why")
                // Errors that will repeat for every fixture: stop spending.
                if (why.startsWith("monthly AI budget") || why.startsWith("HTTP 40") || why.startsWith("not signed in") || why.startsWith("Claude is not available") || why.startsWith("The monthly Claude budget")) break
                continue
            }
            val merged = mergeInsight(input, insight)
            try {
                val a = engine.analyse(merged, params, rules, now)
                inputs[idx] = merged
                analyses[idx] = a
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "re-analyse with insight failed for $label", t)
                failures.add("$label: re-analysis with the news failed (${describe(t)}); original analysis kept")
                continue
            }
            val adj = insight.adjustments.size
            researched.add(
                "$label (" + (if (adj > 0) "$adj probability nudge${if (adj > 1) "s" else ""}" else "no nudges") +
                    ", confidence ${pct(insight.confidence)}, ${insight.sources.size} sources)"
            )
            // Note lines start with "News: " and carry plain http(s) URLs (the UI makes them tappable).
            if (insight.summary.isNotBlank()) notes.add("News: $label — ${insight.summary}")
            if (insight.motivation != null) notes.add("News: $label — motivation: ${insight.motivation}")
            for ((k, d) in insight.adjustments) {
                val reason = insight.adjustmentReasons[k].orEmpty()
                val sign = if (d >= 0) "+" else ""
                notes.add("News: $label — $k $sign${String.format(Locale.US, "%.1f", d * 100.0)} pts (before confidence scaling): $reason")
            }
            if (insight.sources.isNotEmpty()) notes.add("News: $label — sources: " + insight.sources.take(8).joinToString(" "))
        }
        if (researched.isNotEmpty()) notes.add("AI web research on ${researched.size} fixtures: " + researched.joinToString("; ") + ".")
        if (failures.isNotEmpty()) notes.add("AI research problems: " + failures.joinToString("; ") + ".")
        notes.add(
            "AI research cost this scan ≈ ${AiSettings.usd(cost)}" +
                (if (cachedCount > 0) " ($cachedCount from the 6 h cache, free)" else "") +
                ". ${aiSettings.spendLine()}."
        )
    }

    /** Indices into [analyses]: fixtures in the preliminary set first, then the best remaining ones. */
    private fun researchOrder(preliminary: SuggestionSet?, analyses: List<MatchAnalysis>, limit: Int): List<Int> {
        val indexById = HashMap<String, Int>()
        analyses.forEachIndexed { i, a -> if (!indexById.containsKey(a.fixture.id)) indexById[a.fixture.id] = i }
        val ordered = LinkedHashSet<Int>()
        fun addId(id: String) {
            val i = indexById[id] ?: return
            if (!analyses[i].excluded) ordered.add(i)
        }
        if (preliminary != null) {
            preliminary.single?.let { addId(it.fixtureId) }
            preliminary.sameGameBuilder?.legs?.forEach { addId(it.fixtureId) }
            preliminary.singleAlternatives.forEach { addId(it.fixtureId) }
            preliminary.multiBuilders.forEach { b -> b.legs.forEach { addId(it.fixtureId) } }
        }
        analyses.indices
            .filter { !analyses[it].excluded && it !in ordered }
            .sortedByDescending { i ->
                analyses[i].selections
                    .filter { it.market in RESEARCH_MARKETS && !it.modelProbability.isNaN() }
                    .maxOfOrNull { it.modelProbability } ?: 0.0
            }
            .forEach { ordered.add(it) }
        return ordered.take(limit)
    }

    /** "MARKET|pick" keys Claude may nudge: this fixture's legs in the preliminary set, then its top selections. */
    private fun candidateKeys(preliminary: SuggestionSet?, analysis: MatchAnalysis): List<String> {
        val id = analysis.fixture.id
        val keys = LinkedHashSet<String>()
        fun add(s: Selection) {
            if (s.fixtureId == id) keys.add("${s.market.name}|${s.pick}")
        }
        if (preliminary != null) {
            preliminary.single?.let { add(it) }
            preliminary.singleAlternatives.forEach { add(it) }
            preliminary.sameGameBuilder?.legs?.forEach { add(it) }
            preliminary.multiBuilders.forEach { b -> b.legs.forEach { add(it) } }
        }
        analysis.selections
            .filter { it.market in RESEARCH_MARKETS && !it.modelProbability.isNaN() }
            .sortedByDescending { it.modelProbability }
            .forEach { if (keys.size < MAX_CANDIDATE_KEYS) add(it) }
        return keys.toList()
    }

    private fun friendly(err: DataResult.Err): String {
        val key = err.missingKey ?: return err.message
        return "Add your ${providerName(key)} key in Settings. (${err.message})"
    }

    companion object {
        private const val TAG = "Scan"
        const val MAX_FIXTURES = 25
        const val MAX_CHOSEN_FIXTURES = 40
        const val DEFAULT_ALERT_THRESHOLD = 0.70
        private const val MAX_NOTES = 80
        private const val MINUTE_MS = 60_000L
        private const val DAY_MS = 24L * 60 * MINUTE_MS
        /** Stop starting new fixtures after this long (WorkManager's limit is ~10 min; users won't wait longer). */
        private const val MAX_ANALYSIS_MS = 6L * MINUTE_MS
        private const val LESSON_WINDOW_MS = 90L * DAY_MS
        /** Do not start AI research when the data stage already used this long. */
        private const val MAX_RESEARCH_START_MS = 7L * MINUTE_MS
        /** Total time allowed for AI research in one scan. */
        private const val MAX_RESEARCH_MS = 5L * MINUTE_MS
        private const val MAX_CANDIDATE_KEYS = 15
        private val RESEARCH_MARKETS: Set<Market> = setOf(
            Market.MATCH_RESULT, Market.DOUBLE_CHANCE, Market.TOTAL_GOALS, Market.BTTS, Market.TEAM_GOALS,
            Market.CARDS_TOTAL, Market.TEAM_CARDS, Market.TEAM_SHOTS_ON_TARGET,
        )

        /** Input with the insight attached and its team news merged into homeNews/awayNews. */
        fun mergeInsight(input: MatchInput, insight: NewsInsight): MatchInput = input.copy(
            insight = insight,
            homeNews = mergeNews(input.homeNews, insight.homeNews),
            awayNews = mergeNews(input.awayNews, insight.awayNews),
        )

        /** Union of missing players (deduplicated by name), earliest-known coach date kept, AI notes prefixed "News:". */
        fun mergeNews(existing: TeamNews?, ai: TeamNews?): TeamNews? {
            if (ai == null) return existing
            if (existing == null) return ai.copy(notes = ai.notes.map { "News: $it" })
            val seen = HashSet<String>()
            val missing = ArrayList<String>()
            for (p in existing.missingPlayers + ai.missingPlayers) {
                val name = p.substringBefore(" (").trim().lowercase(Locale.ROOT)
                if (name.isNotEmpty() && seen.add(name)) missing.add(p)
            }
            return existing.copy(
                missingPlayers = missing,
                coachChangedAt = existing.coachChangedAt ?: ai.coachChangedAt,
                notes = (existing.notes + ai.notes.map { "News: $it" }).distinct(),
            )
        }

        /** Kickoff in the future and not finished/cancelled/postponed; tolerant of providers marking games LIVE early. */
        fun isUpcoming(f: Fixture, now: Long): Boolean {
            if (f.status == FixtureStatus.FINISHED || f.status == FixtureStatus.CANCELLED || f.status == FixtureStatus.POSTPONED) {
                return false
            }
            return f.kickoff > now || (f.status == FixtureStatus.SCHEDULED && f.kickoff > now - 15L * MINUTE_MS)
        }

        fun providerName(key: String): String =
            when (key.lowercase(Locale.ROOT).replace("-", "").replace("_", "").replace(".", "").replace(" ", "")) {
                "apifootball", "apisports", "apisportsio", "af" -> "API-Football"
                "footballdata", "footballdataorg", "fd" -> "football-data.org"
                "oddsapi", "theoddsapi", "odds" -> "The Odds API"
                "anthropic", "claude" -> "Anthropic (Claude)"
                else -> key
            }

        private val WINDOW_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

        /** "Tue 10 Nov 00:00 and Sun 15 Nov 23:59" in the phone's time zone. */
        fun windowLabel(from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): String =
            WINDOW_FORMAT.format(Instant.ofEpochMilli(from).atZone(zone)) + " and " +
                WINDOW_FORMAT.format(Instant.ofEpochMilli(to).atZone(zone))

        fun compLabel(competitions: List<String>): String = when {
            competitions.isEmpty() -> "any"
            competitions.size <= 3 -> competitions.joinToString(" / ") { it.removePrefix("UEFA ") }
            else -> "${competitions.size} competitions"
        }

        /** "Nations League fixtures" or "fixtures in the 15 selected competitions". */
        fun fixtureNoun(competitions: List<String>): String =
            if (competitions.size in 1..3) "${compLabel(competitions)} fixtures"
            else "fixtures in the ${competitions.size} selected competitions"

        fun describe(t: Throwable): String {
            val name = t.javaClass.simpleName
            val msg = t.message?.takeIf { it.isNotBlank() }
            return when {
                t is java.net.UnknownHostException -> "no internet connection (could not reach ${msg ?: "the server"})"
                t is java.net.SocketTimeoutException -> "the server took too long to answer"
                msg == null -> name
                else -> "$msg ($name)"
            }
        }

        /** Highest probability among the single, alternatives and every builder (combined). */
        fun bestProbability(set: SuggestionSet): Double? {
            val values = ArrayList<Double>()
            set.single?.let { values.add(it.modelProbability) }
            set.singleAlternatives.forEach { values.add(it.modelProbability) }
            set.sameGameBuilder?.let { values.add(it.combinedProbability) }
            set.multiBuilders.forEach { values.add(it.combinedProbability) }
            return values.filter { !it.isNaN() }.maxOrNull()
        }

        fun pct(p: Double): String = String.format(Locale.US, "%.0f%%", p * 100.0)
    }
}
