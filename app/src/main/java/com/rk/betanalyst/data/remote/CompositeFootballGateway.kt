package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.FootballDataGateway
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.PlayerStats
import com.rk.betanalyst.core.SettingsStore
import com.rk.betanalyst.core.StandingsContext
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.TeamStats
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.SerializationException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/** Per-team match statistics of a finished fixture (for settling corners/cards/SOT legs). Null = not reported. */
@Serializable
data class SideStatistics(
    val shotsOnTarget: Int? = null,
    val corners: Int? = null,
    val yellowCards: Int? = null,
    val redCards: Int? = null,
    val fouls: Int? = null,
    val goalkeeperSaves: Int? = null,
)

@Serializable
data class MatchStatistics(val fixtureId: String, val home: SideStatistics, val away: SideStatistics)

/**
 * FootballDataGateway over three free-tier providers:
 *  - API-Football v3 (primary: fixtures, odds, team stats, injuries, H2H, coaches, players, match stats)
 *  - football-data.org v4 (fixtures/results/form fallback for the competitions its free tier covers)
 *  - The Odds API v4 (h2h + totals odds fallback/complement, matched by team names and kickoff +-2 h)
 * Responses are cached in Room (fixtures 6 h, odds 30 min, stats/H2H/coaches 24 h) and requests are counted
 * per provider window; a call that would exceed a free-tier quota returns DataResult.Err instead.
 * Missing values stay null/empty and a warning string explains the gap — nothing is invented.
 */
class CompositeFootballGateway(private val settings: SettingsStore) : FootballDataGateway {

    private val store = ApiStore()
    private val af = ApiFootballClient(settings, store)
    private val fd = FootballDataOrgClient(settings, store)
    private val oddsApi = OddsApiClient(settings, store)

    // =================================================================== fixtures

    override suspend fun fixtures(competitions: List<String>, from: Long, to: Long): DataResult<List<Fixture>> =
        guard("fixtures") { fixturesImpl(competitions, from, to) }

    /**
     * Per competition: API-Football -> football-data.org -> The Odds API events (free listing; odds call as last resort).
     * A provider that answers with zero fixtures does not stop the chain (a wrong season or a plan quirk must not hide
     * matches that another provider lists). Per-competition failures become warnings; the call fails only when no
     * competition could be served at all. Range is clipped to [MAX_RANGE_DAYS].
     */
    private suspend fun fixturesImpl(competitions: List<String>, fromIn: Long, toIn: Long): DataResult<List<Fixture>> {
        val hasAf = af.hasKey()
        val hasFd = fd.hasKey()
        val hasOdds = oddsApi.hasKey()
        if (!hasAf && !hasFd && !hasOdds) {
            return DataResult.Err(
                "Add an API-Football, football-data.org or The Odds API key in Settings to load fixtures.",
                missingKey = ApiFootballClient.KEY_NAME,
            )
        }
        val now = System.currentTimeMillis()
        store.prune(now)
        val warnings = mutableListOf<String>()
        val from = fromIn
        var to = toIn
        if (to < from) return DataResult.Ok(emptyList(), listOf("Empty date range (end before start)."))
        if (to - from > MAX_RANGE_DAYS * DAY_MS) {
            to = from + MAX_RANGE_DAYS * DAY_MS
            warnings += "Date range clipped to $MAX_RANGE_DAYS days (until ${utcDay(to)})."
        }

        val out = mutableListOf<Fixture>()
        val oddsOnly = mutableListOf<Fixture>()
        val failed = mutableListOf<String>()
        var anyOk = false
        var afPlanNote: String? = null   // the free-plan refusal is reported once, not per competition
        val names = competitions.ifEmpty { com.rk.betanalyst.core.DEFAULT_COMPETITIONS }.distinct()

        for (name in names) {
            val comp = Competitions.resolve(name)
            if (comp == null) {
                warnings += "Unknown competition \"$name\" — skipped."
                failed += name
                continue
            }
            var served = false      // some provider answered (possibly with zero fixtures)
            var found = 0           // fixtures found for this competition
            val compWarnings = mutableListOf<String>()

            // 1) API-Football (skipped without spending a request when the plan already refused this season)
            if (hasAf && comp.afLeague != null) {
                when (val r = af.fixtures(comp, from, to)) {
                    is DataResult.Ok -> {
                        out += r.value
                        found += r.value.size
                        served = true
                        r.warnings.forEach { compWarnings += prefixed("API-Football", it) }
                    }
                    is DataResult.Err -> {
                        val plan = if (r.message.contains("plan", ignoreCase = true)) af.planRestriction(now) else null
                        if (plan != null) {
                            if (afPlanNote == null) {
                                afPlanNote = "$AF_FREE_PLAN_NOTE ($plan); fixtures come from football-data.org / The Odds API instead."
                            }
                        } else {
                            compWarnings += prefixed("API-Football", r.message)
                        }
                    }
                }
            }
            // 2) football-data.org (free tier: CL + big domestic leagues)
            if (found == 0 && hasFd && comp.fdCode != null) {
                when (val r = fd.fixtures(comp, from, to)) {
                    is DataResult.Ok -> {
                        out += r.value
                        found += r.value.size
                        served = true
                        if (r.value.isNotEmpty() && hasAf) compWarnings += "fixtures from football-data.org (fallback)."
                    }
                    is DataResult.Err -> compWarnings += prefixed("football-data.org", r.message)
                }
            } else if (found == 0 && !hasFd && comp.fdCode != null && !hasAf) {
                compWarnings += "football-data.org key not set."
            }
            // 3) The Odds API: free events listing (odds call only if the listing fails)
            if (found == 0) {
                if (!hasOdds) {
                    if (!served) compWarnings += "The Odds API key not set — no free fallback."
                } else {
                    val r = oddsFixtures(comp, from, to, now, compWarnings)
                    if (r != null) {
                        oddsOnly += r
                        found += r.size
                        served = true
                        if (r.isNotEmpty()) compWarnings += "fixtures from The Odds API (free fallback, odds-only analysis)."
                    }
                }
            }

            if (served) anyOk = true else failed += comp.name
            if (served && found == 0) {
                compWarnings += "$NO_MATCHES_MARKER between ${utcDay(from)} and ${utcDay(to)} " +
                    "(the providers answered with no matches: international break, winter break or no matchday in this window)."
            }
            compWarnings.distinct().forEach { warnings += "${comp.name}: $it" }
        }
        afPlanNote?.let { warnings.add(0, it) }
        if (!anyOk) {
            return DataResult.Err(
                "No competition could be loaded.\n" + warnings.joinToString("\n"),
                missingKey = when {
                    !hasAf && !hasOdds -> ApiFootballClient.KEY_NAME
                    !hasOdds -> OddsApiClient.KEY_NAME
                    else -> null
                },
            )
        }
        if (failed.isNotEmpty()) warnings.add(0, "Failed competitions: ${failed.joinToString(", ")}.")
        val primary = out.distinctBy { it.id }
        val extra = oddsOnly.distinctBy { it.id }.filter { e -> primary.none { p -> sameMatch(p, e) } }
        return DataResult.Ok((primary + extra).sortedBy { it.kickoff }, warnings)
    }

    /**
     * Odds API fixtures for one competition in [from,to]; null when the competition can't be served.
     * Sport key checked against the live sports list (warnings for unknown/inactive keys), events from the free
     * /events endpoint, falling back to the odds call (2 credits). Warns when [to] lies beyond the last listed event.
     */
    private suspend fun oddsFixtures(
        comp: CompetitionInfo,
        from: Long,
        to: Long,
        now: Long,
        w: MutableList<String>,
    ): List<Fixture>? {
        val choice = oddsApi.resolveSport(comp)
        choice.warning?.let { w += it.removePrefix("${comp.name}: ") }
        val sport = choice.key ?: return null
        val listed: List<OddsEvent>? = when (val r = oddsApi.listEvents(sport)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> {
                w.add("The Odds API events: ${r.message}")
                null
            }
        }
        val events: List<OddsEvent> = listed ?: when (val r = oddsApi.events(sport)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> {
                w.add("The Odds API odds: ${r.message}")
                return null
            }
        }
        if (events.isEmpty()) {
            if (choice.warning == null) w += "$NO_MATCHES_MARKER on The Odds API for '$sport' (no odds posted yet, between matchdays or out of season)."
            return emptyList()
        }
        val times = events.mapNotNull { parseIsoMillis(it.commenceTime) }
        val lastListed = times.maxOrNull()
        if (lastListed != null && to > lastListed + 12 * HOUR_MS) {
            w += "The Odds API only lists matches with posted odds (here up to ${utcDay(lastListed)}); later matches may be missing."
        }
        val inWindow = events.mapNotNull { oddsApi.toFixture(it, comp.name, sport, now) }.filter { it.kickoff in from..to }
        if (inWindow.isEmpty()) {
            val next = times.filter { it > to }.minOrNull()
            if (next != null) w += "next match listed by The Odds API: ${utcDay(next)}."
        }
        // Settlement only has "odds:<eventId>"; remember the sport key so /scores can be called later.
        for (f in inWindow) {
            val eventId = f.providerIds["odds"] ?: continue
            oddsApi.rememberSport(eventId, sport)
        }
        return inWindow
    }

    /** "Provider: message" without doubling the provider name ("API-Football: API-Football free plan: ..."). */
    private fun prefixed(provider: String, msg: String): String =
        if (msg.startsWith(provider, ignoreCase = true)) msg else "$provider: $msg"

    /** Same real match from two providers: both team names similar and kickoff within 2 hours. */
    private fun sameMatch(a: Fixture, b: Fixture): Boolean {
        if (abs(a.kickoff - b.kickoff) > 2 * HOUR_MS) return false
        val t = TeamNames.MATCH_THRESHOLD
        val straight = TeamNames.similarity(a.home.name, b.home.name) >= t && TeamNames.similarity(a.away.name, b.away.name) >= t
        val swapped = TeamNames.similarity(a.home.name, b.away.name) >= t && TeamNames.similarity(a.away.name, b.home.name) >= t
        return straight || swapped
    }

    // =================================================================== match input

    override suspend fun matchInput(fixture: Fixture): DataResult<MatchInput> =
        guard("match data for ${label(fixture)}") { matchInputImpl(fixture) }

    private suspend fun matchInputImpl(fixture: Fixture): DataResult<MatchInput> {
        val afId = providerLong(fixture, "af")
        val fdId = providerLong(fixture, "fd")
        val oddsId = oddsEventId(fixture)
        return when {
            afId != null && af.hasKey() -> afMatchInput(fixture, afId)
            afId != null -> DataResult.Err(
                "API-Football key is missing — needed for ${label(fixture)}.",
                missingKey = ApiFootballClient.KEY_NAME,
            )
            fdId != null && fd.hasKey() -> fdMatchInput(fixture, fdId)
            fdId != null -> DataResult.Err(
                "football-data.org key is missing — needed for ${label(fixture)}.",
                missingKey = FootballDataOrgClient.KEY_NAME,
            )
            oddsId != null && oddsApi.hasKey() -> oddsMatchInput(fixture)
            oddsId != null -> DataResult.Err(
                "The Odds API key is missing — needed for ${label(fixture)}.",
                missingKey = OddsApiClient.KEY_NAME,
            )
            else -> DataResult.Err("Unknown data source for fixture ${fixture.id}.")
        }
    }

    /** Free-tier path: prices from the cached Odds API response; form only when a football-data.org match is certain. */
    private suspend fun oddsMatchInput(fixture: Fixture): DataResult<MatchInput> {
        val w = mutableListOf<String>()
        w += "Odds-only analysis: no form, stats or team news on free data for ${fixture.competition}."
        val odds = withExtraMarkets(fixture, oddsApiOdds(fixture, w), w)

        var homeForm: List<TeamMatch> = emptyList()
        var awayForm: List<TeamMatch> = emptyList()
        var h2h: List<TeamMatch> = emptyList()
        val certain = certainFdMatch(fixture)
        if (certain != null) {
            val fdId = providerLong(certain, "fd")
            val homeId = certain.providerIds["fdHome"]?.toLongOrNull()
            val awayId = certain.providerIds["fdAway"]?.toLongOrNull()
            if (homeId != null) homeForm = fd.lastMatches(homeId, fixture.kickoff).okOrWarn(w, "Home form (football-data.org)") ?: emptyList()
            if (awayId != null) awayForm = fd.lastMatches(awayId, fixture.kickoff).okOrWarn(w, "Away form (football-data.org)") ?: emptyList()
            if (fdId != null && homeId != null) {
                h2h = fd.headToHead(fdId, homeId, fixture.kickoff).okOrWarn(w, "Head-to-head (football-data.org)") ?: emptyList()
            }
            if (homeForm.isNotEmpty() || awayForm.isNotEmpty()) w += "Form added from football-data.org (match identified with certainty)."
        }
        val homeStats = statsFromForm(fixture.home.id, homeForm, w, "home")
        val awayStats = statsFromForm(fixture.away.id, awayForm, w, "away")
        val standings = standingsFor(fixture, null, null, null, null, w)

        if (odds == null && homeForm.isEmpty() && awayForm.isEmpty()) {
            return DataResult.Err("No data available for ${label(fixture)}: " + w.joinToString("; "))
        }
        return DataResult.Ok(
            MatchInput(
                fixture = fixture,
                odds = odds,
                homeForm = homeForm,
                awayForm = awayForm,
                homeStats = homeStats,
                awayStats = awayStats,
                homeNews = null,
                awayNews = null,
                players = emptyList(),
                headToHead = h2h,
                standings = standings,
            ),
            w,
        )
    }

    /**
     * The football-data.org fixture for the same match, only when certain: competition covered by fd, exactly one
     * candidate within 2 h whose two team names both score >= 0.85 (same orientation). Uses the 6 h fixtures cache.
     */
    private suspend fun certainFdMatch(fixture: Fixture): Fixture? {
        if (!fd.hasKey()) return null
        val comp = Competitions.resolve(fixture.competition) ?: return null
        if (comp.fdCode == null) return null
        val list = when (val r = fd.fixtures(comp, fixture.kickoff - DAY_MS, fixture.kickoff + DAY_MS)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> return null
        }
        val candidates = list.filter { c ->
            abs(c.kickoff - fixture.kickoff) <= 2 * HOUR_MS &&
                TeamNames.similarity(c.home.name, fixture.home.name) >= CERTAIN_NAME_SCORE &&
                TeamNames.similarity(c.away.name, fixture.away.name) >= CERTAIN_NAME_SCORE
        }
        return if (candidates.size == 1) candidates[0] else null
    }

    private suspend fun afMatchInput(fixture: Fixture, afId: Long): DataResult<MatchInput> {
        val w = mutableListOf<String>()
        val now = System.currentTimeMillis()
        var league = fixture.providerIds["afLeague"]?.toIntOrNull()
        var season = fixture.providerIds["afSeason"]?.toIntOrNull()
        var homeIdVar = fixture.providerIds["afHome"]?.toLongOrNull() ?: fixture.home.id.removePrefix("af:").toLongOrNull()
        var awayIdVar = fixture.providerIds["afAway"]?.toLongOrNull() ?: fixture.away.id.removePrefix("af:").toLongOrNull()
        if (league == null || season == null || homeIdVar == null || awayIdVar == null) {
            val item = af.fixtureById(afId, 6 * HOUR_MS).okOrWarn(w, "Fixture details")
            if (item != null) {
                league = league ?: item.league?.id
                season = season ?: item.league?.season
                homeIdVar = homeIdVar ?: item.teams?.home?.id
                awayIdVar = awayIdVar ?: item.teams?.away?.id
            }
        }
        val leagueId = league
        val seasonYear = season
        val homeId = homeIdVar
        val awayId = awayIdVar

        // ---- odds: API-Football first, The Odds API to fill match result / totals gaps
        var odds: MarketOdds? = af.odds(afId, fixture.id).okOrWarn(w, "Odds (API-Football)")
        val primary = odds
        if (primary == null || primary.matchResult == null || primary.totals.isEmpty()) {
            odds = mergeOdds(primary, oddsApiOdds(fixture, w))
        }
        odds = withExtraMarkets(fixture, odds, w)
        if (odds == null) w += "No bookmaker odds found for ${label(fixture)} — market probabilities unavailable."

        // ---- form (last 10, friendlies flagged)
        val homeForm: List<TeamMatch> = if (homeId != null) {
            af.lastMatches(homeId, fixture.kickoff).okOrWarn(w, "Home form") ?: emptyList()
        } else {
            w += "Home team id unknown — no form."
            emptyList()
        }
        val awayForm: List<TeamMatch> = if (awayId != null) {
            af.lastMatches(awayId, fixture.kickoff).okOrWarn(w, "Away form") ?: emptyList()
        } else {
            w += "Away team id unknown — no form."
            emptyList()
        }

        // ---- team statistics (per-match averages in this competition and season)
        var homeStats: TeamStats? = null
        var awayStats: TeamStats? = null
        if (leagueId != null && seasonYear != null) {
            if (homeId != null) homeStats = af.teamStats(leagueId, seasonYear, homeId).okOrWarn(w, "Home team statistics")
            if (awayId != null) awayStats = af.teamStats(leagueId, seasonYear, awayId).okOrWarn(w, "Away team statistics")
            if (homeStats == null || awayStats == null) {
                w += "Team statistics incomplete for ${fixture.competition} $seasonYear (e.g. no matches played yet or plan restriction)."
            }
        } else {
            w += "League/season unknown — team statistics not fetched."
        }
        // Shots on target / corners / cards / fouls / saves: averages over the last 5 finished fixtures (quota-heavy).
        if (af.hasHeadroom(STATS_MIN_FRACTION, now)) {
            if (homeId != null) {
                val rs = af.recentMatchStats(homeId, fixture.kickoff, minFraction = STATS_MIN_FRACTION).okOrWarn(w, "Home match statistics")
                homeStats = mergeStats("af:$homeId", homeStats, rs)
            }
            if (awayId != null) {
                val rs = af.recentMatchStats(awayId, fixture.kickoff, minFraction = STATS_MIN_FRACTION).okOrWarn(w, "Away match statistics")
                awayStats = mergeStats("af:$awayId", awayStats, rs)
            }
        } else {
            w += "Shot/corner/foul/save averages skipped: API-Football quota is at or below ${(STATS_MIN_FRACTION * 100).toInt()}% of the daily limit."
        }
        if (homeStats == null && homeId != null) homeStats = statsFromForm("af:$homeId", homeForm, w, "home")
        if (awayStats == null && awayId != null) awayStats = statsFromForm("af:$awayId", awayForm, w, "away")
        if (homeStats?.shotsOnTargetFor == null || awayStats?.shotsOnTargetFor == null) {
            w += "Shots on target, corners, fouls or saves missing for at least one team — those markets have no team data."
        }

        // ---- provider prediction + standings
        val prediction = af.prediction(afId).okOrWarn(w, "Prediction")
        val standings = standingsFor(fixture, leagueId, seasonYear, homeId, awayId, w)

        // ---- injuries + coach changes
        val injuries = af.injuries(afId).okOrWarn(w, "Injuries")
        val homeCoach = if (homeId != null) af.currentCoachSince(homeId).okOrWarn(w, "Home coach") else null
        val awayCoach = if (awayId != null) af.currentCoachSince(awayId).okOrWarn(w, "Away coach") else null
        val homeNews = buildNews(homeId, injuries, homeCoach, now)
        val awayNews = buildNews(awayId, injuries, awayCoach, now)

        // ---- head to head
        val h2h: List<TeamMatch> = if (homeId != null && awayId != null) {
            af.headToHead(homeId, awayId, fixture.kickoff).okOrWarn(w, "Head-to-head") ?: emptyList()
        } else {
            emptyList()
        }

        // ---- players: league top scorers of these two teams (+ starters if lineups are out)
        val players = mutableListOf<PlayerStats>()
        if (leagueId != null && seasonYear != null && homeId != null && awayId != null) {
            val scorers = af.topScorers(leagueId, seasonYear).okOrWarn(w, "Player stats")
            var starters: Set<Long>? = null
            val untilKickoff = fixture.kickoff - now
            if (untilKickoff in 0..(75 * MINUTE_MS)) {
                val lineups = af.lineups(afId).okOrWarn(w, "Lineups")
                if (lineups != null && lineups.isNotEmpty()) {
                    starters = lineups.flatMap { l -> l.startXI.orEmpty().mapNotNull { it.player?.id } }.toSet()
                }
            }
            if (scorers != null) {
                val teamIds = setOf(homeId, awayId)
                val lineupSet = starters
                scorers.mapNotNull { it.toPlayerStats(teamIds, lineupSet) }.forEach { players += it }
            }
            if (players.isEmpty()) w += "No player statistics for these teams (only league top scorers are fetched to save quota)."
        }

        if (odds == null && homeForm.isEmpty() && awayForm.isEmpty() && homeStats == null && awayStats == null) {
            return DataResult.Err("No data available for ${label(fixture)}: " + w.joinToString("; "))
        }
        return DataResult.Ok(
            MatchInput(
                fixture = fixture,
                odds = odds,
                homeForm = homeForm,
                awayForm = awayForm,
                homeStats = homeStats,
                awayStats = awayStats,
                homeNews = homeNews,
                awayNews = awayNews,
                players = players,
                headToHead = h2h,
                providerPrediction = prediction,
                standings = standings,
            ),
            w,
        )
    }

    private suspend fun fdMatchInput(fixture: Fixture, fdId: Long): DataResult<MatchInput> {
        val w = mutableListOf<String>()
        val homeId = fixture.providerIds["fdHome"]?.toLongOrNull() ?: fixture.home.id.removePrefix("fd:").toLongOrNull()
        val awayId = fixture.providerIds["fdAway"]?.toLongOrNull() ?: fixture.away.id.removePrefix("fd:").toLongOrNull()

        val odds = withExtraMarkets(fixture, oddsApiOdds(fixture, w), w)
        if (odds == null) w += "No bookmaker odds found for ${label(fixture)} — market probabilities unavailable."

        val homeForm = if (homeId != null) fd.lastMatches(homeId, fixture.kickoff).okOrWarn(w, "Home form") ?: emptyList() else emptyList()
        val awayForm = if (awayId != null) fd.lastMatches(awayId, fixture.kickoff).okOrWarn(w, "Away form") ?: emptyList() else emptyList()
        val h2h = if (homeId != null) fd.headToHead(fdId, homeId, fixture.kickoff).okOrWarn(w, "Head-to-head") ?: emptyList() else emptyList()

        w += "Fixture from football-data.org: shots/corners/cards stats, injuries, coach changes and player stats are not available " +
            "(friendlies are not covered either). Add an API-Football key for them."
        val homeStats = if (homeId != null) statsFromForm("fd:$homeId", homeForm, w, "home") else null
        val awayStats = if (awayId != null) statsFromForm("fd:$awayId", awayForm, w, "away") else null
        val standings = standingsFor(fixture, null, null, null, null, w)

        if (odds == null && homeForm.isEmpty() && awayForm.isEmpty()) {
            return DataResult.Err("No data available for ${label(fixture)}: " + w.joinToString("; "))
        }
        return DataResult.Ok(
            MatchInput(
                fixture = fixture,
                odds = odds,
                homeForm = homeForm,
                awayForm = awayForm,
                homeStats = homeStats,
                awayStats = awayStats,
                homeNews = null,
                awayNews = null,
                players = emptyList(),
                headToHead = h2h,
                standings = standings,
            ),
            w,
        )
    }

    /** The Odds API h2h/totals for this fixture, or null (with a warning). */
    private suspend fun oddsApiOdds(fixture: Fixture, w: MutableList<String>): MarketOdds? {
        if (!oddsApi.hasKey()) {
            w += "The Odds API key not set — no fallback odds."
            return null
        }
        var sport = fixture.providerIds["oddsSport"]
        if (sport == null) {
            val comp = Competitions.resolve(fixture.competition)
            if (comp == null) {
                w += "The Odds API: unknown competition ${fixture.competition}."
                return null
            }
            val choice = oddsApi.resolveSport(comp)
            choice.warning?.let { w += it }
            sport = choice.key
        }
        if (sport == null) return null
        val events = oddsApi.events(sport).okOrWarn(w, "Odds (The Odds API)") ?: return null
        val matched = oddsApi.match(events, fixture)
        if (matched == null) {
            w += "The Odds API: no event matched ${label(fixture)} (names/kickoff)."
            return null
        }
        return oddsApi.toMarketOdds(matched.first, fixture.id, matched.second, System.currentTimeMillis())
    }

    /**
     * Adds BTTS / double chance from The Odds API's per-event endpoint when [odds] lacks them (0–2 credits per
     * fixture, cached 3 h). Skipped for kickoffs more than 72 h away or already started, and when credits are low.
     */
    private suspend fun withExtraMarkets(fixture: Fixture, odds: MarketOdds?, w: MutableList<String>): MarketOdds? {
        if (!oddsApi.hasKey()) return odds
        if (odds != null && odds.btts != null && odds.doubleChance != null) return odds
        val now = System.currentTimeMillis()
        if (fixture.kickoff < now || fixture.kickoff - now > 72 * HOUR_MS) return odds
        val left = oddsApi.serverRemaining(now) ?: (OddsApiClient.MONTHLY_CREDITS - oddsApi.usedThisMonth(now))
        if (left <= OddsApiClient.EXTRA_MIN_CREDITS) {
            w += "BTTS/double-chance prices not requested: only $left The Odds API credits left this month."
            return odds
        }
        var sport = fixture.providerIds["oddsSport"]
        if (sport == null) {
            val comp = Competitions.resolve(fixture.competition) ?: return odds
            sport = oddsApi.resolveSport(comp).key
        }
        if (sport == null) return odds
        val events = oddsApi.events(sport).okOrWarn(w, "Odds (The Odds API)") ?: return odds
        val matched = oddsApi.match(events, fixture) ?: return odds
        val extra = oddsApi.extraMarkets(sport, matched.first, matched.second).okOrWarn(w, "BTTS/double chance (The Odds API)")
            ?: return odds
        if (extra.btts == null && extra.doubleChance == null) {
            w += "No eu bookmaker prices for BTTS/double chance on ${label(fixture)}."
            return odds
        }
        val base = odds ?: MarketOdds(fixtureId = fixture.id, bookmaker = "The Odds API", fetchedAt = now)
        return base.copy(
            btts = base.btts ?: extra.btts,
            doubleChance = base.doubleChance ?: extra.doubleChance,
            bookmaker = base.bookmaker + " | BTTS/DC: The Odds API " + extra.bookmakers.take(2).joinToString(", "),
        )
    }

    /** Season/competition stats merged with recent-fixture averages (season values win where both exist). */
    private fun mergeStats(teamId: String, base: TeamStats?, recent: RecentStats?): TeamStats? {
        if (recent == null || recent.isEmpty()) return base
        val b = base ?: TeamStats(teamId = teamId, matches = recent.sampled)
        return b.copy(
            shotsOnTargetFor = b.shotsOnTargetFor ?: recent.shotsOnTargetFor,
            shotsOnTargetAgainst = b.shotsOnTargetAgainst ?: recent.shotsOnTargetAgainst,
            cornersFor = b.cornersFor ?: recent.cornersFor,
            cornersAgainst = b.cornersAgainst ?: recent.cornersAgainst,
            yellowCards = b.yellowCards ?: recent.yellowCards,
            fouls = b.fouls ?: recent.fouls,
            foulsWon = b.foulsWon ?: recent.foulsWon,
            saves = b.saves ?: recent.saves,
        )
    }

    /**
     * Free fallback: goals for/against per match from real recent results (friendlies excluded, at least 3 matches).
     * Everything else stays null.
     */
    private fun statsFromForm(teamId: String, form: List<TeamMatch>, w: MutableList<String>, side: String): TeamStats? {
        val competitive = form.filter { !it.friendly }
        if (competitive.size < 3) return null
        val n = competitive.size
        w += "Team stats ($side) computed from the last $n results (goals only; shots/corners/cards unknown)."
        return TeamStats(
            teamId = teamId,
            matches = n,
            goalsFor = Math.round(competitive.sumOf { it.goalsFor }.toDouble() / n * 100.0) / 100.0,
            goalsAgainst = Math.round(competitive.sumOf { it.goalsAgainst }.toDouble() / n * 100.0) / 100.0,
        )
    }

    /** One standings row normalised across providers. */
    private class StandingRow(val position: Int?, val points: Int?, val id: String?, val name: String)

    /**
     * League/group position of both teams. API-Football /standings first (when league+season known and not
     * plan-blocked), then football-data.org standings for covered competitions (by id for fd fixtures, otherwise by
     * name with similarity >= 0.85). Group-aware: rows come from the group that contains the home team.
     */
    private suspend fun standingsFor(
        fixture: Fixture,
        afLeague: Int?,
        afSeason: Int?,
        afHome: Long?,
        afAway: Long?,
        w: MutableList<String>,
    ): StandingsContext? {
        if (afLeague != null && afSeason != null && af.hasKey()) {
            val groups = af.standings(afLeague, afSeason).okOrWarn(w, "Standings (API-Football)")
            if (groups != null) {
                val mapped = groups.map { g ->
                    val label = g.firstOrNull()?.group
                    label to g.mapNotNull { r ->
                        val tid = r.team?.id ?: return@mapNotNull null
                        StandingRow(r.rank, r.points, "af:$tid", r.team?.name ?: "")
                    }
                }
                val ctx = buildStandings(mapped, afHome?.let { "af:$it" }, afAway?.let { "af:$it" }, fixture)
                if (ctx != null) return ctx
            }
        }
        val comp = Competitions.resolve(fixture.competition) ?: return null
        val code = comp.fdCode ?: return null
        if (!fd.hasKey()) return null
        val tables = fd.standings(code).okOrWarn(w, "Standings (football-data.org)") ?: return null
        val mapped = tables.map { t ->
            t.group to t.table.orEmpty().mapNotNull { r ->
                val tid = r.team?.id ?: return@mapNotNull null
                StandingRow(r.position, r.points, "fd:$tid", r.team?.name ?: r.team?.shortName ?: "")
            }
        }
        val homeId = fixture.providerIds["fdHome"]?.let { "fd:$it" }
        val awayId = fixture.providerIds["fdAway"]?.let { "fd:$it" }
        val ctx = buildStandings(mapped, homeId, awayId, fixture)
        if (ctx == null) w += "Standings: teams not found in the ${comp.name} table."
        return ctx
    }

    private fun buildStandings(
        groups: List<Pair<String?, List<StandingRow>>>,
        homeId: String?,
        awayId: String?,
        fixture: Fixture,
    ): StandingsContext? {
        fun find(rows: List<StandingRow>, id: String?, name: String): StandingRow? =
            (if (id != null) rows.firstOrNull { it.id == id } else null)
                ?: rows.firstOrNull { TeamNames.similarity(it.name, name) >= 0.85 }

        var homeGroup: Pair<String?, List<StandingRow>>? = null
        var homeRow: StandingRow? = null
        for (g in groups) {
            val r = find(g.second, homeId, fixture.home.name)
            if (r != null) { homeGroup = g; homeRow = r; break }
        }
        var awayRow: StandingRow? = homeGroup?.let { find(it.second, awayId, fixture.away.name) }
        var sameGroup = awayRow != null
        if (awayRow == null) {
            for (g in groups) {
                val r = find(g.second, awayId, fixture.away.name)
                if (r != null) { awayRow = r; break }
            }
            sameGroup = false
        }
        if (homeRow == null && awayRow == null) return null
        val groupName = homeGroup?.first
        val note = buildString {
            append(if (groups.size > 1) (groupName ?: "Group") else "League table")
            if (homeRow != null && awayRow != null && !sameGroup) append(" (teams are in different groups)")
        }
        return StandingsContext(
            homePosition = homeRow?.position,
            awayPosition = awayRow?.position,
            groupSize = homeGroup?.second?.size,
            homePoints = homeRow?.points,
            awayPoints = awayRow?.points,
            note = note,
        )
    }

    private fun mergeOdds(primary: MarketOdds?, extra: MarketOdds?): MarketOdds? {
        if (primary == null) return extra
        if (extra == null) return primary
        return primary.copy(
            bookmaker = primary.bookmaker + " | " + extra.bookmaker,
            matchResult = primary.matchResult ?: extra.matchResult,
            totals = if (primary.totals.isEmpty()) extra.totals else primary.totals,
        )
    }

    private fun buildNews(
        teamId: Long?,
        injuries: List<AfInjury>?,
        coach: Pair<String, Long>?,
        now: Long,
    ): TeamNews? {
        if (teamId == null) return null
        if (injuries == null && coach == null) return null
        val mine = injuries.orEmpty().filter { it.team?.id == teamId }
        val missing = mutableListOf<String>()
        val notes = mutableListOf<String>()
        for (inj in mine) {
            val p = inj.player ?: continue
            val name = p.name ?: continue
            val reason = p.reason?.trim()?.takeIf { it.isNotEmpty() }
            val type = p.type ?: ""
            val text = if (reason == null) name else "$name ($reason)"
            when {
                type.contains("questionable", ignoreCase = true) -> {
                    if ("Doubtful: $text" !in notes) notes.add("Doubtful: $text")
                }
                else -> {
                    if (text !in missing) missing.add(text)   // "Missing Fixture" or unknown type
                }
            }
        }
        if (injuries != null && mine.isEmpty()) notes += "No injuries/suspensions reported by API-Football."
        var coachChangedAt: Long? = null
        if (coach != null) {
            val since = coach.second
            if (now - since in 0..(RECENT_COACH_DAYS * DAY_MS)) {
                coachChangedAt = since
                notes += "Coach ${coach.first} appointed ${utcDay(since)}."
            }
        } else {
            notes += "Coach change not checked (API-Football coach data unavailable or skipped to save quota)."
        }
        return TeamNews(teamId = "af:$teamId", missingPlayers = missing, coachChangedAt = coachChangedAt, notes = notes)
    }

    // =================================================================== results & stats

    override suspend fun result(fixture: Fixture): DataResult<Fixture> =
        guard("result of ${label(fixture)}") { resultImpl(fixture) }

    private suspend fun resultImpl(fixture: Fixture): DataResult<Fixture> {
        val afId = providerLong(fixture, "af")
        val fdId = providerLong(fixture, "fd")
        if (afId != null && af.hasKey()) {
            return when (val r = af.fixtureById(afId, RESULT_TTL)) {
                is DataResult.Ok -> {
                    val f = r.value.toFixture(fixture.competition)
                    if (f == null) DataResult.Err("API-Football returned an incomplete fixture $afId.")
                    else DataResult.Ok(f.copy(providerIds = fixture.providerIds + f.providerIds))
                }
                is DataResult.Err -> r
            }
        }
        if (fdId != null && fd.hasKey()) {
            return when (val r = fd.match(fdId, RESULT_TTL)) {
                is DataResult.Ok -> DataResult.Ok(
                    r.value.copy(competition = fixture.competition, providerIds = fixture.providerIds + r.value.providerIds)
                )
                is DataResult.Err -> r
            }
        }
        val oddsId = oddsEventId(fixture)
        if (oddsId != null && oddsApi.hasKey()) return oddsResult(fixture, oddsId)
        return when {
            afId != null -> DataResult.Err("API-Football key is missing.", missingKey = ApiFootballClient.KEY_NAME)
            oddsId != null -> DataResult.Err("The Odds API key is missing.", missingKey = OddsApiClient.KEY_NAME)
            fdId != null -> DataResult.Err("football-data.org key is missing.", missingKey = FootballDataOrgClient.KEY_NAME)
            else -> DataResult.Err("Unknown data source for fixture ${fixture.id}.")
        }
    }

    /**
     * Result of an Odds API fixture via /scores (2 credits). No request before kickoff + 105 min. completed=true with
     * both scores -> FINISHED; scores but not completed -> LIVE; otherwise the fixture is returned unchanged.
     */
    private suspend fun oddsResult(fixture: Fixture, eventId: String): DataResult<Fixture> {
        val now = System.currentTimeMillis()
        if (now < fixture.kickoff + 105 * MINUTE_MS) {
            return DataResult.Ok(fixture, listOf("Not finished yet — scores not requested (saves credits)."))
        }
        // /scores only covers the last 3 days (daysFrom max 3): don't spend 2 credits per settlement run on older games.
        if (now > fixture.kickoff + 3 * DAY_MS + 6 * HOUR_MS) {
            return DataResult.Err(
                "The Odds API only keeps scores for 3 days; ${label(fixture)} kicked off ${utcDay(fixture.kickoff)} — settle it manually."
            )
        }
        // SettlementWorker passes a stub (competition = "", providerIds = {"odds": id}): fall back to the remembered sport.
        val sport = fixture.providerIds["oddsSport"]
            ?: Competitions.resolve(fixture.competition)?.oddsSport
            ?: oddsApi.sportOf(eventId)
            ?: return DataResult.Err(
                "No The Odds API sport key known for ${label(fixture)} (competition '${fixture.competition}'); " +
                    "settle it manually or pass the competition."
            )
        val e = when (val r = oddsApi.scoreEvent(sport, eventId)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> return r
        }
        if (e == null) {
            return DataResult.Err(
                "The Odds API has no score for ${label(fixture)} (only the last 3 days are available; it may also be postponed/cancelled)."
            )
        }
        val scores = e.scores.orEmpty()
        fun scoreFor(apiName: String?, fixtureName: String): Int? {
            val exact = scores.firstOrNull { apiName != null && it.name == apiName }
            val s = exact ?: scores.firstOrNull { (it.name ?: "").let { n -> n.isNotEmpty() && TeamNames.similarity(n, fixtureName) >= 0.85 } }
            return s?.score.numberOrNull()?.toInt()
        }
        // The event's home_team/away_team are the provider's own names, the same strings used in scores[].name.
        val swapped = e.homeTeam != null && e.awayTeam != null &&
            TeamNames.similarity(e.homeTeam, fixture.away.name) > TeamNames.similarity(e.homeTeam, fixture.home.name)
        val hg = scoreFor(if (swapped) e.awayTeam else e.homeTeam, fixture.home.name)
        val ag = scoreFor(if (swapped) e.homeTeam else e.awayTeam, fixture.away.name)
        return when {
            e.completed == true && hg != null && ag != null ->
                DataResult.Ok(fixture.copy(status = FixtureStatus.FINISHED, homeGoals = hg, awayGoals = ag))
            e.completed == true ->
                DataResult.Err("The Odds API marks ${label(fixture)} completed but without readable scores.")
            hg != null && ag != null ->
                DataResult.Ok(fixture.copy(status = FixtureStatus.LIVE, homeGoals = hg, awayGoals = ag))
            else -> DataResult.Ok(fixture, listOf("No score reported yet for ${label(fixture)}."))
        }
    }

    /**
     * Extra (not in the core interface): per-team statistics of a finished API-Football fixture,
     * for settling corners / cards / shots-on-target / saves legs.
     */
    suspend fun matchStatistics(fixture: Fixture): DataResult<MatchStatistics> =
        guard("match statistics") { matchStatisticsImpl(fixture) }

    private suspend fun matchStatisticsImpl(fixture: Fixture): DataResult<MatchStatistics> {
        val afId = providerLong(fixture, "af")
            ?: return DataResult.Err("Match statistics need an API-Football fixture (this one is from football-data.org).")
        if (!af.hasKey()) return DataResult.Err("API-Football key is missing.", missingKey = ApiFootballClient.KEY_NAME)
        return when (val r = af.fixtureStatistics(afId)) {
            is DataResult.Ok -> {
                val list = r.value
                if (list.size < 2) return DataResult.Err("No match statistics published for ${label(fixture)} yet.")
                val homeId = fixture.providerIds["afHome"]?.toLongOrNull() ?: fixture.home.id.removePrefix("af:").toLongOrNull()
                val homeEntry = list.firstOrNull { it.team?.id == homeId } ?: list[0]
                val awayEntry = list.firstOrNull { it !== homeEntry } ?: list[1]
                DataResult.Ok(MatchStatistics(fixture.id, homeEntry.toSide(), awayEntry.toSide()))
            }
            is DataResult.Err -> r
        }
    }

    private fun AfFixtureStats.toSide(): SideStatistics {
        fun stat(name: String): Int? =
            statistics.orEmpty().firstOrNull { it.type.equals(name, ignoreCase = true) }?.value.numberOrNull()?.toInt()
        return SideStatistics(
            shotsOnTarget = stat("Shots on Goal"),
            corners = stat("Corner Kicks"),
            yellowCards = stat("Yellow Cards"),
            redCards = stat("Red Cards"),
            fouls = stat("Fouls"),
            goalkeeperSaves = stat("Goalkeeper Saves"),
        )
    }

    // =================================================================== quotas

    override suspend fun quotas(): Map<String, String> = try {
        quotasImpl()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        mapOf("Quotas" to "unavailable (${e.javaClass.simpleName})")
    }

    private suspend fun quotasImpl(): Map<String, String> {
        val now = System.currentTimeMillis()
        val out = linkedMapOf<String, String>()
        out["API-Football"] = if (!af.hasKey()) {
            "No key set"
        } else {
            val server = af.serverRemaining(now)
            val plan = af.planRestriction(now)
            "${af.remainingToday(now)} of ${af.dailyLimit()} requests left today (resets 00:00 UTC)" +
                (if (server != null) "; server reports $server" else "") +
                (if (plan != null) ". FREE-PLAN MODE: the plan refuses current-season data ($plan); using football-data.org / The Odds API fallback" else "")
        }
        out["football-data.org"] = if (!fd.hasKey()) {
            "No key set"
        } else {
            val left = (FootballDataOrgClient.PER_MINUTE - fd.usedThisMinute(now)).coerceAtLeast(0)
            "$left of ${FootballDataOrgClient.PER_MINUTE} requests left this minute"
        }
        out["The Odds API"] = if (!oddsApi.hasKey()) {
            "No key set"
        } else {
            val server = oddsApi.serverRemaining(now)
            val local = (OddsApiClient.MONTHLY_CREDITS - oddsApi.usedThisMonth(now)).coerceAtLeast(0)
            val used = oddsApi.usedThisMonth(now)
            "${server ?: local} of ${OddsApiClient.MONTHLY_CREDITS} credits left in ${monthLabel(now)} ($used used). " +
                "Costs: fixtures list free; odds ${OddsApiClient.COST_PER_CALL} per competition per 30 min; " +
                "BTTS/double chance up to ${OddsApiClient.EXTRA_COST_MAX} per match (only while > ${OddsApiClient.EXTRA_MIN_CREDITS} left); " +
                "result ${OddsApiClient.SCORES_COST} per settled match"
        }
        return out
    }

    // =================================================================== helpers

    private fun providerLong(f: Fixture, key: String): Long? =
        f.providerIds[key]?.toLongOrNull()
            ?: if (f.id.startsWith("$key:")) f.id.removePrefix("$key:").toLongOrNull() else null

    /** Never let an exception escape the gateway: anything unexpected becomes DataResult.Err. */
    private suspend fun <T> guard(what: String, block: suspend () -> DataResult<T>): DataResult<T> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SerializationException) {
        DataResult.Err("Unexpected data format while loading $what: ${e.message ?: "parse error"}")
    } catch (e: Exception) {
        DataResult.Err("Could not load $what: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun oddsEventId(f: Fixture): String? =
        f.providerIds["odds"] ?: if (f.id.startsWith("odds:")) f.id.removePrefix("odds:").takeIf { it.isNotEmpty() } else null

    private fun label(f: Fixture): String = "${f.home.name} v ${f.away.name}"

    private fun monthLabel(now: Long): String {
        val d = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC)
        return "${d.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${d.year}"
    }

    /** Ok -> value (warnings appended); Err -> null with "what: message" appended. */
    private fun <T> DataResult<T>.okOrWarn(w: MutableList<String>, what: String): T? {
        val r = this
        return when (r) {
            is DataResult.Ok -> {
                for (msg in r.warnings) w += "$what: $msg"
                r.value
            }
            is DataResult.Err -> {
                w += "$what: ${r.message}"
                null
            }
        }
    }

    companion object {
        /**
         * Text used in fixtures() warnings when a provider answered fine but lists no matches in the window
         * (international break etc.). Diagnostics/UI can test `warning.contains(NO_MATCHES_MARKER)` to show INFO, not WARN.
         */
        const val NO_MATCHES_MARKER = "no matches scheduled"
        /** Start of the single fixtures() warning that API-Football's free plan refused the current season. */
        const val AF_FREE_PLAN_NOTE = "API-Football free plan: current-season fixtures are not included (expected)"
        private const val RESULT_TTL = 10 * MINUTE_MS
        /** coachChangedAt is only set when the current coach was appointed within this many days. */
        private const val RECENT_COACH_DAYS = 60L
        /** Longest fixtures() window (calendar view). */
        const val MAX_RANGE_DAYS = 14L
        /** Recent-fixture statistics only while more than this share of the API-Football daily limit remains. */
        private const val STATS_MIN_FRACTION = 0.4
        /** Name similarity required on both teams to treat a football-data.org fixture as the same match. */
        private const val CERTAIN_NAME_SCORE = 0.85
    }
}
