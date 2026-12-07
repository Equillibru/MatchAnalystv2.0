package com.rk.betanalyst.ui.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rk.betanalyst.core.AppContainer
import com.rk.betanalyst.core.DEFAULT_COMPETITIONS
import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.ScanRequest
import com.rk.betanalyst.core.ScanSchedule
import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.ui.common.ActiveTournamentStore
import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.attempt
import com.rk.betanalyst.ui.common.readable
import com.rk.betanalyst.data.remote.Competitions
import com.rk.betanalyst.data.remote.CompositeFootballGateway
import com.rk.betanalyst.work.DefaultScanRunner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import android.content.Context
import com.rk.betanalyst.core.BuilderPreferences
import com.rk.betanalyst.ui.settings.AiResearchSettings
import com.rk.betanalyst.ui.settings.AiSettingsBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Same limit as the gateway's fixtures() window. */
val MAX_SCAN_DAYS: Int = CompositeFootballGateway.MAX_RANGE_DAYS.toInt()

data class CompGroup(val competition: String, val fixtures: List<Fixture>)
data class MatchDay(val date: LocalDate, val groups: List<CompGroup>, val count: Int)

data class ScanUi(
    val activeTournament: Tournament? = null,
    val tournamentNames: Map<Long, String> = emptyMap(),
    // window + competitions
    val startDate: LocalDate = LocalDate.now(),
    val endDate: LocalDate = LocalDate.now().plusDays(2),
    val competitions: Set<String> = emptySet(),
    val competitionOptions: List<String> = DEFAULT_COMPETITIONS,
    val noFreeOdds: Set<String> = emptySet(),
    val windowNote: String? = null,
    // matches
    val loadingMatches: Boolean = false,
    val matchesLoaded: Boolean = false,
    val days: List<MatchDay> = emptyList(),
    val fixturesById: Map<String, Fixture> = emptyMap(),
    val selectableIds: List<String> = emptyList(),
    val selected: Set<String> = emptySet(),
    val matchWarnings: List<String> = emptyList(),
    val matchError: String? = null,
    val matchMissingKey: String? = null,
    // scan
    val running: Boolean = false,
    val progress: String? = null,
    val runnerProgress: String? = null,
    val backgroundMessage: String? = null,
    val scanError: String? = null,
    val scanMissingKey: String? = null,
    val scanWarnings: List<String> = emptyList(),
    val openSuggestionId: Long? = null,
    val lastResultId: Long? = null,
    // schedules
    val schedules: List<ScanSchedule> = emptyList(),
    val scheduleError: String? = null,
    // per-tournament scan options (builder preferences + AI research)
    val optionsKey: String = "none",
    val builderPrefs: BuilderPreferences = BuilderPreferences(),
    val useAiResearch: Boolean = true,
    val hasClaudeKey: Boolean = true,
    val researchInfo: String? = null,
    /** Rough Claude research cost per researched match (USD), when known; and the per-scan match cap. */
    val researchCostPerMatch: Double? = null,
    val researchMaxFixtures: Int = 0,
) {
    val dayCount: Int get() = (ChronoUnit.DAYS.between(startDate, endDate) + 1).toInt()
}

class ScanViewModel(private val container: AppContainer, private val appContext: Context) : ViewModel() {
    private val prefsStore = ScanPrefsStore(appContext)
    private val aiSettings = AiSettingsBridge(appContext)
    private var optionsLoadedFor: Long? = null
    private val active = ActiveTournamentStore.get(container)
    private val _state = MutableStateFlow(ScanUi())
    val state: StateFlow<ScanUi> = _state.asStateFlow()
    private var compsPreselectedFor: Long? = null

    init {
        _state.update { it.copy(noFreeOdds = noOddsFor(it.competitionOptions)) }
        (container.runner as? DefaultScanRunner)?.progress?.let { flow ->
            viewModelScope.launch {
                flow.catch { }.collect { p -> _state.update { it.copy(runnerProgress = p) } }
            }
        }
        viewModelScope.launch {
            combine(container.tracker.tournaments(), active.id) { list, id -> list to id }
                .catch { e -> _state.update { it.copy(matchError = "Could not load tournaments: ${e.readable()}") } }
                .collect { (list, id) ->
                    val t = list.firstOrNull { it.id == id }
                    _state.update { s ->
                        var next = s.copy(activeTournament = t, tournamentNames = list.associate { it.id to it.name })
                        if (t != null && compsPreselectedFor != t.id) {
                            compsPreselectedFor = t.id
                            val allowed = t.rules.allowedCompetitions
                            next = next.copy(
                                competitions = allowed.toSet(),
                                competitionOptions = (DEFAULT_COMPETITIONS + allowed).distinct(),
                                noFreeOdds = noOddsFor((DEFAULT_COMPETITIONS + allowed).distinct()),
                            ).clearedMatches()
                        } else if (t == null && next.competitions.isEmpty()) {
                            next = next.copy(competitions = DEFAULT_COMPETITIONS.take(4).toSet())
                        }
                        next
                    }
                    if (t != null && optionsLoadedFor != t.id) {
                        optionsLoadedFor = t.id
                        loadOptions(t.id)
                    }
                }
        }
        viewModelScope.launch {
            container.scans.schedules()
                .catch { e -> _state.update { it.copy(scheduleError = "Could not load schedules: ${e.readable()}") } }
                .collect { list -> _state.update { it.copy(schedules = list) } }
        }
    }

    private fun loadOptions(tournamentId: Long) {
        viewModelScope.launch {
            val r = attempt {
                withContext(Dispatchers.IO) {
                    val opts = prefsStore.load(tournamentId)
                    val hasKey = com.rk.betanalyst.v2.ClaudeProxy.available(appContext)
                    val ai = aiSettings.read(container.settings.claudeModel)
                    Triple(opts, hasKey, ai)
                }
            }
            val (opts, hasKey, ai) = r.getOrElse { Triple(ScanOptions(), true, AiResearchSettings()) }
            val info = buildString {
                if (!aiSettings.available) {
                    append("Research limits are in Settings › AI research.")
                } else {
                    append("Up to ${ai.maxFixturesPerScan} match(es) researched, ${ai.maxSearchesPerFixture} search(es) each")
                    ai.costPerFixtureUsd?.let { append(" · ≈ ${Fmt.money(it)} per researched match") }
                    ai.monthSpendUsd?.let { append(" · this month ${Fmt.money(it)} of ${Fmt.money(ai.monthlyBudgetUsd)}") }
                    if (!ai.researchEnabled) append(" · research is OFF in Settings")
                }
                if (!hasKey) append(" Needs a Claude (Anthropic) key.")
            }
            _state.update {
                it.copy(
                    optionsKey = "t$tournamentId",
                    builderPrefs = opts.builder,
                    useAiResearch = opts.useAiResearch ?: (hasKey && ai.researchEnabled),
                    hasClaudeKey = hasKey,
                    researchInfo = info,
                    researchCostPerMatch = if (aiSettings.available && ai.researchEnabled) ai.costPerFixtureUsd else null,
                    researchMaxFixtures = if (aiSettings.available) ai.maxFixturesPerScan else 0,
                )
            }
        }
    }

    private fun noOddsFor(names: List<String>): Set<String> =
        names.filter { n -> try { Competitions.noFreeOddsSource(n) } catch (e: Exception) { false } }.toSet()

    private fun ScanUi.clearedMatches(): ScanUi = copy(
        matchesLoaded = false, days = emptyList(), fixturesById = emptyMap(), selectableIds = emptyList(),
        selected = emptySet(), matchWarnings = emptyList(), matchError = null, matchMissingKey = null,
    )

    // ---------- window ----------

    fun setWindow(start: LocalDate, end: LocalDate) {
        var s = start
        var e = if (end.isBefore(start)) start else end
        var note: String? = null
        if (ChronoUnit.DAYS.between(s, e) + 1 > MAX_SCAN_DAYS) {
            e = s.plusDays((MAX_SCAN_DAYS - 1).toLong())
            note = "Max $MAX_SCAN_DAYS days: window shortened to ${Fmt.dayOf(e)}."
        }
        if (s.isBefore(LocalDate.now())) {
            s = LocalDate.now()
            if (e.isBefore(s)) e = s
        }
        _state.update { it.copy(startDate = s, endDate = e, windowNote = note).clearedMatches() }
    }

    fun quickWindow(kind: String) {
        val today = LocalDate.now()
        when (kind) {
            "today" -> setWindow(today, today)
            "tomorrow" -> setWindow(today.plusDays(1), today.plusDays(1))
            "weekend" -> {
                var sat = today
                while (sat.dayOfWeek != DayOfWeek.SATURDAY && sat.dayOfWeek != DayOfWeek.SUNDAY) sat = sat.plusDays(1)
                val sun = if (sat.dayOfWeek == DayOfWeek.SUNDAY) sat else sat.plusDays(1)
                setWindow(sat, sun)
            }
            "3days" -> setWindow(today, today.plusDays(2))
            "week" -> setWindow(today, today.plusDays(6))
        }
    }

    fun toggleCompetition(c: String) {
        _state.update {
            val next = if (c in it.competitions) it.competitions - c else it.competitions + c
            it.copy(competitions = next).clearedMatches()
        }
    }

    fun setAllCompetitions(on: Boolean) {
        _state.update { it.copy(competitions = if (on) it.competitionOptions.toSet() else emptySet()).clearedMatches() }
    }

    private fun windowMillis(s: ScanUi): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val from = s.startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = s.endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return from to to
    }

    // ---------- matches ----------

    fun loadMatches() {
        val s = _state.value
        if (s.loadingMatches || s.running) return
        if (s.competitions.isEmpty()) {
            _state.update { it.copy(matchError = "Pick at least one competition.", matchMissingKey = null) }
            return
        }
        val (from, to) = windowMillis(s)
        val comps = s.competitionOptions.filter { it in s.competitions } + s.competitions.filter { it !in s.competitionOptions }
        _state.update { it.clearedMatches().copy(loadingMatches = true) }
        viewModelScope.launch {
            val result = attempt { withContext(Dispatchers.IO) { container.football.fixtures(comps, from, to) } }
            result.fold(
                onSuccess = { r ->
                    when (r) {
                        is DataResult.Ok -> {
                            val zone = ZoneId.systemDefault()
                            val fixtures = r.value.filter { it.kickoff in from..to }.sortedBy { it.kickoff }
                            val order = comps.withIndex().associate { (i, c) -> c to i }
                            val days = fixtures
                                .groupBy { Instant.ofEpochMilli(it.kickoff).atZone(zone).toLocalDate() }
                                .map { (date, list) ->
                                    val groups = list.groupBy { it.competition }
                                        .map { (c, fx) -> CompGroup(c, fx) }
                                        .sortedBy { order[it.competition] ?: Int.MAX_VALUE }
                                    MatchDay(date, groups, list.size)
                                }
                            _state.update {
                                it.copy(
                                    loadingMatches = false,
                                    matchesLoaded = true,
                                    days = days,
                                    fixturesById = fixtures.associateBy { f -> f.id },
                                    selectableIds = fixtures.filter { f -> isSelectable(f) }.map { f -> f.id },
                                    matchWarnings = r.warnings,
                                )
                            }
                        }
                        is DataResult.Err -> _state.update {
                            it.copy(loadingMatches = false, matchError = r.message, matchMissingKey = r.missingKey)
                        }
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(loadingMatches = false, matchError = e.readable(), matchMissingKey = null) }
                },
            )
        }
    }

    fun isSelectable(f: Fixture): Boolean = f.status == FixtureStatus.SCHEDULED || f.status == FixtureStatus.LIVE

    fun toggleFixture(id: String) {
        _state.update { if (id in it.selected) it.copy(selected = it.selected - id) else it.copy(selected = it.selected + id) }
    }

    /** Ticks or unticks a group of fixtures (e.g. one competition on one day); only selectable ones. */
    fun setGroupSelected(ids: List<String>, on: Boolean) {
        _state.update { s ->
            val ok = ids.filter { it in s.selectableIds }
            s.copy(selected = if (on) s.selected + ok else s.selected - ok.toSet())
        }
    }

    fun selectAll(on: Boolean) {
        _state.update { it.copy(selected = if (on) it.selectableIds.toSet() else emptySet()) }
    }

    fun dismissMatchError() {
        _state.update { it.copy(matchError = null, matchMissingKey = null) }
    }

    // ---------- scan ----------

    /**
     * Builds the request from the calendar: the picked dates ALWAYS define the window (time words in
     * the optional text never override them), plus the ticked fixtures.
     */
    fun scan(
        all: Boolean,
        extraText: String,
        wantSingle: Boolean,
        wantSgb: Boolean,
        wantMulti: Boolean,
        useAi: Boolean,
        inBackground: Boolean = false,
        builderPrefs: BuilderPreferences = _state.value.builderPrefs,
        useAiResearch: Boolean = _state.value.useAiResearch,
    ) {
        val s = _state.value
        if (s.running) return
        val t = s.activeTournament
        val fail = { msg: String -> _state.update { it.copy(scanError = msg, scanMissingKey = null) } }
        if (t == null) return fail("No active tournament. Create or pick one on the Tournaments tab.")
        if (!wantSingle && !wantSgb && !wantMulti) return fail("Turn on at least one output part in Options.")
        val ids = if (all) s.selectableIds else s.selectableIds.filter { it in s.selected }
        if (ids.isEmpty()) return fail(if (all) "No upcoming matches to scan in this window." else "Tick at least one match, or use Scan all.")

        val (from, to) = windowMillis(s)
        val comps = ids.mapNotNull { s.fixturesById[it]?.competition }.distinct().ifEmpty { s.competitions.toList() }
        val windowText = if (s.startDate == s.endDate) Fmt.dayOf(s.startDate) else "${Fmt.dayOf(s.startDate)} – ${Fmt.dayOf(s.endDate)}"
        val user = extraText.trim()
        val instruction = buildString {
            append("Calendar scan of ${ids.size} selected match(es), dates fixed by the user: $windowText.")
            if (user.isNotEmpty()) append(" User note: ").append(user)
        }
        val request = ScanRequest(
            tournamentId = t.id,
            instruction = instruction,
            competitions = comps,
            fromTime = from,
            toTime = to,
            wantSingle = wantSingle,
            wantSameGameBuilder = wantSgb,
            wantMultiBuilders = wantMulti,
            useAi = useAi,
            fixtureIds = ids,
            builderPreferences = builderPrefs,
            useAiResearch = useAiResearch,
        )
        _state.update { it.copy(builderPrefs = builderPrefs, useAiResearch = useAiResearch) }
        val tid = t.id
        viewModelScope.launch {
            attempt { withContext(Dispatchers.IO) { prefsStore.save(tid, builderPrefs, useAiResearch) } }
        }
        if (inBackground) {
            val r = runCatching { container.scheduler.runNow(request) }
            _state.update {
                it.copy(
                    scanError = r.exceptionOrNull()?.let { e -> "Could not start background scan: ${e.readable()}" },
                    scanMissingKey = null,
                    backgroundMessage = if (r.isSuccess) {
                        "Scanning ${ids.size} match(es) in the background. You'll get a \"Scan ready\" notification; the result appears under Picks."
                    } else {
                        null
                    },
                )
            }
            return
        }
        _state.update {
            it.copy(
                backgroundMessage = null,
                runnerProgress = null,
                running = true,
                progress = "Analysing ${ids.size} match(es) · $windowText" + if (useAi) " · Claude review on" else "",
                scanError = null, scanMissingKey = null, scanWarnings = emptyList(),
            )
        }
        viewModelScope.launch {
            val result = attempt { withContext(Dispatchers.IO) { container.runner.run(request, notify = false) } }
            result.fold(
                onSuccess = { r ->
                    when (r) {
                        is DataResult.Ok -> _state.update {
                            it.copy(
                                running = false, progress = null, scanWarnings = r.warnings,
                                openSuggestionId = r.value.id.takeIf { id -> id != 0L },
                                lastResultId = r.value.id.takeIf { id -> id != 0L },
                                scanError = if (r.value.id == 0L) "Scan finished but the result was not saved (id 0)." else null,
                            )
                        }
                        is DataResult.Err -> _state.update {
                            it.copy(running = false, progress = null, scanError = r.message, scanMissingKey = r.missingKey)
                        }
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(running = false, progress = null, scanError = e.readable(), scanMissingKey = null) }
                },
            )
        }
    }

    fun suggestionOpened() {
        _state.update { it.copy(openSuggestionId = null) }
    }

    fun dismissBackgroundMessage() {
        _state.update { it.copy(backgroundMessage = null) }
    }

    fun dismissScanError() {
        _state.update { it.copy(scanError = null, scanMissingKey = null) }
    }

    // ---------- schedules ----------

    fun saveSchedule(s: ScanSchedule) {
        viewModelScope.launch {
            attempt { container.scans.upsertSchedule(s) }
                .onFailure { e -> _state.update { it.copy(scheduleError = "Save failed: ${e.readable()}") } }
            syncAll()
        }
    }

    fun deleteSchedule(id: Long) {
        viewModelScope.launch {
            attempt { container.scans.deleteSchedule(id) }
                .onFailure { e -> _state.update { it.copy(scheduleError = "Delete failed: ${e.readable()}") } }
            syncAll()
        }
    }

    fun setEnabled(s: ScanSchedule, enabled: Boolean) = saveSchedule(s.copy(enabled = enabled))

    private suspend fun syncAll() {
        attempt {
            val all = container.scans.schedules().first()
            container.scheduler.syncSchedules(all)
        }.onSuccess { _state.update { it.copy(scheduleError = null) } }
            .onFailure { e -> _state.update { it.copy(scheduleError = "Scheduling failed: ${e.readable()}") } }
    }
}
