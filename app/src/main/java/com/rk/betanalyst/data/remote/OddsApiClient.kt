package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.OverUnder
import com.rk.betanalyst.core.SettingsStore
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.Triple3
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/**
 * The Odds API v4 (https://api.the-odds-api.com/v4/, 500 credits/month free).
 *  - odds:   /sports/{sport}/odds?regions=eu&markets=h2h,totals  -> 2 credits (markets x regions), cached 30 min.
 *            Doubles as the free-tier FIXTURE source for competitions the other providers can't serve.
 *  - scores: /sports/{sport}/scores?daysFrom=3 (one call per sport)  -> 2 credits (with daysFrom), list cached 30 min,
 *            finished events 7 days.
 */
internal class OddsApiClient(
    private val settings: SettingsStore,
    private val store: ApiStore,
) {
    private val mutex = Mutex()
    private val eventList = ListSerializer(OddsEvent.serializer())
    private val scoreList = ListSerializer(OddsScoreEvent.serializer())
    private val sportList = ListSerializer(OddsSport.serializer())

    fun hasKey(): Boolean = !settings.keys().oddsApi.isNullOrBlank()

    suspend fun usedThisMonth(now: Long = System.currentTimeMillis()): Long = store.usage("odds:used:${utcMonth(now)}") ?: 0L

    suspend fun serverRemaining(now: Long = System.currentTimeMillis()): Long? = store.usage("odds:rem:${utcMonth(now)}")

    // ------------------------------------------------------------------ core request

    /** Budget check (monthly credits) -> HTTP -> header bookkeeping. Returns the raw body. */
    private suspend fun request(build: (HttpUrl.Builder) -> Unit, cost: Long, what: String): DataResult<String> {
        val key = settings.keys().oddsApi
            ?: return DataResult.Err("The Odds API key is missing — add it in Settings.", missingKey = KEY_NAME)
        val now = System.currentTimeMillis()
        val month = utcMonth(now)
        val refusal: String? = mutex.withLock {
            val used = store.usage("odds:used:$month") ?: 0L
            val serverRem = store.usage("odds:rem:$month")
            if (used + cost > MONTHLY_CREDITS || (serverRem != null && serverRem < cost)) {
                "The Odds API monthly credits ($MONTHLY_CREDITS) are used up — resets next month."
            } else {
                store.addUsage("odds:used:$month", cost, now)
                null
            }
        }
        if (refusal != null) return DataResult.Err(refusal)

        val builder = BASE_URL.toHttpUrl().newBuilder()
        build(builder)
        builder.addQueryParameter("apiKey", key)
        val url = builder.build()
        var attempt = 0
        while (true) {
            attempt++
            val res = try {
                Http.get(url, emptyMap())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return DataResult.Err("The Odds API network error: ${e.message ?: e.javaClass.simpleName}")
            }
            res.headers["x-requests-remaining"]?.trim()?.toDoubleOrNull()?.let { store.setUsage("odds:rem:$month", it.toLong(), now) }
            res.headers["x-requests-used"]?.trim()?.toDoubleOrNull()?.let { store.setUsage("odds:used:$month", it.toLong(), now) }
            if (res.code in 200..299) return DataResult.Ok(res.body)
            // EXCEEDED_FREQ_LIMIT (burst limit, HTTP 429): the docs say to space requests out over a few seconds.
            if (res.code == 429 && attempt == 1) {
                delay(RETRY_429_MS)
                continue
            }
            val err = errorFor(res.code, res.body, what)
            if (err.message.startsWith(QUOTA_PREFIX)) store.setUsage("odds:rem:$month", 0L, now)
            return err
        }
    }

    /**
     * Readable error from the status and the JSON error body ({message, error_code}). Quota exhaustion comes back
     * as HTTP 401 with error_code OUT_OF_USAGE_CREDITS ("Usage quota has been reached"), so 401 is NOT always a bad key.
     */
    private fun errorFor(code: Int, body: String, what: String): DataResult.Err = oddsApiError(code, body, what)

    // ------------------------------------------------------------------ sports list (free)

    /** All sports incl. out-of-season (`all=true`). Free per docs ("does not count against the usage quota"); cached 24 h. */
    suspend fun sports(): DataResult<List<OddsSport>> {
        val now = System.currentTimeMillis()
        val cacheKey = "odds:sports"
        val cached = store.cached(cacheKey, 24 * HOUR_MS, now)
        if (cached != null) {
            val list = runCatching { ProviderJson.decodeFromString(sportList, cached) }.getOrNull()
            if (list != null) return DataResult.Ok(list)
        }
        val r = request(
            build = { b -> b.addPathSegment("sports").addQueryParameter("all", "true") },
            cost = 0,
            what = "sports list",
        )
        return when (r) {
            is DataResult.Ok -> {
                val list = runCatching { ProviderJson.decodeFromString(sportList, r.value) }.getOrNull()
                if (list == null) {
                    DataResult.Err("The Odds API returned an unreadable sports list.")
                } else {
                    store.putCache(cacheKey, ProviderJson.encodeToString(sportList, list), now)
                    DataResult.Ok(list)
                }
            }
            is DataResult.Err -> r
        }
    }

    /** Sport key to use for [comp] (null = none) plus a warning to show, if any. */
    class SportChoice(val key: String?, val warning: String?)

    /**
     * Checks the configured key against the live sports list. Unknown key -> keyword discovery
     * (e.g. Romania); inactive key -> still used, with a warning that no events are posted.
     * When the list can't be loaded the configured key is used unchecked.
     */
    suspend fun resolveSport(comp: CompetitionInfo): SportChoice {
        val configured = comp.oddsSport
        val list = when (val r = sports()) {
            is DataResult.Ok -> r.value
            is DataResult.Err -> return SportChoice(
                configured,
                if (configured == null) "${comp.name}: no The Odds API sport known (${r.message})." else null,
            )
        }
        if (configured != null) {
            val entry = list.firstOrNull { it.key == configured }
            if (entry != null) {
                return SportChoice(
                    configured,
                    if (entry.active == false) "${comp.name}: ${CompositeFootballGateway.NO_MATCHES_MARKER} on The Odds API right now ('$configured' has no open markets: between matchdays, break or out of season)." else null,
                )
            }
        }
        if (comp.oddsKeywords.isNotEmpty()) {
            val excluded = listOf("cup", "women", "qualif", "winner", "second", "_2", "u21", "u19", "copa", "pokal")
            val found = list.firstOrNull { sp ->
                val key = sp.key ?: ""
                val text = (key + " " + (sp.title ?: "") + " " + (sp.description ?: "")).lowercase()
                key.startsWith("soccer_") && sp.hasOutrights != true &&
                    comp.oddsKeywords.any { text.contains(it) } && excluded.none { key.contains(it) }
            }
            val fk = found?.key
            if (found != null && fk != null) {
                return SportChoice(
                    fk,
                    "${comp.name}: using The Odds API sport '$fk' (${found.title ?: fk}) found in the sports list" +
                        (if (found.active == false) "; it is not active right now." else "."),
                )
            }
        }
        return SportChoice(
            null,
            if (configured != null) {
                "${comp.name}: The Odds API sport '$configured' is not in the provider's sports list — no free fixtures/odds."
            } else {
                "${comp.name}: no free odds source (The Odds API does not list this competition)."
            },
        )
    }

    /**
     * Fixtures-only event list for a sport. Free per docs ("does not count against the usage quota"); cached 30 min.
     * Lists in-play and pre-match events (in practice those with posted odds).
     */
    suspend fun listEvents(sport: String): DataResult<List<OddsEvent>> {
        val now = System.currentTimeMillis()
        val cacheKey = "odds:events:$sport"
        val cached = store.cached(cacheKey, 30 * MINUTE_MS, now)
        if (cached != null) {
            val list = runCatching { ProviderJson.decodeFromString(eventList, cached) }.getOrNull()
            if (list != null) return DataResult.Ok(list)
        }
        val r = request(
            build = { b ->
                b.addPathSegment("sports").addPathSegment(sport).addPathSegment("events")
                    .addQueryParameter("dateFormat", "iso")
            },
            cost = 0,
            what = "events '$sport'",
        )
        return when (r) {
            is DataResult.Ok -> {
                val list = runCatching { ProviderJson.decodeFromString(eventList, r.value) }.getOrNull()
                if (list == null) {
                    DataResult.Err("The Odds API returned an unreadable events list.")
                } else {
                    store.putCache(cacheKey, ProviderJson.encodeToString(eventList, list), now)
                    DataResult.Ok(list)
                }
            }
            is DataResult.Err -> r
        }
    }

    // ------------------------------------------------------------------ odds (+ fixtures)

    /** Upcoming/live events with h2h + totals prices for one sport key; cached 30 min. */
    suspend fun events(sport: String): DataResult<List<OddsEvent>> {
        val now = System.currentTimeMillis()
        val cacheKey = "odds:sport:$sport"
        val cached = store.cached(cacheKey, 30 * MINUTE_MS, now)
        if (cached != null) {
            val list = runCatching { ProviderJson.decodeFromString(eventList, cached) }.getOrNull()
            if (list != null) return DataResult.Ok(list)
        }
        val r = request(
            build = { b ->
                b.addPathSegment("sports").addPathSegment(sport).addPathSegment("odds")
                    .addQueryParameter("regions", "eu")
                    .addEncodedQueryParameter("markets", "h2h,totals")
                    .addQueryParameter("oddsFormat", "decimal")
                    .addQueryParameter("dateFormat", "iso")
            },
            cost = ODDS_COST,
            what = "odds '$sport'",
        )
        return when (r) {
            is DataResult.Ok -> {
                val list = runCatching { ProviderJson.decodeFromString(eventList, r.value) }.getOrNull()
                if (list == null) {
                    DataResult.Err("The Odds API returned unreadable data.")
                } else {
                    // Re-encode the decoded DTOs (drops unused fields) to keep the cache row small.
                    store.putCache(cacheKey, ProviderJson.encodeToString(eventList, list), now)
                    DataResult.Ok(list)
                }
            }
            is DataResult.Err -> r
        }
    }

    /** Fixture built from an Odds API event (free-tier fallback). Null when the event lacks names or kickoff. */
    fun toFixture(e: OddsEvent, competition: String, sport: String, now: Long): Fixture? {
        val id = e.id ?: return null
        val h = e.homeTeam ?: return null
        val a = e.awayTeam ?: return null
        val kickoff = parseIsoMillis(e.commenceTime) ?: return null
        return Fixture(
            id = "odds:$id",
            competition = competition,
            stage = null,
            home = Team(teamId(h), h, null),
            away = Team(teamId(a), a, null),
            kickoff = kickoff,
            status = if (kickoff <= now) FixtureStatus.LIVE else FixtureStatus.SCHEDULED,
            providerIds = mapOf("odds" to id, "oddsSport" to sport),
        )
    }

    fun teamId(name: String): String = "odds:" + TeamNames.normalise(name).replace(' ', '-')

    /**
     * Finds the event for [fixture]: exact event id when the fixture came from The Odds API, otherwise both
     * team names similar (normalised, aliases) and kickoff within 2 hours.
     * Returns the event and whether home/away are swapped relative to the fixture.
     */
    fun match(events: List<OddsEvent>, fixture: Fixture): Pair<OddsEvent, Boolean>? {
        val ownId = fixture.providerIds["odds"]
        if (ownId != null) {
            val e = events.firstOrNull { it.id == ownId }
            if (e != null) return e to false
        }
        var best: Triple<OddsEvent, Boolean, Double>? = null
        for (e in events) {
            val t = parseIsoMillis(e.commenceTime) ?: continue
            if (abs(t - fixture.kickoff) > 2 * HOUR_MS) continue
            val eh = e.homeTeam ?: continue
            val ea = e.awayTeam ?: continue
            val straightH = TeamNames.similarity(fixture.home.name, eh)
            val straightA = TeamNames.similarity(fixture.away.name, ea)
            val swapH = TeamNames.similarity(fixture.home.name, ea)
            val swapA = TeamNames.similarity(fixture.away.name, eh)
            if (straightH >= TeamNames.MATCH_THRESHOLD && straightA >= TeamNames.MATCH_THRESHOLD) {
                val score = straightH + straightA
                val current = best
                if (current == null || score > current.third) best = Triple(e, false, score)
            }
            if (swapH >= TeamNames.MATCH_THRESHOLD && swapA >= TeamNames.MATCH_THRESHOLD) {
                val score = swapH + swapA - 0.1   // prefer the straight orientation on ties
                val current = best
                if (current == null || score > current.third) best = Triple(e, true, score)
            }
        }
        val b = best ?: return null
        return b.first to b.second
    }

    /** h2h + totals from one event (only what is priced). Prefers Pinnacle / big EU books; fills gaps from others. */
    fun toMarketOdds(event: OddsEvent, fixtureId: String, swapped: Boolean, now: Long): MarketOdds? {
        val eh = event.homeTeam ?: return null
        val ea = event.awayTeam ?: return null
        val books = event.bookmakers.orEmpty().sortedBy { b ->
            PREFERRED_BOOKS.indexOf((b.key ?: "").lowercase()).let { if (it < 0) 99 else it }
        }
        var matchResult: Triple3? = null
        val totals = sortedMapOf<Double, OverUnder>()
        val used = linkedSetOf<String>()
        for (b in books) {
            val name = b.title ?: b.key ?: "bookmaker"
            for (m in b.markets.orEmpty()) {
                val outs = m.outcomes.orEmpty()
                when (m.key) {
                    "h2h" -> if (matchResult == null) {
                        val h = outs.firstOrNull { it.name == eh }?.price?.takeIf { it > 1.0 }
                        val a = outs.firstOrNull { it.name == ea }?.price?.takeIf { it > 1.0 }
                        val d = outs.firstOrNull { it.name.equals("Draw", ignoreCase = true) }?.price?.takeIf { it > 1.0 }
                        if (h != null && a != null && d != null) {
                            matchResult = if (swapped) Triple3(a, d, h) else Triple3(h, d, a)
                            used += name
                        }
                    }
                    "totals" -> {
                        val overs = outs.filter { it.name.equals("Over", ignoreCase = true) }
                        for (o in overs) {
                            val line = o.point ?: continue
                            val op = o.price?.takeIf { it > 1.0 } ?: continue
                            val u = outs.firstOrNull { it.name.equals("Under", ignoreCase = true) && it.point == line }
                                ?.price?.takeIf { it > 1.0 } ?: continue
                            if (!totals.containsKey(line)) {
                                totals[line] = OverUnder(op, u)
                                used += name
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
        if (matchResult == null && totals.isEmpty()) return null
        return MarketOdds(
            fixtureId = fixtureId,
            bookmaker = "The Odds API: " + used.take(3).joinToString(", ") + if (used.size > 3) " +${used.size - 3}" else "",
            fetchedAt = now,
            matchResult = matchResult,
            totals = totals.toMap(),
        )
    }

    // ------------------------------------------------------------------ extra markets (per event)

    /** Prices from the per-event endpoint; null fields = not offered by eu bookmakers. */
    class ExtraMarkets(val btts: OverUnder?, val doubleChance: Triple3?, val bookmakers: List<String>)

    /**
     * BTTS and double chance are "additional" markets: only on /v4/sports/{sport}/events/{eventId}/odds.
     * Cost = unique markets returned x regions (eu) => 0..2 credits. Cached 3 h. Only called while more than
     * [EXTRA_MIN_CREDITS] credits remain this month.
     */
    suspend fun extraMarkets(sport: String, event: OddsEvent, swapped: Boolean): DataResult<ExtraMarkets> {
        val eventId = event.id ?: return DataResult.Err("event without id")
        val eh = event.homeTeam ?: return DataResult.Err("event without teams")
        val ea = event.awayTeam ?: return DataResult.Err("event without teams")
        val now = System.currentTimeMillis()
        val cacheKey = "odds:extra:$eventId"
        var parsed: OddsEvent? = store.cached(cacheKey, 3 * HOUR_MS, now)?.let { c ->
            runCatching { ProviderJson.decodeFromString(OddsEvent.serializer(), c) }.getOrNull()
        }
        if (parsed == null) {
            val left = serverRemaining(now) ?: (MONTHLY_CREDITS - usedThisMonth(now))
            if (left <= EXTRA_MIN_CREDITS) {
                return DataResult.Err("BTTS/double-chance prices skipped to save The Odds API credits ($left left this month).")
            }
            val r = request(
                build = { b ->
                    b.addPathSegment("sports").addPathSegment(sport).addPathSegment("events").addPathSegment(eventId)
                        .addPathSegment("odds")
                        .addQueryParameter("regions", "eu")
                        .addEncodedQueryParameter("markets", "btts,double_chance")
                        .addQueryParameter("oddsFormat", "decimal")
                        .addQueryParameter("dateFormat", "iso")
                },
                cost = EXTRA_COST_MAX,
                what = "extra markets for event $eventId",
            )
            parsed = when (r) {
                is DataResult.Ok -> runCatching { ProviderJson.decodeFromString(OddsEvent.serializer(), r.value) }.getOrNull()
                    ?: return DataResult.Err("The Odds API returned unreadable event odds.")
                is DataResult.Err -> return r
            }
            store.putCache(cacheKey, ProviderJson.encodeToString(OddsEvent.serializer(), parsed), now)
        }
        val ev: OddsEvent = parsed ?: return DataResult.Err("The Odds API returned no event odds.")
        val books = ev.bookmakers.orEmpty().sortedBy { b ->
            PREFERRED_BOOKS.indexOf((b.key ?: "").lowercase()).let { if (it < 0) 99 else it }
        }
        var btts: OverUnder? = null
        var dc: Triple3? = null
        val used = linkedSetOf<String>()
        for (b in books) {
            val name = b.title ?: b.key ?: "bookmaker"
            for (m in b.markets.orEmpty()) {
                val outs = m.outcomes.orEmpty()
                when (m.key) {
                    "btts" -> if (btts == null) {
                        val y = outs.firstOrNull { it.name.equals("Yes", ignoreCase = true) }?.price?.takeIf { it > 1.0 }
                        val n = outs.firstOrNull { it.name.equals("No", ignoreCase = true) }?.price?.takeIf { it > 1.0 }
                        if (y != null && n != null) {
                            btts = OverUnder(y, n)
                            used += name
                        }
                    }
                    "double_chance" -> if (dc == null) {
                        var homeDraw: Double? = null
                        var homeAway: Double? = null
                        var drawAway: Double? = null
                        for (o in outs) {
                            val price = o.price?.takeIf { it > 1.0 } ?: continue
                            when (dcKind(o.name ?: continue, eh, ea)) {
                                "1X" -> homeDraw = price
                                "12" -> homeAway = price
                                "X2" -> drawAway = price
                                else -> Unit
                            }
                        }
                        val hd = homeDraw
                        val ha = homeAway
                        val da = drawAway
                        if (hd != null && ha != null && da != null) {
                            // Triple3 order is 1X, 12, X2 from the FIXTURE's perspective.
                            dc = if (swapped) Triple3(da, ha, hd) else Triple3(hd, ha, da)
                            used += name
                        }
                    }
                    else -> Unit
                }
            }
        }
        return DataResult.Ok(ExtraMarkets(btts, dc, used.toList()))
    }

    /**
     * Classifies a double-chance outcome name relative to the EVENT's teams. The docs do not state the outcome
     * format, so several spellings are accepted ("Home/Draw", "1X", "<Home> or Draw", "Draw or <Away>",
     * "<Home> or <Away>"); anything else is ignored (never guessed).
     */
    internal fun dcKind(raw: String, home: String, away: String): String? {
        val n = raw.trim().lowercase()
        when (n) {
            "1x", "home/draw", "home or draw", "draw/home" -> return "1X"
            "12", "home/away", "home or away", "away/home" -> return "12"
            "x2", "draw/away", "draw or away", "away/draw" -> return "X2"
        }
        val hasDraw = Regex("\\bdraw\\b").containsMatchIn(n)
        val hasHome = n.contains(home.lowercase())
        val hasAway = n.contains(away.lowercase())
        return when {
            hasDraw && hasHome && !hasAway -> "1X"
            hasDraw && hasAway && !hasHome -> "X2"
            !hasDraw && hasHome && hasAway -> "12"
            else -> null
        }
    }

    // ------------------------------------------------------------------ scores (settlement)

    /**
     * Score of one event (completed games of the last 3 days, live or upcoming). One /scores call per SPORT (no
     * eventIds filter, same 2 credits) serves every fixture of that sport: the whole list is cached 30 min and each
     * completed event 7 days, so settling a 28-match Nations League round costs 2 credits instead of 56.
     * Ok(null) = event not in the response (older than 3 days, postponed, or not started).
     */
    suspend fun scoreEvent(sport: String, eventId: String): DataResult<OddsScoreEvent?> {
        val now = System.currentTimeMillis()
        val cacheKey = "odds:score:$eventId"
        val longCached = store.cached(cacheKey, 7L * DAY_MS, now)
        if (longCached != null) {
            val e = runCatching { ProviderJson.decodeFromString(OddsScoreEvent.serializer(), longCached) }.getOrNull()
            if (e != null && e.completed == true) return DataResult.Ok(e)
        }
        val listKey = "odds:scores:$sport"
        val cachedList = store.cached(listKey, 30 * MINUTE_MS, now)?.let { c ->
            runCatching { ProviderJson.decodeFromString(scoreList, c) }.getOrNull()
        }
        val list: List<OddsScoreEvent> = cachedList ?: run {
            val r = request(
                build = { b ->
                    b.addPathSegment("sports").addPathSegment(sport).addPathSegment("scores")
                        .addQueryParameter("daysFrom", "3")
                        .addQueryParameter("dateFormat", "iso")
                },
                cost = SCORES_COST,
                what = "scores '$sport'",
            )
            when (r) {
                is DataResult.Ok -> {
                    val parsed = runCatching { ProviderJson.decodeFromString(scoreList, r.value) }.getOrNull()
                        ?: return DataResult.Err("The Odds API returned unreadable scores.")
                    store.putCache(listKey, ProviderJson.encodeToString(scoreList, parsed), now)
                    for (ev in parsed) {
                        val id = ev.id ?: continue
                        if (ev.completed == true) store.putCache("odds:score:$id", ProviderJson.encodeToString(OddsScoreEvent.serializer(), ev), now)
                    }
                    parsed
                }
                is DataResult.Err -> return r
            }
        }
        return DataResult.Ok(list.firstOrNull { it.id == eventId })
    }

    companion object {
        const val KEY_NAME = "oddsApi"
        const val MONTHLY_CREDITS = 500L
        const val COST_PER_CALL = 2L   // odds: markets (h2h, totals) x regions (eu)
        const val ODDS_COST = COST_PER_CALL
        const val SCORES_COST = 2L     // scores with daysFrom = 2 credits (1 without daysFrom)
        const val EXTRA_COST_MAX = 2L  // per-event btts + double_chance: unique markets returned x 1 region
        const val EXTRA_MIN_CREDITS = 200L
        private const val BASE_URL = "https://api.the-odds-api.com/v4/"
        private val PREFERRED_BOOKS = listOf("pinnacle", "bet365", "unibet_eu", "unibet", "betfair_ex_eu", "williamhill", "marathonbet", "onexbet")
        private const val RETRY_429_MS = 2_500L
        /** Start of the message used for an exhausted monthly quota (callers/diagnostics may test for it). */
        const val QUOTA_PREFIX = "The Odds API monthly credits"
        /** How long the event-id -> sport-key memory is kept (scores are only fetchable up to 3 days after kickoff). */
        private const val SPORT_MEMORY_MS = 30L * DAY_MS
    }

    // ------------------------------------------------------------------ event -> sport memory (settlement)

    /**
     * Remembers which sport key an event id belongs to. Settlement only knows the fixture id ("odds:<eventId>"), the
     * match label and the kickoff (SettlementWorker builds a stub Fixture with competition = ""), so without this the
     * /scores call has no sport key and odds-only fixtures (Nations League, UEL, UECL on free keys) never settle.
     */
    suspend fun rememberSport(eventId: String, sport: String) {
        val now = System.currentTimeMillis()
        val key = "odds:sportof:$eventId"
        if (store.cached(key, SPORT_MEMORY_MS, now) == sport) return
        store.putCache(key, sport, now)
    }

    suspend fun sportOf(eventId: String): String? =
        store.cached("odds:sportof:$eventId", SPORT_MEMORY_MS, System.currentTimeMillis())?.takeIf { it.startsWith("soccer_") }
}

/**
 * Maps an Odds API error response to a readable [DataResult.Err]. Only key problems (INVALID_KEY, MISSING_KEY,
 * DEACTIVATED_KEY, or a 401 without a known code) set missingKey; quota exhaustion (OUT_OF_USAGE_CREDITS, sent as
 * HTTP 401) does not, so the user is not told to re-enter a key that is fine.
 */
internal fun oddsApiError(code: Int, body: String, what: String): DataResult.Err {
    val parsed = runCatching { ProviderJson.decodeFromString(OddsError.serializer(), body) }.getOrNull()
    val ec = parsed?.errorCode?.trim()?.uppercase()
    val msg = parsed?.message?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
    val detail = if (msg != null) " ($msg)" else ""
    val quotaText = msg != null && msg.contains("quota", ignoreCase = true)
    return when {
        ec == "OUT_OF_USAGE_CREDITS" || (code == 401 && ec == null && quotaText) ->
            DataResult.Err("${OddsApiClient.QUOTA_PREFIX} are used up for this month (provider says: ${msg ?: "out of usage credits"}). " +
                "Odds and free-fallback fixtures return when the quota resets on the 1st, or with a paid plan.")
        ec == "INVALID_KEY" || ec == "MISSING_KEY" || ec == "DEACTIVATED_KEY" ->
            DataResult.Err("The Odds API rejected the key ($ec)$detail. Check it in Settings.", missingKey = OddsApiClient.KEY_NAME)
        ec == "EXCEEDED_FREQ_LIMIT" || code == 429 ->
            DataResult.Err("The Odds API is rate-limiting requests (HTTP 429) for $what — try again in a minute.")
        ec == "UNKNOWN_SPORT" || ec == "INVALID_SPORT" ->
            DataResult.Err("The Odds API does not know the sport key for $what ($ec).")
        ec == "EVENT_NOT_FOUND" || ec == "INVALID_EVENT_ID" ->
            DataResult.Err("The Odds API no longer lists this event ($ec) for $what.")
        code == 401 -> DataResult.Err("The Odds API rejected the key (HTTP 401)$detail.", missingKey = OddsApiClient.KEY_NAME)
        code == 404 -> DataResult.Err("The Odds API: unknown sport/endpoint for $what (HTTP 404)$detail.")
        code == 422 -> DataResult.Err("The Odds API: request rejected for $what (HTTP 422${if (ec != null) ", $ec" else ""})$detail.")
        else -> DataResult.Err("The Odds API HTTP $code for $what${if (ec != null) " ($ec)" else ""}$detail.")
    }
}
