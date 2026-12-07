package com.rk.betanalyst.v2

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

data class RawResponse(val code: Int, val body: String)

class SupabaseException(val code: Int, message: String) : IOException(message)

data class Profile(val displayName: String, val avatarId: Int)

data class SharedForecast(
    val fixtureId: Long,
    val basis: String?,
    val home: Double?, val draw: Double?, val away: Double?,
    val over25: Double?, val bttsYes: Double?,
    val dc1X: Double? = null, val dcX2: Double? = null, val dc12: Double? = null,
    val under25: Double? = null,
)

data class FixtureWithForecast(
    val id: Long,
    val kickoffAt: String,
    val competition: String,
    val homeName: String,
    val awayName: String,
    val forecast: SharedForecast?,
    // v2 "My model": what the on-device model needs to map this fixture. Defaults keep older callers valid.
    val competitionInfo: ServerCompetition? = null,
    val stage: String? = null,
    val odds: ServerOdds? = null,
    val homeImage: String? = null,
    val awayImage: String? = null,
    /** `fixtures.round` (backend request docs/v2/backend/ROUND_REQUEST.md); null while that column does not exist or has no value. */
    val round: String? = null,
)

/** Pure parsers, unit-tested without Android. */
object SupabaseParsers {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseSession(body: String): SessionStore.Session {
        val o = json.parseToJsonElement(body).jsonObject
        val user = o["user"]?.jsonObject
        return SessionStore.Session(
            accessToken = o["access_token"]!!.jsonPrimitive.content,
            refreshToken = o["refresh_token"]!!.jsonPrimitive.content,
            userId = user?.get("id")?.jsonPrimitive?.contentOrNull ?: error("no user id"),
            email = user?.get("email")?.jsonPrimitive?.contentOrNull,
        )
    }

    fun parseProfile(body: String): Profile? {
        val arr = json.parseToJsonElement(body).jsonArray
        val o = arr.firstOrNull()?.jsonObject ?: return null
        return Profile(o["display_name"]!!.jsonPrimitive.content, o["avatar_id"]?.jsonPrimitive?.doubleOrNull?.toInt() ?: 1)
    }

    fun parseForecast(o: JsonObject): SharedForecast {
        val mp = o["market_probabilities"] as? JsonObject
        fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull
        val mr = mp?.get("match_result") as? JsonObject
        val tg = (mp?.get("total_goals") as? JsonObject)?.get("2.5") as? JsonObject
        val bt = mp?.get("btts") as? JsonObject
        val dcm = mp?.get("double_chance") as? JsonObject
        return SharedForecast(
            fixtureId = o["fixture_id"]!!.jsonPrimitive.content.toLong(),
            basis = o["basis"]?.jsonPrimitive?.contentOrNull,
            home = num(mr?.get("1")), draw = num(mr?.get("X")), away = num(mr?.get("2")),
            over25 = num(tg?.get("over")), bttsYes = num(bt?.get("yes")),
            dc1X = num(dcm?.get("1X")), dcX2 = num(dcm?.get("X2")), dc12 = num(dcm?.get("12")),
            under25 = num(tg?.get("under")),
        )
    }

    fun fixtureIds(fixturesBody: String): List<Long> =
        json.parseToJsonElement(fixturesBody).jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content.toLong() }

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.contentOrNull

    fun parseCompetition(e: JsonElement?): ServerCompetition? {
        val o = e as? JsonObject ?: return null
        return ServerCompetition(
            name = str(o["name"]) ?: "",
            footballDataCode = str(o["football_data_code"]),
            oddsSportKey = str(o["odds_api_sport_key"]),
            pilotStatus = str(o["pilot_status"]),
            displayOrder = (o["display_order"] as? JsonPrimitive)?.doubleOrNull?.toInt(),
        )
    }

    /** `odds_snapshots.prices` of the derived 'market' row: odds, same shape as any bookmaker row. */
    fun parseOddsPrices(prices: JsonElement?, fetchedAt: String?, lastSeenAt: String?): ServerOdds? {
        val p = prices as? JsonObject ?: return null
        fun num(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull
        val mr = p["match_result"] as? JsonObject
        val tg = (p["total_goals"] as? JsonObject)?.get("2.5") as? JsonObject
        val bt = p["btts"] as? JsonObject
        val dc = p["double_chance"] as? JsonObject
        return ServerOdds(
            home = num(mr?.get("1")), draw = num(mr?.get("X")), away = num(mr?.get("2")),
            over25 = num(tg?.get("over")), under25 = num(tg?.get("under")),
            fetchedAt = fetchedAt, lastSeenAt = lastSeenAt,
            bttsYes = num(bt?.get("yes")), bttsNo = num(bt?.get("no")),
            dc1X = num(dc?.get("1X")), dcX2 = num(dc?.get("X2")), dc12 = num(dc?.get("12")),
        )
    }

    /**
     * Rows of `odds_snapshots` (bookmaker = market), newest first. Keeps one per fixture: the newest, or when
     * [kickoffByFixture] is given the newest fetched at or before that fixture's kickoff (the pre-match price).
     */
    fun parseMarketOdds(body: String, kickoffByFixture: Map<Long, String>? = null): Map<Long, ServerOdds> {
        val out = LinkedHashMap<Long, ServerOdds>()
        for (e in json.parseToJsonElement(body).jsonArray) {
            val o = e.jsonObject
            val fid = o["fixture_id"]?.jsonPrimitive?.content?.toLongOrNull() ?: continue
            if (out.containsKey(fid)) continue
            val fetched = str(o["fetched_at"])
            val ko = kickoffByFixture?.get(fid)
            if (ko != null && fetched != null) {
                val ok = try { java.time.OffsetDateTime.parse(fetched).toInstant() <= java.time.OffsetDateTime.parse(ko).toInstant() }
                         catch (ex: Exception) { false }
                if (!ok) continue
            }
            parseOddsPrices(o["prices"], fetched, str(o["last_seen_at"]))?.let { out[fid] = it }
        }
        return out
    }

    /** Finished fixtures with a score. Rows without both goals are dropped. */
    fun parseSettled(body: String): List<SettledFixture> =
        json.parseToJsonElement(body).jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val hg = (o["home_goals"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return@mapNotNull null
            val ag = (o["away_goals"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return@mapNotNull null
            SettledFixture(
                id = o["id"]!!.jsonPrimitive.content.toLong(),
                kickoffAt = o["kickoff_at"]!!.jsonPrimitive.content,
                competition = parseCompetition(o["competition"]),
                homeName = ((o["home"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull) ?: return@mapNotNull null,
                awayName = ((o["away"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull) ?: return@mapNotNull null,
                homeGoals = hg, awayGoals = ag,
                stage = str(o["stage"]), scoreBasis = str(o["score_basis"]),
            )
        }

    /** teams.image_url (M6): only an http(s) address is used; anything else means "show initials". */
    fun imageUrl(team: JsonElement?): String? =
        BadgeUrls.accept(((team as? JsonObject)?.get("image_url") as? JsonPrimitive)?.contentOrNull)

    fun parseFixtures(fixturesBody: String, forecastsBody: String, odds: Map<Long, ServerOdds> = emptyMap()): List<FixtureWithForecast> {
        val forecasts = json.parseToJsonElement(forecastsBody).jsonArray
            .map { parseForecast(it.jsonObject) }.associateBy { it.fixtureId }
        return json.parseToJsonElement(fixturesBody).jsonArray.map { e ->
            val o = e.jsonObject
            val id = o["id"]!!.jsonPrimitive.content.toLong()
            FixtureWithForecast(
                id = id,
                kickoffAt = o["kickoff_at"]!!.jsonPrimitive.content,
                competition = (o["competition"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: "",
                homeName = (o["home"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: "Home",
                awayName = (o["away"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: "Away",
                forecast = forecasts[id],
                competitionInfo = parseCompetition(o["competition"]),
                stage = str(o["stage"]),
                odds = odds[id],
                homeImage = imageUrl(o["home"]),
                awayImage = imageUrl(o["away"]),
                round = str(o["round"]),
            )
        }
    }
}

/** Plain OkHttp client for Supabase Auth and the REST data API. No Supabase library is used. */
class SupabaseApi(private val store: SessionStore) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()

    private fun base(path: String) = (V2Config.SUPABASE_URL + path).toHttpUrl()

    /** Edge Functions can run a Claude call with web search: allow much longer than the REST client. */
    private val slowClient = client.newBuilder().readTimeout(150, TimeUnit.SECONDS).callTimeout(170, TimeUnit.SECONDS).build()

    private suspend fun execute(req: Request, http: OkHttpClient = client): Pair<Int, String> = withContext(Dispatchers.IO) {
        http.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
    }

    /** Exchange a Google ID token for a Supabase session (ID token flow). */
    suspend fun signInWithGoogle(idToken: String, rawNonce: String): SessionStore.Session {
        val body = buildJsonObject {
            put("provider", "google")
            put("id_token", idToken)
            put("nonce", rawNonce)
        }.toString()
        val url = base("/auth/v1/token").newBuilder().addQueryParameter("grant_type", "id_token").build()
        val req = Request.Builder().url(url).header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY)
            .post(body.toRequestBody(jsonType)).build()
        val (code, text) = execute(req)
        if (code !in 200..299) throw SupabaseException(code, "Sign-in refused ($code): ${text.take(200)}")
        return SupabaseParsers.parseSession(text).also { store.save(it) }
    }

    private suspend fun refresh(): SessionStore.Session? {
        val cur = store.load() ?: return null
        val body = buildJsonObject { put("refresh_token", cur.refreshToken) }.toString()
        val url = base("/auth/v1/token").newBuilder().addQueryParameter("grant_type", "refresh_token").build()
        val req = Request.Builder().url(url).header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY)
            .post(body.toRequestBody(jsonType)).build()
        val (code, text) = execute(req)
        if (code !in 200..299) { store.clear(); return null }
        return SupabaseParsers.parseSession(text).also { store.save(it) }
    }

    /** Authenticated request builder run once; on 401 the token is refreshed and the call retried once. */
    private suspend fun authed(build: (token: String) -> Request): String {
        var s = store.load() ?: throw SupabaseException(401, "Not signed in")
        var (code, text) = execute(build(s.accessToken))
        if (code == 401) {
            s = refresh() ?: throw SupabaseException(401, "Session expired, sign in again")
            val r = execute(build(s.accessToken)); code = r.first; text = r.second
        }
        if (code !in 200..299) {
            if (TermsLogic.isTermsRequired(code, text)) TermsGate.markNeeded()
            throw SupabaseException(code, "Server said $code: ${text.take(200)}")
        }
        return text
    }

    /** Like [authed] but returns non-2xx answers instead of throwing: the bet functions put their error code in the body. */
    private suspend fun authedRaw(build: (token: String) -> Request): RawResponse {
        var s = store.load() ?: throw SupabaseException(401, "Not signed in")
        var r = execute(build(s.accessToken))
        if (r.first == 401) {
            s = refresh() ?: throw SupabaseException(401, "Session expired, sign in again")
            r = execute(build(s.accessToken))
        }
        // Every call path that goes through here (database functions, profile update) opens the terms screen on TERMS_REQUIRED.
        if (TermsLogic.isTermsRequired(r.first, r.second)) TermsGate.markNeeded()
        return RawResponse(r.first, r.second)
    }

    /** The signed-in user's id, or null when signed out. */
    fun currentUserId(): String? = store.load()?.userId

    /**
     * Calls a Supabase Edge Function with the user's session (no service key anywhere). [extraHeaders] carries the
     * Play Integrity token; it is bound to the user and the body, not to the access token, so it survives a refresh.
     */
    suspend fun invokeFunction(name: String, jsonBody: String, extraHeaders: Map<String, String> = emptyMap()): RawResponse {
        val build = { token: String ->
            val b = Request.Builder().url(base("/functions/v1/$name"))
                .header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY).header("Authorization", "Bearer $token")
            extraHeaders.forEach { (k, v) -> b.header(k, v) }
            b.post(jsonBody.toRequestBody(jsonType)).build()
        }
        var s = store.load() ?: throw SupabaseException(401, "Not signed in")
        var r = execute(build(s.accessToken), slowClient)
        if (r.first == 401) {
            s = refresh() ?: throw SupabaseException(401, "Session expired, sign in again")
            r = execute(build(s.accessToken), slowClient)
        }
        return RawResponse(r.first, r.second)
    }

    /** Calls a database function over PostgREST with the user's own session token (no service key anywhere). */
    suspend fun rpc(name: String, jsonBody: String): RawResponse {
        // Any function can answer TERMS_REQUIRED once the server enforces the terms; authedRaw opens the terms screen for that.
        return authedRaw { token ->
            Request.Builder().url(base("/rest/v1/rpc/$name"))
                .header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY).header("Authorization", "Bearer $token")
                .post(jsonBody.toRequestBody(jsonType)).build()
        }
    }

    /** Updates the caller's own profiles row (display_name, avatar_id: the only columns granted). Returns the raw answer; the row is echoed back. */
    suspend fun patchProfile(userId: String, jsonBody: String): RawResponse {
        val url = base("/rest/v1/profiles").newBuilder().addQueryParameter("id", "eq.$userId").build()
        return authedRaw { token ->
            Request.Builder().url(url)
                .header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY).header("Authorization", "Bearer $token")
                .header("Prefer", "return=representation")
                .patch(jsonBody.toRequestBody(jsonType)).build()
        }
    }

    /** A table read under row-level security. [params] are PostgREST query parameters. */
    suspend fun read(table: String, params: List<Pair<String, String>>): String {
        val b = base("/rest/v1/$table").newBuilder()
        params.forEach { b.addQueryParameter(it.first, it.second) }
        val url = b.build()
        return authed { get(url, it) }
    }

    private fun get(url: okhttp3.HttpUrl, token: String) = Request.Builder().url(url)
        .header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY).header("Authorization", "Bearer $token").get().build()

    /** Reads the caller's profile row (created by the database when the account was created). */
    suspend fun myProfile(userId: String): Profile? {
        val url = base("/rest/v1/profiles").newBuilder()
            .addQueryParameter("select", "display_name,avatar_id")
            .addQueryParameter("id", "eq.$userId").build()
        return SupabaseParsers.parseProfile(authed { get(url, it) })
    }

    /** The fixtures and whether the odds read failed (so the app can say "could not load" instead of "no quote yet"). */
    data class Upcoming(val fixtures: List<FixtureWithForecast>, val oddsError: String?)

    /** Upcoming fixtures plus the current shared ('blend') forecast, both read under row-level security. */
    suspend fun upcomingFixtures(limit: Int = 150): List<FixtureWithForecast> = upcoming(limit).fixtures

    /** Same as [upcomingFixtures], and reports an odds read that failed (it used to be swallowed, which looked like "no odds"). */
    suspend fun upcoming(limit: Int = 150): Upcoming {
        fun fUrl(select: String) = base("/rest/v1/fixtures").newBuilder()
            .addQueryParameter("select", select)
            .addQueryParameter("kickoff_at", "gte.${Instant.now()}")
            .addQueryParameter("order", "kickoff_at.asc")
            .addQueryParameter("limit", limit.toString()).build()
        // Two optional columns: competitions.display_order (migration 0006) and fixtures.round (docs/v2/backend/ROUND_REQUEST.md).
        // A column that does not exist makes PostgREST answer 400; then the select is repeated without it (and remembered).
        val fixtures = OptionalColumns.fetch { withOrder, withRound -> authed { get(fUrl(fixtureSelect(withOrder, withRound)), it) } }
        val ids = SupabaseParsers.fixtureIds(fixtures)
        if (ids.isEmpty()) return Upcoming(emptyList(), null)
        val cUrl = base("/rest/v1/current_forecasts").newBuilder()
            .addQueryParameter("select", "fixture_id,basis,market_probabilities")
            .addQueryParameter("kind", "eq.blend")
            .addQueryParameter("fixture_id", "in.(${ids.joinToString(",")})").build()
        val forecasts = authed { get(cUrl, it) }
        var oddsError: String? = null
        val odds = try { marketOdds(ids, null) } catch (e: Exception) { oddsError = e.message ?: "odds read failed"; emptyMap() }
        return Upcoming(SupabaseParsers.parseFixtures(fixtures, forecasts, odds), oddsError)
    }

    /** The derived 'market' odds rows (read only), in batches. [kickoffs] picks the pre-match row for finished fixtures. */
    suspend fun marketOdds(ids: List<Long>, kickoffs: Map<Long, String>?): Map<Long, ServerOdds> {
        val out = LinkedHashMap<Long, ServerOdds>()
        for (batch in ids.chunked(80)) {
            val url = base("/rest/v1/odds_snapshots").newBuilder()
                .addQueryParameter("select", "fixture_id,prices,fetched_at,last_seen_at")
                .addQueryParameter("bookmaker", "eq.market")
                .addQueryParameter("fixture_id", "in.(${batch.joinToString(",")})")
                .addQueryParameter("order", "fetched_at.desc").build()
            out.putAll(SupabaseParsers.parseMarketOdds(authed { get(url, it) }, kickoffs))
        }
        return out
    }

    /** Finished fixtures (90-minute score) kicked off after [afterIso], oldest first. Read only, for the on-phone model. */
    suspend fun finishedFixtures(afterIso: String, limit: Int): List<SettledFixture> {
        val url = base("/rest/v1/fixtures").newBuilder()
            .addQueryParameter("select", SETTLED_SELECT)
            .addQueryParameter("status", "eq.finished")
            .addQueryParameter("home_goals", "not.is.null")
            .addQueryParameter("away_goals", "not.is.null")
            .addQueryParameter("kickoff_at", "gt.$afterIso")
            .addQueryParameter("order", "kickoff_at.asc")
            .addQueryParameter("limit", limit.toString()).build()
        return SupabaseParsers.parseSettled(authed { get(url, it) })
    }

    companion object {
        private const val COMP = "competition:competitions(name,football_data_code,odds_api_sport_key,pilot_status)"
        private const val TEAMS = "home:teams!home_team_id(name,image_url),away:teams!away_team_id(name,image_url)"
        private const val COMP_ORDERED = "competition:competitions(name,football_data_code,odds_api_sport_key,pilot_status,display_order)"
        const val FIXTURE_SELECT = "id,kickoff_at,status,stage,$COMP,$TEAMS"
        const val FIXTURE_SELECT_ORDERED = "id,kickoff_at,status,stage,$COMP_ORDERED,$TEAMS"

        /** The fixtures select with the optional columns the server is known (or not yet known) to lack left out. */
        fun fixtureSelect(withOrder: Boolean, withRound: Boolean): String =
            "id,kickoff_at,status,stage" + (if (withRound) ",round" else "") + "," + (if (withOrder) COMP_ORDERED else COMP) + ",$TEAMS"
        const val SETTLED_SELECT = "id,kickoff_at,stage,home_goals,away_goals,score_basis,$COMP,$TEAMS"
    }
}

/**
 * Reads the fixtures with the optional columns `competitions.display_order` and `fixtures.round`, dropping whichever the server
 * answers 400 for. Remembered per process, so the failed attempt happens at most once. [read] gets (withOrder, withRound).
 * Order of attempts: both; without round; without display_order (round only); neither. Any other error is rethrown.
 */
object OptionalColumns {
    @Volatile var orderMissing = false
    @Volatile var roundMissing = false

    /** True once a read has shown that the server stores `fixtures.round` (so the app runs in column mode, not the fallback). */
    @Volatile var roundSeen = false

    fun reset() { orderMissing = false; roundMissing = false; roundSeen = false }

    suspend fun fetch(read: suspend (withOrder: Boolean, withRound: Boolean) -> String): String {
        val attempts = ArrayList<Pair<Boolean, Boolean>>()
        for (o in listOf(true, false)) for (r in listOf(true, false)) {
            if ((o && orderMissing) || (r && roundMissing)) continue
            attempts.add(o to r)
        }
        // Prefer keeping display_order over round (both: order only: round only: neither).
        attempts.sortWith(compareBy({ !(it.first && it.second) }, { !(it.first) }, { !(it.second) }))
        var last: SupabaseException? = null
        for ((o, r) in attempts) {
            try {
                val body = read(o, r)
                if (!r) roundMissing = true else roundSeen = true
                if (!o) orderMissing = true
                return body
            } catch (e: SupabaseException) {
                if (e.code != 400) throw e
                last = e
            }
        }
        throw last ?: SupabaseException(400, "fixtures could not be read")
    }
}
