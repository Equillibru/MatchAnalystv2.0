package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.SettingsStore
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.TeamMatch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.coroutines.cancellation.CancellationException

/**
 * football-data.org v4 (https://api.football-data.org/v4/, header X-Auth-Token, 10 requests/minute free).
 * Used as the fixtures/results fallback for the competitions its free tier covers (CL, PL, PD, SA, BL1, FL1, PPL, DED).
 */
internal class FootballDataOrgClient(
    private val settings: SettingsStore,
    private val store: ApiStore,
) {
    private val mutex = Mutex()

    fun hasKey(): Boolean = !settings.keys().footballData.isNullOrBlank()

    suspend fun usedThisMinute(now: Long = System.currentTimeMillis()): Long = store.usage("fd:min:${now / MINUTE_MS}") ?: 0L

    suspend fun serverAvailableMinute(): Long? = store.usage("fd:avail")

    private suspend fun call(pathSegments: String, params: List<Pair<String, String>>, ttlMs: Long): DataResult<String> {
        val key = settings.keys().footballData
            ?: return DataResult.Err("football-data.org key is missing — add it in Settings.", missingKey = KEY_NAME)
        val cacheKey = "fd:$pathSegments?" + params.joinToString("&") { "${it.first}=${it.second}" }
        if (ttlMs > 0) {
            val cached = store.cached(cacheKey, ttlMs, System.currentTimeMillis())
            if (cached != null) return DataResult.Ok(cached)
        }

        val urlBuilder = BASE_URL.toHttpUrl().newBuilder().addPathSegments(pathSegments)
        for ((k, v) in params) urlBuilder.addQueryParameter(k, v)
        val url = urlBuilder.build()
        var attempt = 0
        var res: HttpResult? = null
        var now = 0L
        while (true) {
            attempt++
            // 10 requests per rolling minute: wait (once, < 61 s) for the next minute window when full.
            val ok = mutex.withLock {
                var t = System.currentTimeMillis()
                if ((store.usage("fd:min:${t / MINUTE_MS}") ?: 0L) >= PER_MINUTE) {
                    delay(MINUTE_MS - (t % MINUTE_MS) + 500L)
                    t = System.currentTimeMillis()
                }
                if ((store.usage("fd:min:${t / MINUTE_MS}") ?: 0L) >= PER_MINUTE) {
                    false
                } else {
                    store.addUsage("fd:min:${t / MINUTE_MS}", 1, t)
                    true
                }
            }
            if (!ok) return DataResult.Err("football-data.org limit (10 requests/minute) reached — try again in a minute.")

            now = System.currentTimeMillis()
            val r = try {
                Http.get(url, mapOf("X-Auth-Token" to key))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return DataResult.Err("football-data.org network error: ${e.message ?: e.javaClass.simpleName}")
            }
            val avail = r.headers["X-Requests-Available-Minute"]?.trim()?.toLongOrNull()
            if (avail != null) {
                store.setUsage("fd:avail", avail, now)
                // Sync the local minute counter with the server (other devices/apps may share the key).
                val minuteKey = "fd:min:${now / MINUTE_MS}"
                val serverUsed = (PER_MINUTE - avail).coerceIn(0L, PER_MINUTE)
                if (serverUsed > (store.usage(minuteKey) ?: 0L)) store.setUsage(minuteKey, serverUsed, now)
            }
            // HTTP 429 {"message":"You reached your request limit. Wait 52 seconds.","errorCode":429}: wait once and retry.
            if (r.code == 429 && attempt == 1) {
                val msg = runCatching { ProviderJson.decodeFromString(FdError.serializer(), r.body).message }.getOrNull()
                val waitS = fdWaitSeconds(msg) ?: 61L
                store.setUsage("fd:min:${now / MINUTE_MS}", PER_MINUTE, now)
                delay((waitS.coerceIn(1L, 61L) + 1L) * 1000L)
                continue
            }
            res = r
            break
        }
        val resp = res ?: return DataResult.Err("football-data.org: no response.")
        if (resp.code !in 200..299) {
            val msg = runCatching { ProviderJson.decodeFromString(FdError.serializer(), resp.body).message }.getOrNull()
            return when (resp.code) {
                429 -> DataResult.Err("football-data.org rate limit (HTTP 429): ${msg ?: "wait a minute"}")
                400 -> DataResult.Err("football-data.org rejected the request: ${msg ?: "HTTP 400"}")
                401 -> DataResult.Err("football-data.org rejected the key (HTTP 401).", missingKey = KEY_NAME)
                403 -> DataResult.Err("football-data.org: not available on your plan (HTTP 403). ${msg ?: ""}".trim())
                404 -> DataResult.Err("football-data.org: not found (HTTP 404).")
                else -> DataResult.Err("football-data.org HTTP ${resp.code}. ${msg ?: ""}".trim())
            }
        }
        if (ttlMs > 0) store.putCache(cacheKey, resp.body, now)
        return DataResult.Ok(resp.body)
    }

    /** Null when the body is not a readable match list (corrupt cache / unexpected shape). */
    private fun matchesOrNull(body: String): List<FdMatch>? =
        runCatching { ProviderJson.decodeFromString(FdMatches.serializer(), body).matches.orEmpty() }.getOrNull()

    private fun matches(body: String): List<FdMatch> = matchesOrNull(body) ?: emptyList()

    suspend fun fixtures(comp: CompetitionInfo, from: Long, to: Long): DataResult<List<Fixture>> {
        val code = comp.fdCode ?: return DataResult.Err("${comp.name} is not covered by football-data.org's free tier.")
        val r = call(
            "competitions/$code/matches",
            listOf("dateFrom" to utcDay(from), "dateTo" to utcDay(to)),
            6 * HOUR_MS,
        )
        return when (r) {
            is DataResult.Ok -> {
                val list = matchesOrNull(r.value)
                if (list == null) {
                    DataResult.Err("football-data.org returned an unexpected response format.")
                } else {
                    DataResult.Ok(list.mapNotNull { it.toFixture(comp.name) }.filter { it.kickoff in from..to })
                }
            }
            is DataResult.Err -> r
        }
    }

    suspend fun match(fdId: Long, ttlMs: Long): DataResult<Fixture> {
        return when (val r = call("matches/$fdId", emptyList(), ttlMs)) {
            is DataResult.Ok -> {
                val m = runCatching { ProviderJson.decodeFromString(FdMatch.serializer(), r.value) }.getOrNull()
                val f = m?.toFixture(null)
                if (f == null) DataResult.Err("football-data.org returned no data for match $fdId.") else DataResult.Ok(f)
            }
            is DataResult.Err -> r
        }
    }

    /** Last up to [n] finished matches of a team before [before] (looks back 150 days), newest first. */
    suspend fun lastMatches(teamId: Long, before: Long, n: Int = 10): DataResult<List<TeamMatch>> {
        val r = call(
            "teams/$teamId/matches",
            listOf(
                "status" to "FINISHED",
                "dateFrom" to utcDay(before - 150L * DAY_MS),
                "dateTo" to utcDay(before - DAY_MS),
                "limit" to "60",
            ),
            6 * HOUR_MS,
        )
        return when (r) {
            is DataResult.Ok -> DataResult.Ok(
                matches(r.value).mapNotNull { it.toTeamMatch(teamId) }
                    .filter { it.date < before }
                    .sortedByDescending { it.date }
                    .take(n)
            )
            is DataResult.Err -> r
        }
    }

    /** Head-to-head for a match (last 10), from [homeTeamId]'s perspective, newest first. */
    suspend fun headToHead(fdMatchId: Long, homeTeamId: Long, before: Long): DataResult<List<TeamMatch>> {
        return when (val r = call("matches/$fdMatchId/head2head", listOf("limit" to "10"), 24 * HOUR_MS)) {
            is DataResult.Ok -> DataResult.Ok(
                matches(r.value).mapNotNull { it.toTeamMatch(homeTeamId) }
                    .filter { it.date < before }
                    .sortedByDescending { it.date }
            )
            is DataResult.Err -> r
        }
    }

    /** TOTAL standings tables of a competition (one per group for group stages). Cached 12 h. */
    suspend fun standings(code: String): DataResult<List<FdStanding>> {
        return when (val r = call("competitions/$code/standings", emptyList(), 12 * HOUR_MS)) {
            is DataResult.Ok -> {
                val parsed = runCatching { ProviderJson.decodeFromString(FdStandingsResponse.serializer(), r.value) }.getOrNull()
                if (parsed == null) {
                    DataResult.Err("football-data.org returned unreadable standings.")
                } else {
                    val all = parsed.standings.orEmpty()
                    val total = all.filter { it.type == null || it.type.equals("TOTAL", ignoreCase = true) }
                    DataResult.Ok(total.ifEmpty { all })
                }
            }
            is DataResult.Err -> r
        }
    }

    companion object {
        const val KEY_NAME = "footballData"
        const val PER_MINUTE = 10L
        private const val BASE_URL = "https://api.football-data.org/v4/"

        fun status(s: String?): FixtureStatus = when (s) {
            "FINISHED", "AWARDED" -> FixtureStatus.FINISHED
            "IN_PLAY", "PAUSED", "SUSPENDED", "LIVE" -> FixtureStatus.LIVE
            "POSTPONED" -> FixtureStatus.POSTPONED
            "CANCELLED" -> FixtureStatus.CANCELLED
            else -> FixtureStatus.SCHEDULED   // SCHEDULED, TIMED
        }
    }
}

/** 90-minute score: regularTime when the match went to extra time, else fullTime. */
private fun FdMatch.goals90(): Pair<Int?, Int?> {
    val rt = score?.regularTime
    val ft = score?.fullTime
    return if (rt?.home != null && rt.away != null) rt.home to rt.away else ft?.home to ft?.away
}

internal fun FdMatch.toFixture(competitionName: String?): Fixture? {
    val mid = id ?: return null
    val h = homeTeam ?: return null
    val a = awayTeam ?: return null
    val hid = h.id ?: return null
    val aid = a.id ?: return null
    val kickoff = parseIsoMillis(utcDate) ?: return null
    val (hg, ag) = goals90()
    val code = competition?.code
    val ids = linkedMapOf("fd" to mid.toString(), "fdHome" to hid.toString(), "fdAway" to aid.toString())
    if (code != null) ids["fdCode"] = code
    return Fixture(
        id = "fd:$mid",
        competition = competitionName ?: Competitions.byFdCode(code)?.name ?: competition?.name ?: "Unknown",
        stage = stage,
        home = Team("fd:$hid", h.name ?: h.shortName ?: "Home", null),
        away = Team("fd:$aid", a.name ?: a.shortName ?: "Away", null),
        kickoff = kickoff,
        status = FootballDataOrgClient.status(status),
        homeGoals = hg,
        awayGoals = ag,
        providerIds = ids,
    )
}

internal fun FdMatch.toTeamMatch(teamId: Long): TeamMatch? {
    if (FootballDataOrgClient.status(status) != FixtureStatus.FINISHED) return null
    val h = homeTeam ?: return null
    val a = awayTeam ?: return null
    val (hg, ag) = goals90()
    if (hg == null || ag == null) return null
    val isHome = h.id == teamId
    if (!isHome && a.id != teamId) return null
    val date = parseIsoMillis(utcDate) ?: return null
    return TeamMatch(
        date = date,
        competition = competition?.name ?: "Unknown",
        opponent = (if (isHome) a.name else h.name) ?: "Unknown",
        home = isHome,
        goalsFor = if (isHome) hg else ag,
        goalsAgainst = if (isHome) ag else hg,
        friendly = false,   // football-data.org does not carry friendlies
    )
}

/** Seconds from football-data.org's 429 message ("You reached your request limit. Wait 52 seconds."); null if absent. */
internal fun fdWaitSeconds(msg: String?): Long? {
    if (msg.isNullOrBlank()) return null
    val m = Regex("(?i)wait\\s+(\\d{1,3})\\s*sec").find(msg) ?: return null
    return m.groupValues[1].toLongOrNull()
}
