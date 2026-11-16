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

class SupabaseException(val code: Int, message: String) : IOException(message)

data class Profile(val displayName: String, val avatarId: Int)

data class SharedForecast(
    val fixtureId: Long,
    val basis: String?,
    val home: Double?, val draw: Double?, val away: Double?,
    val over25: Double?, val bttsYes: Double?,
)

data class FixtureWithForecast(
    val id: Long,
    val kickoffAt: String,
    val competition: String,
    val homeName: String,
    val awayName: String,
    val forecast: SharedForecast?,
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
        return SharedForecast(
            fixtureId = o["fixture_id"]!!.jsonPrimitive.content.toLong(),
            basis = o["basis"]?.jsonPrimitive?.contentOrNull,
            home = num(mr?.get("1")), draw = num(mr?.get("X")), away = num(mr?.get("2")),
            over25 = num(tg?.get("over")), bttsYes = num(bt?.get("yes")),
        )
    }

    fun fixtureIds(fixturesBody: String): List<Long> =
        json.parseToJsonElement(fixturesBody).jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content.toLong() }

    fun parseFixtures(fixturesBody: String, forecastsBody: String): List<FixtureWithForecast> {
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

    private suspend fun execute(req: Request): Pair<Int, String> = withContext(Dispatchers.IO) {
        client.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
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
        if (code !in 200..299) throw SupabaseException(code, "Server said $code: ${text.take(200)}")
        return text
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

    /** A1: records age and terms on the server. Best effort: the function may not be deployed yet. */
    suspend fun acceptTerms(): Boolean = try {
        val body = buildJsonObject { put("age_confirmed", true); put("terms_version", V2Config.TERMS_VERSION) }.toString()
        authed { token ->
            Request.Builder().url(base("/functions/v1/accept_terms"))
                .header("apikey", V2Config.SUPABASE_PUBLISHABLE_KEY).header("Authorization", "Bearer $token")
                .post(body.toRequestBody(jsonType)).build()
        }
        true
    } catch (e: SupabaseException) { false }

    /** Upcoming fixtures plus the current shared ('blend') forecast, both read under row-level security. */
    suspend fun upcomingFixtures(limit: Int = 30): List<FixtureWithForecast> {
        val fUrl = base("/rest/v1/fixtures").newBuilder()
            .addQueryParameter("select", "id,kickoff_at,status,competition:competitions(name),home:teams!home_team_id(name),away:teams!away_team_id(name)")
            .addQueryParameter("kickoff_at", "gte.${Instant.now()}")
            .addQueryParameter("order", "kickoff_at.asc")
            .addQueryParameter("limit", limit.toString()).build()
        val fixtures = authed { get(fUrl, it) }
        val ids = SupabaseParsers.fixtureIds(fixtures)
        if (ids.isEmpty()) return emptyList()
        val cUrl = base("/rest/v1/current_forecasts").newBuilder()
            .addQueryParameter("select", "fixture_id,basis,market_probabilities")
            .addQueryParameter("kind", "eq.blend")
            .addQueryParameter("fixture_id", "in.(${ids.joinToString(",")})").build()
        val forecasts = authed { get(cUrl, it) }
        return SupabaseParsers.parseFixtures(fixtures, forecasts)
    }
}
