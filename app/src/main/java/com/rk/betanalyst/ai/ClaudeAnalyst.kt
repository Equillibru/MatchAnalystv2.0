package com.rk.betanalyst.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.rk.betanalyst.core.AiAnalyst
import com.rk.betanalyst.core.Builder
import com.rk.betanalyst.core.MatchAnalysis
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.NewsInsight
import com.rk.betanalyst.core.Selection
import com.rk.betanalyst.core.SettingsStore
import com.rk.betanalyst.core.SuggestionSet
import com.rk.betanalyst.core.TeamNewsUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Claude Messages API reviewer (POST https://api.anthropic.com/v1/messages).
 *
 * Request:  {"model": "...", "max_tokens": 1500, "system": "...",
 *            "messages": [{"role": "user", "content": "..."}]}
 * Response: {"type":"message", "content":[{"type":"text","text":"..."}, ...], "stop_reason": "...", "usage": {...}}
 * Error:    {"type":"error", "error":{"type":"...","message":"..."}, "request_id":"..."}
 *
 * Returns null when there is no key or on any error (errors are logged, never thrown).
 */
class ClaudeAnalyst(
    private val settings: SettingsStore,
    context: Context? = null,
) : AiAnalyst {

    /** Research budget/limits and the monthly spend estimate (in-memory only when no context was given). */
    val aiSettings: AiSettings = AiSettings(context)

    private val cachePrefs: SharedPreferences? = try {
        context?.applicationContext?.getSharedPreferences(RESEARCH_CACHE_PREFS, Context.MODE_PRIVATE)
    } catch (t: Throwable) {
        null
    }
    private val researchCache = ConcurrentHashMap<String, NewsInsight>()

    /** Why the last research() returned null, or null after a success / cache hit. */
    @Volatile
    var lastResearchError: String? = null
        private set

    /** Estimated USD of the last research() call (0.0 for a cache hit). */
    @Volatile
    var lastResearchCostUsd: Double = 0.0
        private set

    /** True when the last research() answer came from the 6 h cache. */
    @Volatile
    var lastResearchCached: Boolean = false
        private set

    fun hasKey(): Boolean = !settings.keys().anthropic.isNullOrBlank()


    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** Why the last review() returned null (no key, HTTP error, refusal...), or null after a success. For notes/diagnostics. */
    @Volatile
    var lastError: String? = null
        private set

    override suspend fun review(
        set: SuggestionSet,
        analyses: List<MatchAnalysis>,
        lessons: List<String>,
        instruction: String,
    ): String? {
        val key = settings.keys().anthropic?.trim()
        if (key.isNullOrEmpty()) {
            lastError = "no Anthropic key in Settings"
            return null
        }
        return try {
            val input = buildInput(set, analyses, lessons, instruction)
            val userText = "Review this engine output for my virtual tournament. " +
                "Use only the numbers in this JSON.\n\n" + input.toString()
            val r = call(key, SYSTEM_PROMPT, userText, MAX_TOKENS)
            if (r.text == null) {
                lastError = r.error ?: "empty answer"
                Log.e(TAG, "Claude review failed: $lastError")
                null
            } else {
                lastError = null
                r.text
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(TAG, "Claude review failed: ${t.message}", t)
            null
        }
    }

    /**
     * Cheapest possible check (max_tokens = 1, a one-word prompt; well under $0.001): verifies key, credit and model name.
     * Returns a readable line starting with "OK:" or "FAIL:".
     */
    suspend fun ping(): String {
        val key = settings.keys().anthropic?.trim()
        if (key.isNullOrEmpty()) return "FAIL: Anthropic (Claude): no key set — AI reviews are off (optional)."
        val model = settings.claudeModel.trim().ifEmpty { DEFAULT_MODEL }
        return try {
            val r = call(key, "Reply with OK.", "ping", 1)
            if (r.code in 200..299) "OK: Anthropic (Claude): key accepted, model \"$model\" answered."
            else "FAIL: Anthropic (Claude) model \"$model\": ${r.error ?: "HTTP ${r.code}"}"
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            "FAIL: Anthropic (Claude): network error ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** Not implemented in v1: the app has no licensed news-text source to give Claude, and Claude must not invent news. */
    override suspend fun enrichNews(input: MatchInput): TeamNewsUpdate? = null

    // ---------------------------------------------------------------- web research

    /**
     * Researches ONE fixture with Anthropic's server-side web search tool and returns a validated NewsInsight.
     * [instruction] is the user's instruction plus a "CANDIDATES: MARKET|pick ;; ..." line
     * (see ResearchParser.researchInstruction); adjustments outside that list are dropped.
     * Null when disabled, no key, over budget, nothing usable found, or on any error (reason in [lastResearchError]).
     * Results are cached per fixture for 6 h (memory + SharedPreferences).
     */
    override suspend fun research(input: MatchInput, instruction: String): NewsInsight? {
        lastResearchCostUsd = 0.0
        lastResearchCached = false
        val fx = input.fixture
        val now = System.currentTimeMillis()
        val cached = cachedInsight(fx.id, now)
        if (cached != null) {
            lastResearchError = null
            lastResearchCached = true
            return cached
        }
        val key = settings.keys().anthropic?.trim()
        if (key.isNullOrEmpty()) {
            lastResearchError = "no Anthropic key in Settings"
            return null
        }
        if (!aiSettings.researchEnabled) {
            lastResearchError = "AI research is switched off in the AI settings"
            return null
        }
        if (aiSettings.overBudget(now)) {
            lastResearchError = "monthly AI budget reached (" + aiSettings.spendLine(now) + ")"
            return null
        }
        return try {
            val (userInstruction, candidates) = ResearchParser.splitInstruction(instruction)
            val prompt = researchPrompt(input, userInstruction, candidates, now)
            val res = runWithSearch(key, RESEARCH_SYSTEM, prompt, aiSettings.maxSearchesPerFixture, RESEARCH_MAX_TOKENS)
            lastResearchCostUsd = res.costUsd
            if (res.error != null) {
                lastResearchError = res.error
                Log.e(TAG, "research ${fx.id} failed: ${res.error}")
                return null
            }
            val obj = ResearchParser.extractJsonObject(res.lastText) ?: ResearchParser.extractJsonObject(res.allText)
            if (obj == null) {
                lastResearchError = "Claude's answer contained no valid JSON"
                Log.e(TAG, "research ${fx.id}: no JSON in answer: ${res.allText.take(300)}")
                return null
            }
            val dropped = ArrayList<String>()
            val insight = ResearchParser.toInsight(obj, fx, candidates, res.citationUrls, res.retrievedUrls, now, dropped)
            if (dropped.isNotEmpty()) Log.i(TAG, "research ${fx.id}: dropped ${dropped.joinToString("; ")}")
            if (insight == null) {
                lastResearchError = "no usable news found"
                return null
            }
            putCache(insight)
            lastResearchError = null
            insight
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            lastResearchError = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(TAG, "research failed", t)
            null
        }
    }

    /**
     * Diagnostics: one tiny request with web search max_uses = 1 (about one search, $0.01, plus a few thousand
     * input tokens). Returns a line starting with "OK:", "FAIL:" or "INFO:".
     */
    suspend fun researchPing(): String {
        val key = settings.keys().anthropic?.trim()
        if (key.isNullOrEmpty()) return "INFO: AI web research: no Anthropic key set (optional)."
        if (!aiSettings.researchEnabled) return "INFO: AI web research is switched off in the AI settings."
        return try {
            val res = runWithSearch(
                key,
                "You test whether web search works. Search once, then reply with the word OK and one URL you found.",
                "Search the web for: UEFA Nations League fixtures",
                1,
                120,
            )
            when {
                res.error != null -> "FAIL: AI web research: ${res.error}"
                res.searches < 1 && res.retrievedUrls.isEmpty() ->
                    "FAIL: AI web research: Claude answered but did not search (web search may be disabled for your organisation in the Anthropic Console)."
                else -> "OK: AI web research works (${res.searches} search, ${res.retrievedUrls.size} results, cost about ${AiSettings.usd(res.costUsd)})."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            "FAIL: AI web research: ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    private fun researchPrompt(input: MatchInput, userInstruction: String, candidates: List<String>, now: Long): String {
        val f = input.fixture
        val sb = StringBuilder()
        sb.append("Fixture: ").append(f.home.name).append(" (home) v ").append(f.away.name).append(" (away)\n")
        sb.append("Competition: ").append(f.competition)
        if (!f.stage.isNullOrBlank()) sb.append(", stage: ").append(f.stage)
        sb.append("\nKickoff (UTC): ").append(Instant.ofEpochMilli(f.kickoff).toString())
        sb.append("\nToday (UTC): ").append(Instant.ofEpochMilli(now).toString().take(10)).append("\n")
        val known = ArrayList<String>()
        input.homeNews?.let { n ->
            if (n.missingPlayers.isNotEmpty()) known.add("${f.home.name} missing per data provider: ${n.missingPlayers.take(10).joinToString(", ")}")
        }
        input.awayNews?.let { n ->
            if (n.missingPlayers.isNotEmpty()) known.add("${f.away.name} missing per data provider: ${n.missingPlayers.take(10).joinToString(", ")}")
        }
        input.standings?.let { st ->
            known.add("Standings: home pos ${st.homePosition ?: "?"} (${st.homePoints ?: "?"} pts), away pos ${st.awayPosition ?: "?"} (${st.awayPoints ?: "?"} pts)" +
                (st.note?.let { ", $it" } ?: ""))
        }
        if (known.isNotEmpty()) sb.append("Already known (do not re-report unless you find something newer):\n- ").append(known.joinToString("\n- ")).append("\n")
        if (userInstruction.isNotBlank()) sb.append("User's request: ").append(userInstruction.take(500)).append("\n")
        sb.append("CANDIDATES (the only keys you may adjust): ")
        sb.append(if (candidates.isEmpty()) "(none — do not return adjustments)" else candidates.joinToString(", "))
        sb.append("\n\nResearch now, then answer with the JSON object only.")
        return sb.toString()
    }

    private fun cachedInsight(fixtureId: String, now: Long): NewsInsight? {
        val mem = researchCache[fixtureId]
        if (mem != null) {
            return if (now - mem.researchedAt in 0..RESEARCH_TTL_MS) mem else null
        }
        val text = try {
            cachePrefs?.getString(fixtureId, null)
        } catch (t: Throwable) {
            null
        } ?: return null
        val decoded = try {
            json.decodeFromString(NewsInsight.serializer(), text)
        } catch (t: Throwable) {
            null
        } ?: return null
        researchCache[fixtureId] = decoded
        return if (now - decoded.researchedAt in 0..RESEARCH_TTL_MS) decoded else null
    }

    private fun putCache(insight: NewsInsight) {
        researchCache[insight.fixtureId] = insight
        val p = cachePrefs ?: return
        try {
            val editor = p.edit()
            // prune entries older than the TTL so the file stays small
            for ((k, v) in p.all) {
                val s = v as? String ?: continue
                val old = try {
                    json.decodeFromString(NewsInsight.serializer(), s)
                } catch (t: Throwable) {
                    null
                }
                if (old == null || insight.researchedAt - old.researchedAt > RESEARCH_TTL_MS) editor.remove(k)
            }
            editor.putString(insight.fixtureId, json.encodeToString(NewsInsight.serializer(), insight))
            editor.apply()
        } catch (t: Throwable) {
            Log.w(TAG, "research cache write failed", t)
        }
    }

    private class SearchRun(
        val lastText: String,
        val allText: String,
        val citationUrls: Set<String>,
        val retrievedUrls: Set<String>,
        val searches: Int,
        val costUsd: Double,
        val error: String?,
    )

    /**
     * Messages API call with the web_search server tool. Handles stop_reason "pause_turn" by sending the
     * assistant content back (up to 3 turns). Collects citation URLs (text block citations of type
     * web_search_result_location) and every retrieved result URL (web_search_tool_result content).
     */
    private suspend fun runWithSearch(
        apiKey: String,
        system: String,
        userText: String,
        maxUses: Int,
        maxTokens: Int,
    ): SearchRun = withContext(Dispatchers.IO) {
        val model = settings.claudeModel.trim().ifEmpty { DEFAULT_MODEL }
        val messages = ArrayList<JsonElement>()
        messages.add(buildJsonObject {
            put("role", "user")
            put("content", userText)
        })
        val citations = LinkedHashSet<String>()
        val retrieved = LinkedHashSet<String>()
        val all = StringBuilder()
        var lastText = ""
        var cost = 0.0
        var searches = 0
        var searchError: String? = null
        for (turn in 1..MAX_TURNS) {
            val body = buildJsonObject {
                put("model", model)
                put("max_tokens", maxTokens)
                put("system", system)
                put("messages", JsonArray(messages.toList()))
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("type", WEB_SEARCH_TOOL_TYPE)
                        put("name", "web_search")
                        put("max_uses", maxUses)
                    })
                })
            }.toString()
            val raw = postRaw(apiKey, body, model)
            cost += raw.costUsd
            searches += raw.searches
            val root = raw.root
                ?: return@withContext SearchRun(lastText, all.toString(), citations, retrieved, searches, cost, raw.error ?: "no response")
            val content = root["content"] as? JsonArray
                ?: return@withContext SearchRun(lastText, all.toString(), citations, retrieved, searches, cost, "response had no content")
            for (block in content) {
                val obj = block as? JsonObject ?: continue
                when ((obj["type"] as? JsonPrimitive)?.content) {
                    "text" -> {
                        val t = (obj["text"] as? JsonPrimitive)?.content.orEmpty()
                        if (t.isNotBlank()) {
                            lastText = t
                            all.append(t).append("\n")
                        }
                        val cits = obj["citations"] as? JsonArray
                        if (cits != null) {
                            for (c in cits) {
                                val co = c as? JsonObject ?: continue
                                val url = (co["url"] as? JsonPrimitive)?.content
                                if (!url.isNullOrBlank()) citations.add(url)
                            }
                        }
                    }
                    "web_search_tool_result" -> {
                        val c = obj["content"]
                        if (c is JsonArray) {
                            for (r in c) {
                                val ro = r as? JsonObject ?: continue
                                val url = (ro["url"] as? JsonPrimitive)?.content
                                if (!url.isNullOrBlank()) retrieved.add(url)
                            }
                        } else if (c is JsonObject) {
                            searchError = (c["error_code"] as? JsonPrimitive)?.content ?: "unknown"
                        }
                    }
                    else -> Unit
                }
            }
            val stop = (root["stop_reason"] as? JsonPrimitive)?.content
            if (stop == "pause_turn" && turn < MAX_TURNS) {
                messages.add(buildJsonObject {
                    put("role", "assistant")
                    put("content", content)
                })
                continue
            }
            if (stop == "refusal") {
                return@withContext SearchRun(lastText, all.toString(), citations, retrieved, searches, cost, "Claude declined the request")
            }
            val err = if (all.isBlank()) (searchError?.let { "web search error: $it" } ?: "empty answer") else null
            return@withContext SearchRun(lastText, all.toString(), citations, retrieved + citations, searches, cost, err)
        }
        SearchRun(lastText, all.toString(), citations, retrieved + citations, searches, cost,
            if (all.isBlank()) "research did not finish within $MAX_TURNS turns" else null)
    }

    private class Raw(val code: Int, val root: JsonObject?, val error: String?, val costUsd: Double, val searches: Int)

    /** Blocking POST (caller must be on Dispatchers.IO). Records the usage-based spend estimate. */
    private fun postRaw(apiKey: String, body: String, model: String): Raw {
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("x-api-key", apiKey)
            .header("anthropic-version", API_VERSION)
            .header("content-type", "application/json")
            .post(body.toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = "HTTP ${response.code} ${errorMessage(text)}" + hint(response.code)
                Log.e(TAG, "Claude $msg")
                return Raw(response.code, null, msg, 0.0, 0)
            }
            val root = json.parseToJsonElement(text).jsonObject
            val (cost, searches) = recordUsage(root, model)
            return Raw(response.code, root, null, cost, searches)
        }
    }

    /** Adds the estimated cost of one response to the monthly spend; returns (usd, web searches). */
    private fun recordUsage(root: JsonObject, model: String): Pair<Double, Int> {
        val usage = root["usage"] as? JsonObject ?: return Pair(0.0, 0)
        fun long(o: JsonObject?, k: String): Long = (o?.get(k) as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        val input = long(usage, "input_tokens") + long(usage, "cache_creation_input_tokens") + long(usage, "cache_read_input_tokens")
        val output = long(usage, "output_tokens")
        val searches = long(usage["server_tool_use"] as? JsonObject, "web_search_requests")
        val cost = AiSettings.estimateUsd(model, input, output, searches)
        aiSettings.addSpend(cost)
        return Pair(cost, searches.toInt())
    }

    // ---------------------------------------------------------------- HTTP

    private class CallResult(val code: Int, val text: String?, val error: String?)

    /** OkHttp's blocking execute() always runs on Dispatchers.IO. Throws only on network failure. */
    private suspend fun call(apiKey: String, system: String, userText: String, maxTokens: Int): CallResult =
        withContext(Dispatchers.IO) {
            val model = settings.claudeModel.trim().ifEmpty { DEFAULT_MODEL }
            val body = buildJsonObject {
                put("model", model)
                put("max_tokens", maxTokens)
                put("system", system)
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", userText)
                    })
                })
            }.toString()

            val request = Request.Builder()
                .url(ENDPOINT)
                .header("x-api-key", apiKey)
                .header("anthropic-version", API_VERSION)
                .header("content-type", "application/json")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()

            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val msg = "HTTP ${response.code} ${errorMessage(text)}" + hint(response.code)
                    Log.e(TAG, "Claude $msg")
                    return@withContext CallResult(response.code, null, msg)
                }
                val root = json.parseToJsonElement(text).jsonObject
                recordUsage(root, model)
                val content = root["content"]?.jsonArray
                    ?: return@withContext CallResult(response.code, null, "response had no content")
                val out = StringBuilder()
                for (block in content) {
                    val obj = block as? JsonObject ?: continue
                    val type = (obj["type"] as? JsonPrimitive)?.content
                    if (type == "text") {
                        val t = (obj["text"] as? JsonPrimitive)?.content.orEmpty()
                        if (out.isNotEmpty()) out.append("\n")
                        out.append(t)
                    }
                }
                val stop = (root["stop_reason"] as? JsonPrimitive)?.content
                if (stop == "refusal") {
                    Log.w(TAG, "Claude refused the review")
                    return@withContext CallResult(response.code, null, "Claude declined to review this request")
                }
                if (stop == "max_tokens" && maxTokens >= MAX_TOKENS) out.append("\n\n(Review cut short: length limit reached.)")
                val result = out.toString().trim().ifEmpty { null }
                CallResult(response.code, result, if (result == null) "empty answer" else null)
            }
        }

    private fun hint(code: Int): String = when (code) {
        401 -> " — the key is wrong or revoked; paste it again in Settings."
        402 -> " — billing problem: add credit in the Anthropic Console."
        403 -> " — this key has no permission for that model."
        404 -> " — model name not found; reset the Claude model in Settings to $DEFAULT_MODEL."
        429 -> " — rate or spend limit reached; try later or check the Console limits."
        529 -> " — Anthropic is overloaded; try again in a few minutes."
        else -> ""
    }

    private fun errorMessage(body: String): String = try {
        val err = json.parseToJsonElement(body).jsonObject["error"]?.jsonObject
        val type = err?.get("type")?.jsonPrimitive?.content
        val msg = err?.get("message")?.jsonPrimitive?.content
        "$type: $msg"
    } catch (t: Throwable) {
        body.take(300)
    }

    // ---------------------------------------------------------------- compact input

    private fun buildInput(
        set: SuggestionSet,
        analyses: List<MatchAnalysis>,
        lessons: List<String>,
        instruction: String,
    ): JsonObject = buildJsonObject {
        put("instruction", instruction.take(1000))
        put("stakeSuggestion", r(set.stakeSuggestion, 2))
        put("single", set.single?.let { sel(it) } ?: JsonNull)
        put("singleAlternatives", JsonArray(set.singleAlternatives.take(4).map { sel(it) }))
        put("sameGameBuilder", set.sameGameBuilder?.let { builder(it) } ?: JsonNull)
        put("multiBuilders", JsonArray(set.multiBuilders.map { builder(it) }))
        // Researched news (cited, "News: ...") first so it survives the cap.
        put("researchedNews", JsonArray(set.notes.filter { it.startsWith("News:") }.take(20).map { JsonPrimitive(it.take(300)) }))
        put("engineNotes", JsonArray(set.notes.filter { !it.startsWith("News:") }.take(15).map { JsonPrimitive(it.take(200)) }))
        put("matches", JsonArray(analyses.take(25).map { analysis(it) }))
        put("learnerLessons", JsonArray(lessons.take(10).map { JsonPrimitive(it.take(200)) }))
    }

    private fun analysis(a: MatchAnalysis): JsonObject = buildJsonObject {
        put("match", "${a.fixture.home.name} v ${a.fixture.away.name}")
        put("competition", a.fixture.competition)
        put("kickoffUtc", Instant.ofEpochMilli(a.fixture.kickoff).toString())
        put("xgHome", r(a.expectedHomeGoals, 2))
        put("xgAway", r(a.expectedAwayGoals, 2))
        put("pHome", r(a.pHome, 3))
        put("pDraw", r(a.pDraw, 3))
        put("pAway", r(a.pAway, 3))
        put("flags", JsonArray(a.flags.map { JsonPrimitive(it) }))
        put("excluded", a.excluded)
    }

    private fun builder(b: Builder): JsonObject = buildJsonObject {
        put("title", b.title)
        put("tier", b.tier?.name ?: "SAME_GAME")
        put("combinedOdds", r(b.combinedOdds, 2))
        put("combinedProbability", r(b.combinedProbability, 3))
        put("weakestLeg", b.weakestLeg)
        put("legs", JsonArray(b.legs.map { sel(it) }))
    }

    private fun sel(s: Selection): JsonObject = buildJsonObject {
        put("match", s.matchLabel)
        put("market", s.market.name)
        put("pick", s.pick)
        put("odds", num(s.odds, 2))
        put("fairOdds", r(s.fairOdds, 2))
        put("marketProbability", num(s.marketProbability, 3))
        put("modelProbability", r(s.modelProbability, 3))
        put("edge", s.edge)
        put("reasons", JsonArray(s.reasons.take(3).map { JsonPrimitive(it.take(160)) }))
        put("risks", JsonArray(s.risks.take(3).map { JsonPrimitive(it.take(160)) }))
    }

    private fun num(v: Double?, digits: Int): JsonElement =
        if (v == null || v.isNaN() || v.isInfinite()) JsonNull else JsonPrimitive(r(v, digits))

    private fun r(v: Double, digits: Int): Double {
        if (v.isNaN() || v.isInfinite()) return 0.0
        var f = 1.0
        repeat(digits) { f *= 10.0 }
        return Math.round(v * f) / f
    }

    companion object {
        private const val TAG = "ClaudeAnalyst"
        private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        private const val API_VERSION = "2023-06-01"
        private const val DEFAULT_MODEL = "claude-sonnet-5-5"
        private const val MAX_TOKENS = 1500
        private const val RESEARCH_MAX_TOKENS = 2000
        private const val MAX_TURNS = 3
        private const val RESEARCH_TTL_MS = 6L * 60 * 60 * 1000
        private const val RESEARCH_CACHE_PREFS = "ai_research_cache"
        /** Basic web search tool version (works on all models without code execution). */
        const val WEB_SEARCH_TOOL_TYPE = "web_search_20250305"

        val RESEARCH_SYSTEM = """
You are a football news researcher for a VIRTUAL-MONEY betting game among friends. Use the web_search tool to find CURRENT information about ONE fixture, then report it as JSON.

Research, for both teams:
- injuries and suspensions (who is out or doubtful for THIS match);
- coach changes, with the appointment date;
- expected or confirmed lineups;
- rotation or fatigue: did the team play within the 4 days before this kickoff, and is rotation expected;
- motivation and standings: what each team needs from this match;
- anything else decisive (key player return, travel, weather, off-field turmoil).

Rules:
- Never invent anything. Every fact must come from a page you retrieved with web_search. If you cannot find something, leave it empty.
- Prefer recent sources (last 7 days) and reputable outlets (club/federation sites, major sports media).
- Probability adjustments are optional. Only use keys from the CANDIDATES list, each delta between -0.05 and +0.05, each with a short reason and the exact URL of the page that supports it. Prefer no adjustment to a weak one. News the bookmakers have surely priced in (e.g. an injury known for weeks) deserves no adjustment.
- Confidence (0..1) is how sure you are that the news is accurate and relevant.

When you have finished searching, reply with ONLY this JSON object (no markdown, no text before or after):
{"home":{"missingPlayers":["Name (reason)"],"coachAppointed":"YYYY-MM-DD or null","notes":["short fact"]},
 "away":{"missingPlayers":[],"coachAppointed":null,"notes":[]},
 "expectedLineupsConfirmed":false,
 "motivation":"one sentence or null",
 "adjustments":[{"key":"DOUBLE_CHANCE|X2","delta":-0.03,"reason":"short reason","source":"https://..."}],
 "summary":"two or three plain sentences for a phone screen",
 "confidence":0.6}
""".trimIndent()
        private val JSON_MEDIA = "application/json".toMediaType()

        val SYSTEM_PROMPT = """
You are a careful football betting analyst reviewing picks for a VIRTUAL-MONEY tournament played among friends. No real money is at stake, but the user wants honest, disciplined analysis.

Hard rules:
- Never invent data. Use ONLY numbers, names and facts present in the input JSON. Do not mention injuries, lineups, coaches, form or news unless they appear in the input. If something important is missing, say it is missing.
- Probabilities are 0..1 in the input; show them as percentages. Odds are decimal.
- If a pick has no edge (edge=false, or model probability is not clearly above the market probability), say "fair price, no edge". Do not dress it up.
- Prefer double chance (1X / X2) over straight wins; draws are the main risk for straight wins.
- Singles must have odds above 1.35.
- Staking rule: stake at least 50% of the balance per bet until the balance is above $100. Respect the stakeSuggestion in the input; do not suggest a different amount unless it breaks this rule.
- Corners and player props are weak markets: treat them only as small add-ons. Long accumulators add bookmaker margin with every leg.
- Matches flagged COACH_CHANGE or DERBY, or marked excluded, should be avoided.
- Take the learner lessons into account. "researchedNews" comes from cited web research; you may mention it (it is input data), but add nothing beyond it.
- Follow the user's instruction where it does not conflict with these rules.

Output: plain text for a phone screen. No markdown tables, no headings with #, no bold. Short lines. Exactly three sections in this order, each starting with its title on its own line:

SINGLE OUTCOME
SAME-GAME BUILDER
MULTI-MATCH BUILDERS (low / medium / high)

For every pick or builder give: the pick, a verdict of Keep, Caution or Drop, and the main risk in one line. For builders also judge the weakest leg. If a section is empty in the input, write "No pick available" for it. End with one line: your overall recommendation for which bet to place, or "no bet" if nothing is worth it.
""".trimIndent()
    }
}
