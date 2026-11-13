package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.OverUnder
import com.rk.betanalyst.core.PlayerStats
import com.rk.betanalyst.core.ProviderPrediction
import com.rk.betanalyst.core.SettingsStore
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamStats
import com.rk.betanalyst.core.Triple3
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * API-Football v3 (https://v3.football.api-sports.io/, header x-apisports-key, 100 requests/day free).
 * Every call goes through [call]: cache lookup -> daily budget check -> HTTP -> envelope `errors` check.
 */
internal class ApiFootballClient(
    private val settings: SettingsStore,
    private val store: ApiStore,
) {
    private val mutex = Mutex()

    /**
     * Requests the free plan refuses (errors.plan), remembered for the session (and 24 h in the store) so no
     * more quota is spent on them. Key: "season:<year>" when the call has a season, else "path:<path>:<param names>".
     */
    private val planBlocks = ConcurrentHashMap<String, String>()

    fun hasKey(): Boolean = !settings.keys().apiFootball.isNullOrBlank()

    /**
     * Daily request limit of the user's plan: from the `x-ratelimit-requests-limit` header once seen
     * (Pro plans are far above 100), else the free-plan [DAILY_LIMIT].
     */
    suspend fun dailyLimit(): Long = store.usage("af:limit")?.takeIf { it > 0 } ?: DAILY_LIMIT

    /**
     * Remaining requests today. When the server has reported a remaining count today, that value is used minus any
     * requests made since; otherwise limit - local count.
     */
    suspend fun remainingToday(now: Long = System.currentTimeMillis()): Int {
        val day = utcDay(now)
        val used = store.usage("af:day:$day") ?: 0L
        val local = dailyLimit() - used
        val server = store.usage("af:rem:$day")
        val rem = if (server != null) minOf(local, server) else local
        return rem.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /** True when more than [fraction] of the daily limit is still available (quota-heavy extras). */
    suspend fun hasHeadroom(fraction: Double, now: Long = System.currentTimeMillis()): Boolean =
        remainingToday(now) > dailyLimit() * fraction

    suspend fun serverRemaining(now: Long = System.currentTimeMillis()): Long? = store.usage("af:rem:${utcDay(now)}")

    // ------------------------------------------------------------------ core call

    private suspend fun call(
        path: String,
        params: List<Pair<String, String>>,
        ttlMs: Long,
        optional: Boolean = false,
        minRemainingFraction: Double = 0.0,
    ): DataResult<JsonElement> {
        val key = settings.keys().apiFootball
            ?: return DataResult.Err("API-Football key is missing — add it in Settings.", missingKey = KEY_NAME)
        val now = System.currentTimeMillis()
        val cacheKey = "af:$path?" + params.joinToString("&") { "${it.first}=${it.second}" }
        val blockKey = planBlockKey(path, params)
        val blocked = planBlockMessage(blockKey, now)
        if (blocked != null) return DataResult.Err("API-Football free plan: $blocked")

        if (ttlMs > 0) {
            val cached = store.cached(cacheKey, ttlMs, now)
            if (cached != null) {
                val parsed = parseEnvelope(cached)
                if (parsed is DataResult.Ok) return parsed
            }
        }

        val refusal: String? = mutex.withLock {
            val rem = remainingToday(now)
            when {
                rem <= 0 -> "API-Football daily limit (${dailyLimit()} requests) reached — resets at 00:00 UTC."
                optional && rem <= OPTIONAL_RESERVE ->
                    "skipped optional API-Football request to keep quota for essentials ($rem left today)"
                minRemainingFraction > 0.0 && rem <= dailyLimit() * minRemainingFraction ->
                    "skipped quota-heavy API-Football request ($rem left today, needs > ${(minRemainingFraction * 100).toInt()}% of the daily limit)"
                else -> {
                    store.addUsage("af:day:${utcDay(now)}", 1, now)
                    null
                }
            }
        }
        if (refusal != null) return DataResult.Err(refusal)

        val urlBuilder = BASE_URL.toHttpUrl().newBuilder().addPathSegments(path)
        for ((k, v) in params) urlBuilder.addQueryParameter(k, v)
        val res = try {
            Http.get(urlBuilder.build(), mapOf("x-apisports-key" to key))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DataResult.Err("API-Football network error: ${e.message ?: e.javaClass.simpleName}")
        }
        res.headers["x-ratelimit-requests-remaining"]?.trim()?.toLongOrNull()?.let {
            store.setUsage("af:rem:${utcDay(now)}", it, now)
        }
        res.headers["x-ratelimit-requests-limit"]?.trim()?.toLongOrNull()?.let {
            if (it > 0) store.setUsage("af:limit", it, now)
        }
        if (res.code == 429) return DataResult.Err("API-Football rate limit reached (HTTP 429). Try again later.")
        if (res.code == 401 || res.code == 403) {
            return DataResult.Err("API-Football rejected the key (HTTP ${res.code}). Check it in Settings.", missingKey = KEY_NAME)
        }
        if (res.code !in 200..299) return DataResult.Err("API-Football HTTP ${res.code}.")

        val parsed = parseEnvelope(res.body)
        if (parsed is DataResult.Ok && ttlMs > 0) store.putCache(cacheKey, res.body, now)
        if (parsed is DataResult.Err) {
            if (isPlanError(res.body)) {
                planBlocks[blockKey] = parsed.message
                store.setUsage("af:planblock:$blockKey", now, now)
                return parsed
            }
            // API-Football answers HTTP 200 with errors.{token|requests|rateLimit} for key / quota / burst problems.
            when (afErrorKind(res.body)) {
                "token" -> return DataResult.Err(
                    "API-Football rejected the key (${parsed.message.removePrefix("API-Football: ")}). Check it in Settings.",
                    missingKey = KEY_NAME,
                )
                "requests" -> {
                    store.setUsage("af:rem:${utcDay(now)}", 0L, now)
                    return DataResult.Err("API-Football daily request limit reached — resets at 00:00 UTC. (${parsed.message.removePrefix("API-Football: ")})")
                }
                "ratelimit" -> return DataResult.Err("API-Football per-minute rate limit hit — try again in a minute. (${parsed.message.removePrefix("API-Football: ")})")
                else -> Unit
            }
        }
        return parsed
    }

    private fun planBlockKey(path: String, params: List<Pair<String, String>>): String {
        val season = params.firstOrNull { it.first == "season" }?.second
        return if (season != null) "season:$season" else "path:$path:" + params.map { it.first }.sorted().joinToString(",")
    }

    private suspend fun planBlockMessage(blockKey: String, now: Long): String? {
        val mem = planBlocks[blockKey]
        if (mem != null) return mem
        val since = store.usage("af:planblock:$blockKey") ?: return null
        if (now - since !in 0..DAY_MS) return null
        val msg = "request type not available on this plan (blocked earlier today)"
        planBlocks[blockKey] = msg
        return msg
    }

    /** True when the envelope's errors contain a "plan" entry or a free-plan message. */
    private fun isPlanError(body: String): Boolean = afIsPlanError(body)

    /** "token" (bad/missing key), "requests" (daily quota), "ratelimit" (per-minute burst) or null, from errors{}. */
    private fun afErrorKind(body: String): String? = afEnvelopeErrorKind(body)

    /**
     * Message when API-Football is in plan-restricted (free) mode: any block recorded this session, or a
     * stored block for the current season. Null when no restriction has been seen.
     */
    suspend fun planRestriction(now: Long = System.currentTimeMillis()): String? {
        val first = planBlocks.entries.firstOrNull()
        if (first != null) return "${first.key.replace(':', ' ')} — ${first.value}"
        val season = Competitions.seasonFor(now).toString()
        return planBlockMessage("season:$season", now)?.let { "season $season — $it" }
    }

    /** True when fixtures for [season] are known to be refused by the plan (no request is spent to find out). */
    suspend fun isSeasonBlocked(season: Int, now: Long = System.currentTimeMillis()): Boolean =
        planBlockMessage("season:$season", now) != null

    private fun parseEnvelope(body: String): DataResult<JsonElement> {
        val obj = try {
            ProviderJson.parseToJsonElement(body) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return DataResult.Err("API-Football returned unreadable data.")
        val err = errorText(obj["errors"])
        if (err != null) return DataResult.Err("API-Football: $err")
        return DataResult.Ok(obj["response"] ?: JsonNull)
    }

    private fun errorText(e: JsonElement?): String? = when (e) {
        null -> null
        is JsonNull -> null
        is JsonArray -> if (e.isEmpty()) null else e.joinToString("; ") { it.textOrNull() ?: it.toString() }
        is JsonObject -> if (e.isEmpty()) null else e.entries.joinToString("; ") { "${it.key}: ${it.value.textOrNull() ?: it.value.toString()}" }
        is JsonPrimitive -> e.content.takeIf { it.isNotBlank() }
        else -> null
    }

    // ------------------------------------------------------------------ endpoints

    /** Fixtures for one competition in [from,to]; queries every season the range touches. */
    suspend fun fixtures(comp: CompetitionInfo, from: Long, to: Long): DataResult<List<Fixture>> {
        val league = comp.afLeague ?: return DataResult.Err("${comp.name} has no API-Football id.")
        val seasons = linkedSetOf(Competitions.seasonFor(from), Competitions.seasonFor(to))
        val out = mutableListOf<Fixture>()
        val errors = mutableListOf<String>()
        var anyOk = false
        for (season in seasons) {
            val r = call(
                "fixtures",
                listOf(
                    "league" to league.toString(),
                    "season" to season.toString(),
                    "from" to utcDay(from),
                    "to" to utcDay(to),
                ),
                ttlMs = 6 * HOUR_MS,
            )
            when (r) {
                is DataResult.Ok -> {
                    anyOk = true
                    decodeList(r.value, AfFixtureItem.serializer())
                        .mapNotNull { it.toFixture(comp.name) }
                        .filter { it.kickoff in from..to }
                        .forEach { out += it }
                }
                is DataResult.Err -> errors += r.message
            }
        }
        if (!anyOk) return DataResult.Err(errors.joinToString("; "))
        return DataResult.Ok(out.distinctBy { it.id }, errors)
    }

    suspend fun fixtureById(afId: Long, ttlMs: Long): DataResult<AfFixtureItem> {
        return when (val r = call("fixtures", listOf("id" to afId.toString()), ttlMs)) {
            is DataResult.Ok -> {
                val item = decodeList(r.value, AfFixtureItem.serializer()).firstOrNull()
                if (item == null) DataResult.Err("API-Football has no fixture $afId.") else DataResult.Ok(item)
            }
            is DataResult.Err -> r
        }
    }

    /** Pre-match odds. Ok(null) = no odds published. The trimmed MarketOdds is cached 30 min. */
    suspend fun odds(afFixtureId: Long, fixtureId: String): DataResult<MarketOdds?> {
        val now = System.currentTimeMillis()
        val cacheKey = "af:odds-parsed:$afFixtureId"
        val cached = store.cached(cacheKey, 30 * MINUTE_MS, now)
        if (cached != null) {
            if (cached == NONE_MARKER) return DataResult.Ok(null)
            val m = runCatching { ProviderJson.decodeFromString(MarketOdds.serializer(), cached) }.getOrNull()
            if (m != null) return DataResult.Ok(m)
        }
        return when (val r = call("odds", listOf("fixture" to afFixtureId.toString()), ttlMs = 0)) {
            is DataResult.Ok -> {
                val items = decodeList(r.value, AfOddsItem.serializer())
                val m = parseOdds(items, fixtureId, now)
                store.putCache(
                    cacheKey,
                    if (m == null) NONE_MARKER else ProviderJson.encodeToString(MarketOdds.serializer(), m),
                    now,
                )
                DataResult.Ok(m)
            }
            is DataResult.Err -> r
        }
    }

    /** Raw last [n] fixtures of a team (same cached request as [lastMatches]). */
    suspend fun lastFixtureItems(teamId: Long, n: Int = 10): DataResult<List<AfFixtureItem>> {
        return when (val r = call("fixtures", listOf("team" to teamId.toString(), "last" to n.toString()), 6 * HOUR_MS)) {
            is DataResult.Ok -> DataResult.Ok(decodeList(r.value, AfFixtureItem.serializer()))
            is DataResult.Err -> r
        }
    }

    /** Last [n] finished matches of a team (all competitions, friendlies flagged), newest first. */
    suspend fun lastMatches(teamId: Long, before: Long, n: Int = 10): DataResult<List<TeamMatch>> {
        return when (val r = lastFixtureItems(teamId, n)) {
            is DataResult.Ok -> DataResult.Ok(
                r.value.mapNotNull { it.toTeamMatch(teamId) }
                    .filter { it.date < before }
                    .sortedByDescending { it.date }
                    .take(n)
            )
            is DataResult.Err -> r
        }
    }

    /** /predictions for one fixture (cached 6 h, optional). Ok(null) when the provider has none. */
    suspend fun prediction(afFixtureId: Long): DataResult<ProviderPrediction?> {
        return when (val r = call("predictions", listOf("fixture" to afFixtureId.toString()), 6 * HOUR_MS, optional = true)) {
            is DataResult.Ok -> {
                val p = decodeList(r.value, AfPredictionItem.serializer()).firstOrNull()?.predictions
                if (p == null) {
                    DataResult.Ok(null)
                } else {
                    val ph = percent(p.percent?.home)
                    val pd = percent(p.percent?.draw)
                    val pa = percent(p.percent?.away)
                    val advice = p.advice?.trim()?.takeIf { it.isNotEmpty() && !it.equals("No predictions available", true) }
                    val uo = p.underOver.textOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                    if (ph == null && pd == null && pa == null && advice == null && uo == null) {
                        DataResult.Ok(null)
                    } else {
                        DataResult.Ok(ProviderPrediction(source = "API-Football", pHome = ph, pDraw = pd, pAway = pa, advice = advice, underOver = uo))
                    }
                }
            }
            is DataResult.Err -> r
        }
    }

    /** "45%" -> 0.45; null when missing or out of range. */
    private fun percent(e: JsonElement?): Double? = e.numberOrNull()?.takeIf { it in 0.0..100.0 }?.div(100.0)

    /** /standings groups (one list per group; a single list for plain leagues). Cached 12 h, optional. */
    suspend fun standings(league: Int, season: Int): DataResult<List<List<AfStandingRow>>> {
        val r = call(
            "standings",
            listOf("league" to league.toString(), "season" to season.toString()),
            12 * HOUR_MS,
            optional = true,
        )
        return when (r) {
            is DataResult.Ok -> DataResult.Ok(
                decodeList(r.value, AfStandingsItem.serializer())
                    .flatMap { it.league?.standings.orEmpty() }
                    .map { group -> group }
            )
            is DataResult.Err -> r
        }
    }

    /**
     * Per-match averages from /fixtures/statistics over the team's last [maxMatches] finished fixtures before
     * [before]. Each fixture's statistics are cached 24 h (finished matches don't change). Quota-heavy: every
     * uncached fixture costs 1 request and only runs while more than [minFraction] of the daily limit remains.
     * Returns null stats when fewer than [MIN_SAMPLES] matches had statistics.
     */
    suspend fun recentMatchStats(
        teamId: Long,
        before: Long,
        maxMatches: Int = 5,
        minFraction: Double = 0.4,
    ): DataResult<RecentStats> {
        val items = when (val r = lastFixtureItems(teamId)) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> return r
        }
        val finished = items
            .filter { status(it.fixture?.status?.short) == FixtureStatus.FINISHED }
            .filter { (it.kickoffMillis() ?: Long.MAX_VALUE) < before }
            .sortedByDescending { it.kickoffMillis() ?: 0L }
            .take(maxMatches)
        val sot = Agg(); val sotA = Agg(); val cor = Agg(); val corA = Agg()
        val yel = Agg(); val fou = Agg(); val fouW = Agg(); val sav = Agg()
        var sampled = 0
        val notes = mutableListOf<String>()
        for (item in finished) {
            val fid = item.fixture?.id ?: continue
            val stats = when (val r = call("fixtures/statistics", listOf("fixture" to fid.toString()), 24 * HOUR_MS, minRemainingFraction = minFraction)) {
                is DataResult.Ok -> decodeList(r.value, AfFixtureStats.serializer())
                is DataResult.Err -> {
                    notes += r.message
                    break
                }
            }
            val own = stats.firstOrNull { it.team?.id == teamId } ?: continue
            val opp = stats.firstOrNull { st -> val id = st.team?.id; id != null && id != teamId } ?: continue
            sampled++
            sot.add(own.stat("Shots on Goal")); sotA.add(opp.stat("Shots on Goal"))
            cor.add(own.stat("Corner Kicks")); corA.add(opp.stat("Corner Kicks"))
            yel.add(own.stat("Yellow Cards"))
            fou.add(own.stat("Fouls")); fouW.add(opp.stat("Fouls"))
            sav.add(own.stat("Goalkeeper Saves"))
        }
        return DataResult.Ok(
            RecentStats(
                sampled = sampled,
                shotsOnTargetFor = sot.avg(), shotsOnTargetAgainst = sotA.avg(),
                cornersFor = cor.avg(), cornersAgainst = corA.avg(),
                yellowCards = yel.avg(), fouls = fou.avg(), foulsWon = fouW.avg(), saves = sav.avg(),
            ),
            notes.distinct(),
        )
    }

    suspend fun teamStats(league: Int, season: Int, teamId: Long): DataResult<TeamStats?> {
        val r = call(
            "teams/statistics",
            listOf("league" to league.toString(), "season" to season.toString(), "team" to teamId.toString()),
            24 * HOUR_MS,
        )
        return when (r) {
            is DataResult.Ok -> {
                val s = if (r.value is JsonObject) decodeOne(r.value, AfTeamStatistics.serializer()) else null
                DataResult.Ok(s?.toTeamStats("af:$teamId"))
            }
            is DataResult.Err -> r
        }
    }

    suspend fun injuries(afFixtureId: Long): DataResult<List<AfInjury>> {
        return when (val r = call("injuries", listOf("fixture" to afFixtureId.toString()), 6 * HOUR_MS)) {
            is DataResult.Ok -> DataResult.Ok(decodeList(r.value, AfInjury.serializer()))
            is DataResult.Err -> r
        }
    }

    /** Head-to-head (last 10), from [homeId]'s perspective, newest first. */
    suspend fun headToHead(homeId: Long, awayId: Long, before: Long): DataResult<List<TeamMatch>> {
        val r = call(
            "fixtures/headtohead",
            listOf("h2h" to "$homeId-$awayId", "last" to "10"),
            24 * HOUR_MS,
        )
        return when (r) {
            is DataResult.Ok -> DataResult.Ok(
                decodeList(r.value, AfFixtureItem.serializer())
                    .mapNotNull { it.toTeamMatch(homeId) }
                    .filter { it.date < before }
                    .sortedByDescending { it.date }
            )
            is DataResult.Err -> r
        }
    }

    /** Appointment date (UTC millis) of the team's current coach, if the provider lists one. */
    suspend fun currentCoachSince(teamId: Long): DataResult<Pair<String, Long>?> {
        return when (val r = call("coachs", listOf("team" to teamId.toString()), 24 * HOUR_MS, optional = true)) {
            is DataResult.Ok -> {
                var best: Pair<String, Long>? = null
                for (coach in decodeList(r.value, AfCoach.serializer())) {
                    for (c in coach.career.orEmpty()) {
                        if (c.team?.id != teamId || !c.end.isNullOrBlank()) continue
                        val start = parseDayMillis(c.start) ?: continue
                        val current = best
                        if (current == null || start > current.second) best = (coach.name ?: "Coach") to start
                    }
                }
                DataResult.Ok(best)
            }
            is DataResult.Err -> r
        }
    }

    suspend fun topScorers(league: Int, season: Int): DataResult<List<AfPlayerItem>> {
        val r = call(
            "players/topscorers",
            listOf("league" to league.toString(), "season" to season.toString()),
            24 * HOUR_MS,
            optional = true,
        )
        return when (r) {
            is DataResult.Ok -> DataResult.Ok(decodeList(r.value, AfPlayerItem.serializer()))
            is DataResult.Err -> r
        }
    }

    suspend fun lineups(afFixtureId: Long): DataResult<List<AfLineup>> {
        return when (val r = call("fixtures/lineups", listOf("fixture" to afFixtureId.toString()), 10 * MINUTE_MS, optional = true)) {
            is DataResult.Ok -> DataResult.Ok(decodeList(r.value, AfLineup.serializer()))
            is DataResult.Err -> r
        }
    }

    suspend fun fixtureStatistics(afFixtureId: Long): DataResult<List<AfFixtureStats>> {
        return when (val r = call("fixtures/statistics", listOf("fixture" to afFixtureId.toString()), 24 * HOUR_MS)) {
            is DataResult.Ok -> DataResult.Ok(decodeList(r.value, AfFixtureStats.serializer()))
            is DataResult.Err -> r
        }
    }

    // ------------------------------------------------------------------ mapping

    internal fun parseOdds(items: List<AfOddsItem>, fixtureId: String, now: Long): MarketOdds? {
        val books = items.flatMap { it.bookmakers.orEmpty() }
        if (books.isEmpty()) return null
        val ordered = books.sortedWith(
            compareBy<AfBookmaker>(
                { b -> PREFERRED_BOOKS.indexOf((b.name ?: "").trim().lowercase()).let { if (it < 0) 99 else it } },
                { b -> -(b.bets?.size ?: 0) },
            )
        )
        var matchResult: Triple3? = null
        var doubleChance: Triple3? = null
        var btts: OverUnder? = null
        val totals = sortedMapOf<Double, OverUnder>()
        val corners = sortedMapOf<Double, OverUnder>()
        val cards = sortedMapOf<Double, OverUnder>()
        val used = linkedSetOf<String>()

        for (book in ordered) {
            val name = book.name ?: "bookmaker ${book.id ?: "?"}"
            for (bet in book.bets.orEmpty()) {
                val values = bet.values.orEmpty()
                when (normBetName(bet.name)) {
                    "matchwinner" -> if (matchResult == null) {
                        val h = price(values, "home"); val d = price(values, "draw"); val a = price(values, "away")
                        if (h != null && d != null && a != null) { matchResult = Triple3(h, d, a); used += name }
                    }
                    "doublechance" -> if (doubleChance == null) {
                        val hd = price(values, "home/draw"); val ha = price(values, "home/away"); val da = price(values, "draw/away")
                        if (hd != null && ha != null && da != null) { doubleChance = Triple3(hd, ha, da); used += name }
                    }
                    "bothteamsscore" -> if (btts == null) {
                        val y = price(values, "yes"); val n = price(values, "no")
                        if (y != null && n != null) { btts = OverUnder(y, n); used += name }
                    }
                    "goalsoverunder" -> if (mergeLines(totals, values)) used += name
                    "cornersoverunder" -> if (mergeLines(corners, values)) used += name
                    "cardsoverunder" -> if (mergeLines(cards, values)) used += name
                    else -> Unit
                }
            }
        }
        if (matchResult == null && doubleChance == null && btts == null && totals.isEmpty() && corners.isEmpty() && cards.isEmpty()) {
            return null
        }
        return MarketOdds(
            fixtureId = fixtureId,
            bookmaker = "API-Football: " + used.take(3).joinToString(", ") + if (used.size > 3) " +${used.size - 3}" else "",
            fetchedAt = now,
            matchResult = matchResult,
            doubleChance = doubleChance,
            totals = totals.toMap(),
            btts = btts,
            cornersTotals = corners.toMap(),
            cardsTotals = cards.toMap(),
        )
    }

    private fun normBetName(n: String?): String = n?.lowercase()?.filter { it.isLetterOrDigit() } ?: ""

    private fun price(values: List<AfOddValue>, label: String): Double? =
        values.firstOrNull { it.value.textOrNull()?.trim()?.lowercase() == label }
            ?.odd.numberOrNull()?.takeIf { it > 1.0 }

    /** Adds "Over x"/"Under x" pairs for lines not already present. Returns true if any line was added. */
    private fun mergeLines(target: MutableMap<Double, OverUnder>, values: List<AfOddValue>): Boolean {
        val over = HashMap<Double, Double>()
        val under = HashMap<Double, Double>()
        for (v in values) {
            val text = v.value.textOrNull()?.trim()?.lowercase() ?: continue
            val parts = text.split(' ').filter { it.isNotEmpty() }
            if (parts.size != 2) continue
            val line = parts[1].toDoubleOrNull() ?: continue
            val p = v.odd.numberOrNull()?.takeIf { it > 1.0 } ?: continue
            when (parts[0]) {
                "over" -> over[line] = p
                "under" -> under[line] = p
            }
        }
        var added = false
        for ((line, o) in over) {
            val u = under[line] ?: continue
            if (!target.containsKey(line)) {
                target[line] = OverUnder(o, u)
                added = true
            }
        }
        return added
    }

    /** Average of non-null samples; null with fewer than MIN_SAMPLES values. */
    private class Agg {
        private val values = mutableListOf<Double>()
        fun add(v: Double?) { if (v != null) values += v }
        fun avg(): Double? = if (values.size < ApiFootballClient.MIN_SAMPLES) null else Math.round(values.average() * 100.0) / 100.0
    }

    private fun AfFixtureStats.stat(name: String): Double? =
        statistics.orEmpty().firstOrNull { it.type.equals(name, ignoreCase = true) }?.value.numberOrNull()

    companion object {
        const val MIN_SAMPLES = 3
        const val KEY_NAME = "apiFootball"
        const val DAILY_LIMIT = 100L
        /** Optional calls (coach, top scorers, lineups) are skipped when this few requests remain. */
        const val OPTIONAL_RESERVE = 25
        private const val BASE_URL = "https://v3.football.api-sports.io/"
        private const val NONE_MARKER = "__none__"
        private val PREFERRED_BOOKS = listOf("bet365", "pinnacle", "unibet", "bwin", "1xbet", "william hill", "marathonbet", "10bet")

        private val FINISHED_CODES = setOf("FT", "AET", "PEN", "AWD", "WO")

        fun status(short: String?): FixtureStatus = when (short) {
            "FT", "AET", "PEN", "AWD", "WO" -> FixtureStatus.FINISHED
            "1H", "HT", "2H", "ET", "BT", "P", "LIVE", "INT", "SUSP" -> FixtureStatus.LIVE
            "PST" -> FixtureStatus.POSTPONED
            "CANC", "ABD" -> FixtureStatus.CANCELLED
            else -> FixtureStatus.SCHEDULED
        }
    }
}

// ---------------------------------------------------------------------- envelope error helpers (testable)

/**
 * True when the envelope's errors contain a "plan" entry or a free-plan message, e.g.
 * {"plan":"Free plans do not have access to this season, try from 2022 to 2024."} or "... to the Last parameter.".
 */
internal fun afIsPlanError(body: String): Boolean {
    val obj = runCatching { ProviderJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
    val errors = obj["errors"]
    if (errors is JsonObject && errors.keys.any { it.equals("plan", ignoreCase = true) }) return true
    val text = when (errors) {
        is JsonObject -> errors.values.joinToString(" ") { it.textOrNull() ?: it.toString() }
        is JsonArray -> errors.joinToString(" ") { it.textOrNull() ?: it.toString() }
        is JsonPrimitive -> errors.textOrNull() ?: ""
        else -> ""
    }
    if (text.isBlank()) return false
    return text.contains("free plan", ignoreCase = true) ||
        (text.contains("plan", ignoreCase = true) && text.contains("access", ignoreCase = true))
}

/**
 * Kind of a non-plan error in an API-Football envelope: "token" (key missing/invalid), "requests" (daily limit),
 * "ratelimit" (per-minute limit) or null. Keys are matched case-insensitively; an errors *array* of strings is
 * classified by its text.
 */
internal fun afEnvelopeErrorKind(body: String): String? {
    val obj = runCatching { ProviderJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
    val errors = obj["errors"]
    if (errors is JsonObject) {
        val keys = errors.keys.map { it.lowercase() }
        return when {
            "token" in keys -> "token"
            "requests" in keys -> "requests"
            "ratelimit" in keys -> "ratelimit"
            else -> null
        }
    }
    if (errors is JsonArray) {
        val text = errors.joinToString(" ") { it.textOrNull() ?: it.toString() }.lowercase()
        return when {
            text.contains("application key") || text.contains("api key") -> "token"
            text.contains("request limit for the day") -> "requests"
            text.contains("too many requests") -> "ratelimit"
            else -> null
        }
    }
    return null
}

// ---------------------------------------------------------------------- DTO -> model

internal fun AfFixtureItem.kickoffMillis(): Long? {
    val fx = fixture ?: return null
    val ts = fx.timestamp
    return if (ts != null) ts * 1000L else parseIsoMillis(fx.date)
}

/** [competitionName] is the canonical name requested; null uses the provider's league name. */
internal fun AfFixtureItem.toFixture(competitionName: String?): Fixture? {
    val fx = fixture ?: return null
    val fid = fx.id ?: return null
    val home = teams?.home ?: return null
    val away = teams?.away ?: return null
    val hid = home.id ?: return null
    val aid = away.id ?: return null
    val kickoff = kickoffMillis() ?: return null
    val st = ApiFootballClient.status(fx.status?.short)
    val ft = score?.fulltime
    val hg = if (st == FixtureStatus.FINISHED) ft?.home ?: goals?.home else goals?.home
    val ag = if (st == FixtureStatus.FINISHED) ft?.away ?: goals?.away else goals?.away
    val lg = league
    val ids = linkedMapOf("af" to fid.toString(), "afHome" to hid.toString(), "afAway" to aid.toString())
    lg?.id?.let { ids["afLeague"] = it.toString() }
    lg?.season?.let { ids["afSeason"] = it.toString() }
    val compName = competitionName ?: Competitions.byAfLeague(lg?.id)?.name ?: lg?.name ?: "Unknown"
    return Fixture(
        id = "af:$fid",
        competition = compName,
        stage = lg?.round,
        home = Team("af:$hid", home.name ?: "Home", null),
        away = Team("af:$aid", away.name ?: "Away", null),
        kickoff = kickoff,
        status = st,
        homeGoals = hg,
        awayGoals = ag,
        providerIds = ids,
    )
}

/** Finished match seen from [teamId]'s side (90-minute score when available). */
internal fun AfFixtureItem.toTeamMatch(teamId: Long): TeamMatch? {
    val short = fixture?.status?.short ?: return null
    if (ApiFootballClient.status(short) != FixtureStatus.FINISHED) return null
    val home = teams?.home ?: return null
    val away = teams?.away ?: return null
    val ft = score?.fulltime
    val hg = ft?.home ?: goals?.home ?: return null
    val ag = ft?.away ?: goals?.away ?: return null
    val isHome = home.id == teamId
    if (!isHome && away.id != teamId) return null
    val date = kickoffMillis() ?: return null
    val leagueName = league?.name ?: "Unknown"
    return TeamMatch(
        date = date,
        competition = leagueName,
        opponent = (if (isHome) away.name else home.name) ?: "Unknown",
        home = isHome,
        goalsFor = if (isHome) hg else ag,
        goalsAgainst = if (isHome) ag else hg,
        friendly = leagueName.contains("friendl", ignoreCase = true),
    )
}

internal fun AfTeamStatistics.toTeamStats(teamId: String): TeamStats? {
    val played = fixtures?.played?.total ?: return null
    if (played <= 0) return null
    val gf = goals?.goalsFor
    val ga = goals?.goalsAgainst
    val goalsFor = gf?.average?.total.numberOrNull() ?: gf?.total?.total?.let { it.toDouble() / played }
    val goalsAgainst = ga?.average?.total.numberOrNull() ?: ga?.total?.total?.let { it.toDouble() / played }
    val yellowTotals = cards?.yellow?.values?.mapNotNull { it?.total }.orEmpty()
    val yellow = if (yellowTotals.isEmpty()) null else yellowTotals.sum().toDouble() / played
    return TeamStats(
        teamId = teamId,
        matches = played,
        goalsFor = goalsFor,
        goalsAgainst = goalsAgainst,
        yellowCards = yellow,
    )
}

internal fun AfPlayerItem.toPlayerStats(teamIds: Set<Long>, starters: Set<Long>?): PlayerStats? {
    val p = player ?: return null
    val pid = p.id ?: return null
    val stat = statistics.orEmpty().firstOrNull { st -> val id = st.team?.id; id != null && id in teamIds } ?: return null
    val tid = stat.team?.id ?: return null
    return PlayerStats(
        playerId = "af:$pid",
        name = p.name ?: "Player $pid",
        teamId = "af:$tid",
        minutes = stat.games?.minutes ?: 0,
        goals = stat.goals?.total ?: 0,
        assists = stat.goals?.assists ?: 0,
        shotsOnTarget = stat.shots?.on ?: 0,
        expectedStarter = starters?.contains(pid),
    )
}

/** Per-match averages from recent fixture statistics (null = fewer than MIN_SAMPLES values). */
internal class RecentStats(
    val sampled: Int,
    val shotsOnTargetFor: Double?, val shotsOnTargetAgainst: Double?,
    val cornersFor: Double?, val cornersAgainst: Double?,
    val yellowCards: Double?, val fouls: Double?, val foulsWon: Double?, val saves: Double?,
) {
    fun isEmpty(): Boolean = listOf(shotsOnTargetFor, shotsOnTargetAgainst, cornersFor, cornersAgainst, yellowCards, fouls, foulsWon, saves)
        .all { it == null }
}
