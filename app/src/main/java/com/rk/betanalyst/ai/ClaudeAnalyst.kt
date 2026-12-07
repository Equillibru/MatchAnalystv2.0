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
import com.rk.betanalyst.v2.ClaudeProxy
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Claude reviewer and news researcher, through the claude-proxy Edge Function ([ClaudeProxy]). The prompts, the model and
 * the Anthropic key are on the server; this class only builds the task data (the JSON of engine output, the fixture to research).
 *
 * Returns null when signed out or on any error (errors are logged, never thrown).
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

    private val appContext: Context? = context?.applicationContext

    /** Claude runs on the server (claude-proxy); the app only needs a signed-in session. Name kept for existing callers. */
    fun hasKey(): Boolean = appContext != null && ClaudeProxy.available(appContext)

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** Why the last review() returned null (signed out, refused by the server, refusal...), or null after a success. For notes/diagnostics. */
    @Volatile
    var lastError: String? = null
        private set

    override suspend fun review(
        set: SuggestionSet,
        analyses: List<MatchAnalysis>,
        lessons: List<String>,
        instruction: String,
    ): String? {
        if (!hasKey()) {
            lastError = "not signed in (Claude runs on the server)"
            return null
        }
        return try {
            val input = buildInput(set, analyses, lessons, instruction)
            val userText = "Review this engine output for my virtual tournament. " +
                "Use only the numbers in this JSON.\n\n" + input.toString()
            val r = reviewCall(userText)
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
     * Cheapest possible check through the server (a one-word answer): verifies the session, the app check and the budget.
     * Returns a readable line starting with "OK:" or "FAIL:".
     */
    suspend fun ping(): String {
        if (!hasKey()) return "INFO: Claude: sign in on the Account tab to use AI reviews (optional)."
        return try {
            val r = proxy(buildJsonObject { put("task", "ping") })
            if (r.error == null) "OK: Claude (server): answered." else "FAIL: Claude (server): ${r.error}"
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            "FAIL: Claude (server): network error ${t.javaClass.simpleName}: ${t.message}"
        }
    }

    /** Not implemented in v1: the app has no licensed news-text source to give Claude, and Claude must not invent news. */
    override suspend fun enrichNews(input: MatchInput): TeamNewsUpdate? = null

    // ---------------------------------------------------------------- web research

    /**
     * Researches ONE fixture with Anthropic's server-side web search tool and returns a validated NewsInsight.
     * [instruction] is the user's instruction plus a "CANDIDATES: MARKET|pick ;; ..." line
     * (see ResearchParser.researchInstruction); adjustments outside that list are dropped.
     * Null when disabled, signed out, over budget, nothing usable found, or on any error (reason in [lastResearchError]).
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
        if (!hasKey()) {
            lastResearchError = "not signed in (Claude runs on the server)"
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
            val res = researchRun(prompt, aiSettings.maxSearchesPerFixture)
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
     * Diagnostics line for web research. Research runs on the server now, so no paid test call is made here.
     */
    suspend fun researchPing(): String {
        if (!hasKey()) return "INFO: AI web research: sign in to use it (optional)."
        if (!aiSettings.researchEnabled) return "INFO: AI web research is switched off in the AI settings."
        return "INFO: AI web research runs on the server; each scan reports its result."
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

    // ---------------------------------------------------------------- server proxy

    private class CallResult(val code: Int, val text: String?, val error: String?)

    /** One proxy call; records the server's cost estimate in the monthly spend. Throws only on network failure. */
    private suspend fun proxy(body: JsonObject): ClaudeProxy.Result {
        val ctx = appContext ?: return ClaudeProxy.Result(0, null, "no app context")
        val r = ClaudeProxy.call(ctx, body)
        val usd = (r.root?.get("cost_usd") as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        if (usd > 0) aiSettings.addSpend(usd)
        return r
    }

    private suspend fun reviewCall(userText: String): CallResult {
        val r = proxy(buildJsonObject { put("task", "review"); put("input", userText) })
        val root = r.root
        if (r.error != null || root == null) return CallResult(r.code, null, r.error ?: "no answer")
        val stop = (root["stop_reason"] as? JsonPrimitive)?.contentOrNull
        if (stop == "refusal") return CallResult(r.code, null, "Claude declined to review this request")
        var text = (root["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        if (stop == "max_tokens" && text.isNotEmpty()) text += "\n\n(Review cut short: length limit reached.)"
        return CallResult(r.code, text.ifEmpty { null }, if (text.isEmpty()) "empty answer" else null)
    }

    private suspend fun researchRun(prompt: String, maxSearches: Int): SearchRun {
        val r = proxy(buildJsonObject {
            put("task", "research"); put("input", prompt); put("max_searches", maxSearches.coerceIn(1, 5))
        })
        val root = r.root
        val usd = (root?.get("cost_usd") as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        if (r.error != null || root == null) return SearchRun("", "", emptySet(), emptySet(), 0, usd, r.error ?: "no answer")
        fun str(k: String) = (root[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun urls(k: String) = (root[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet() ?: emptySet()
        val err = (root["error"] as? JsonPrimitive)?.contentOrNull
        return SearchRun(
            str("text"), str("all"), urls("citations"), urls("retrieved"),
            (root["searches"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0, usd, err,
        )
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
        private const val RESEARCH_TTL_MS = 6L * 60 * 60 * 1000
        private const val RESEARCH_CACHE_PREFS = "ai_research_cache"

    }
}
