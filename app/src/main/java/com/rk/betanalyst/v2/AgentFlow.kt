package com.rk.betanalyst.v2

import android.content.Context
import com.rk.betanalyst.ai.AiSettings
import com.rk.betanalyst.core.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** One item of the agent conversation as the screen shows it. */
sealed interface AgentItem {
    val id: Int
    data class User(override val id: Int, val text: String) : AgentItem
    data class Agent(override val id: Int, val text: String) : AgentItem
    data class Bet(override val id: Int, val proposal: AgentData.Proposal) : AgentItem
    data class Status(override val id: Int, val text: String, val isError: Boolean = false) : AgentItem
}

/**
 * The AI agent (Agent tab): a chat with Claude that can look at the matches loaded in the app through tools, and propose a
 * single-match or a multi-match bet builder. It uses the Anthropic key and model from Settings (the same key as the scan review).
 *
 * The agent has no path to a shown probability: tools only read the Shared forecast and quotes already on the phone; a proposal
 * is checked against them, and it is priced by the server once it is in the bet slip.
 */
object AgentFlow {
    data class State(
        val items: List<AgentItem> = emptyList(),
        val running: Boolean = false,
        val step: String? = null,
        val chatCostUsd: Double = 0.0,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** The API conversation, including tool calls and results, so a follow-up question keeps the context. */
    private var messages: MutableList<JsonElement> = ArrayList()
    private var nextId = 1

    private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
    private const val API_VERSION = "2023-06-01"
    private const val DEFAULT_MODEL = "claude-sonnet-5-5"
    private const val MAX_TOKENS = 4096
    /** How often one question may be resumed after Claude hit the length limit in the middle of a tool call. */
    private const val MAX_RESUMES = 2
    private const val RESUME_NOTE = "Your last reply hit the length limit, so its last tool call was cut off and dropped. Go on from " +
        "here: at most one propose_bet call per reply, reasoning in two short sentences."
    private const val MAX_TURNS = 8
    /** Older turns are dropped beyond this many messages so one long chat cannot grow the cost without limit. */
    private const val MAX_MESSAGES = 40

    private val json = Json { ignoreUnknownKeys = true }
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()

    val SUGGESTIONS = listOf(
        "Scan the Premier League this weekend and suggest a multi-match bet builder",
        "Best single-match bet builder for today",
        "Find value picks in the Champions League this week",
        "Safer double-chance treble for tomorrow",
    )

    fun hasKey(container: AppContainer): Boolean = !container.settings.keys().anthropic.isNullOrBlank()

    /** The agent keeps working when the user switches tab; only New chat stops it. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    fun start(context: Context, container: AppContainer, text: String) {
        if (_state.value.running) return
        val app = context.applicationContext
        job = scope.launch { send(app, container, text) }
    }

    fun clear() {
        job?.cancel()
        job = null
        messages = ArrayList()
        _state.value = State()
    }

    private fun add(item: (Int) -> AgentItem) {
        val it = item(nextId++)
        _state.value = _state.value.copy(items = _state.value.items + it)
    }

    /** Sends [text] and runs the agent until it answers (or a limit is hit). Never throws except for cancellation. */
    suspend fun send(context: Context, container: AppContainer, text: String) {
        val q = text.trim()
        if (q.isEmpty() || _state.value.running) return
        add { AgentItem.User(it, q) }
        val key = container.settings.keys().anthropic?.trim()
        if (key.isNullOrEmpty()) {
            add { AgentItem.Status(it, "Add your Anthropic (Claude) key in Settings to use the agent.", true) }
            return
        }
        val ai = AiSettings(context)
        if (ai.overBudget()) {
            add { AgentItem.Status(it, "Your monthly AI budget is used up (${ai.spendLine()}). Raise it in Settings to keep using the agent.", true) }
            return
        }
        _state.value = _state.value.copy(running = true, step = "Loading matches…")
        try {
            if (ServerMatches.state.value.fixtures == null) ServerMatches.refresh(context, container)
            if (ServerMatches.state.value.fixtures == null) {
                val why = ServerMatches.state.value.error ?: "Sign in on the Matches tab to load the shared forecasts."
                add { AgentItem.Status(it, why, true) }
                return
            }
            messages.add(buildJsonObject { put("role", "user"); put("content", q) })
            trim()
            runLoop(container, key, ai)
        } catch (e: CancellationException) {
            dropDanglingTurn()
            throw e
        } catch (e: IOException) {
            dropDanglingTurn()
            add { AgentItem.Status(it, "No connection. The agent needs internet.", true) }
        } catch (e: Exception) {
            dropDanglingTurn()
            add { AgentItem.Status(it, "The agent stopped: ${e.message ?: e.javaClass.simpleName}", true) }
        } finally {
            _state.value = _state.value.copy(running = false, step = null)
        }
    }

    private suspend fun runLoop(container: AppContainer, key: String, ai: AiSettings) {
        val model = container.settings.claudeModel.trim().ifEmpty { DEFAULT_MODEL }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone).format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH))
        var resumes = 0
        repeat(MAX_TURNS) {
            _state.value = _state.value.copy(step = "Thinking…")
            val body = buildJsonObject {
                put("model", model)
                put("max_tokens", MAX_TOKENS)
                put("system", AgentData.systemPrompt(today))
                put("tools", AgentData.toolsJson())
                put("messages", JsonArray(messages.toList()))
            }.toString()
            val (code, text) = post(key, body)
            if (code !in 200..299) {
                dropDanglingTurn()
                add { AgentItem.Status(it, "Claude answered HTTP $code: ${errorMessage(text)}${hint(code)}", true) }
                return
            }
            val root = json.parseToJsonElement(text) as JsonObject
            recordCost(root, model, ai)
            val content = root["content"] as? JsonArray ?: JsonArray(emptyList())
            messages.add(buildJsonObject { put("role", "assistant"); put("content", content) })
            val words = content.filterIsInstance<JsonObject>().filter { str(it["type"]) == "text" }
                .mapNotNull { str(it["text"])?.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
            if (words.isNotEmpty()) add { AgentItem.Agent(it, words) }
            var calls = content.filterIsInstance<JsonObject>().filter { str(it["type"]) == "tool_use" }
            val stop = str(root["stop_reason"])
            // Cut off by the length limit in the middle of a tool call (several long propose_bet calls in one reply): the last call is
            // incomplete. Drop it, run the complete ones, tell Claude, and go on, instead of ending the answer with nothing to show.
            var resumeNote = false
            if (stop == "max_tokens" && calls.isNotEmpty() && resumes < MAX_RESUMES) {
                resumes++
                val cut = calls.last()
                val kept = content.filter { it !== cut }
                messages[messages.size - 1] = buildJsonObject {
                    put("role", "assistant")
                    put("content", if (kept.isEmpty()) JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", "(cut off)") })) else JsonArray(kept))
                }
                calls = calls.dropLast(1)
                resumeNote = true
                _state.value = _state.value.copy(step = "Answer was long, continuing…")
            } else if (calls.isEmpty() || stop != "tool_use") {
                // A reply that ends here must not keep unanswered tool calls, or the next question is refused by the API.
                if (calls.isNotEmpty()) {
                    val kept = content.filter { (it as? JsonObject)?.let { o -> str(o["type"]) == "tool_use" } != true }
                    messages[messages.size - 1] = buildJsonObject {
                        put("role", "assistant")
                        put("content", if (kept.isEmpty()) JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", "(cut off)") })) else JsonArray(kept))
                    }
                }
                if (stop == "refusal") add { AgentItem.Status(it, "Claude declined this request.", true) }
                if (stop == "max_tokens") add { AgentItem.Status(it, "The answer was cut short by the length limit. Ask for one competition or fewer bets at once.") }
                return
            }
            val results = buildJsonArray {
                calls.forEach { call ->
                    val id = str(call["id"]) ?: ""
                    val name = str(call["name"]) ?: ""
                    val input = call["input"] as? JsonObject ?: JsonObject(emptyMap())
                    _state.value = _state.value.copy(step = stepText(name, input))
                    val out = runTool(name, input, zone)
                    add(buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", id)
                        put("content", out.toString())
                    })
                }
                if (resumeNote) add(buildJsonObject { put("type", "text"); put("text", RESUME_NOTE) })
            }
            messages.add(buildJsonObject { put("role", "user"); put("content", results) })
        }
        add { AgentItem.Status(it, "The agent used its step limit for one question. Ask a narrower question to go on.") }
    }

    private fun stepText(name: String, input: JsonObject): String = when (name) {
        "list_competitions" -> "Looking at the competitions…"
        "scan_competition" -> "Scanning ${AgentData.strOf(input, "competition") ?: "matches"}…"
        "find_match" -> "Finding ${AgentData.strOf(input, "query") ?: "the match"}…"
        "propose_bet" -> "Checking the bet…"
        else -> "Working…"
    }

    private fun runTool(name: String, input: JsonObject, zone: ZoneId): JsonObject {
        val st = ServerMatches.state.value
        val all = st.fixtures ?: emptyList()
        val now = System.currentTimeMillis()
        val my: (Long) -> com.rk.betanalyst.engine.ml.MlProbs? = { id -> ExpandedStrip.myProbs(st.my, id) }
        return when (name) {
            "list_competitions" -> AgentData.listCompetitions(all, now, zone)
            "scan_competition" -> AgentData.scanCompetition(
                all, AgentData.strOf(input, "competition") ?: "all", AgentData.intOf(input, "days_ahead") ?: 7, now, zone, my,
            )
            "find_match" -> AgentData.findMatch(all, AgentData.strOf(input, "query") ?: "", now, zone, my)
            "propose_bet" -> {
                val checked = AgentData.check(
                    all, AgentData.strOf(input, "type"), AgentData.strOf(input, "title"), input["legs"] as? JsonArray,
                    AgentData.strOf(input, "reasoning"), AgentData.strOf(input, "risk"), now,
                )
                if (checked is AgentData.Checked.Ok) add { AgentItem.Bet(it, checked.proposal) }
                AgentData.checkedJson(checked)
            }
            else -> buildJsonObject { put("error", "unknown tool $name") }
        }
    }

    /** Adds every leg of [p] to the bet slip (legs already there are kept, not doubled). */
    fun addToSlip(p: AgentData.Proposal) {
        val have = ServerBetStore.legs.value.map { it.key }.toSet()
        p.legs.map { it.leg }.filter { it.key !in have }.forEach { ServerBetStore.toggle(it) }
    }

    /** After a failed call the conversation must not end on a user turn with tool calls unanswered; drop back to a clean point. */
    private fun dropDanglingTurn() {
        while (messages.isNotEmpty()) {
            val last = messages.last() as? JsonObject
            val role = str(last?.get("role"))
            val content = last?.get("content")
            val plainUser = role == "user" && content is JsonPrimitive
            if (role == "assistant" && !hasToolUse(content)) return
            messages.removeAt(messages.size - 1)
            if (plainUser) return
        }
    }

    private fun hasToolUse(content: JsonElement?): Boolean =
        (content as? JsonArray)?.any { (it as? JsonObject)?.let { o -> str(o["type"]) == "tool_use" } == true } == true

    /** Keeps the last [MAX_MESSAGES] messages, always starting at a plain user question so tool calls stay paired. */
    private fun trim() {
        if (messages.size <= MAX_MESSAGES) return
        var start = messages.size - MAX_MESSAGES
        while (start < messages.size) {
            val o = messages[start] as? JsonObject
            if (str(o?.get("role")) == "user" && o?.get("content") is JsonPrimitive) break
            start++
        }
        messages = ArrayList(messages.subList(start, messages.size))
    }

    private suspend fun post(key: String, body: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(ENDPOINT)
            .header("x-api-key", key)
            .header("anthropic-version", API_VERSION)
            .header("content-type", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
    }

    private fun recordCost(root: JsonObject, model: String, ai: AiSettings) {
        val usage = root["usage"] as? JsonObject ?: return
        val inTok = (usage["input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0L
        val outTok = (usage["output_tokens"] as? JsonPrimitive)?.longOrNull ?: 0L
        val usd = AiSettings.estimateUsd(model, inTok, outTok, 0L)
        ai.addSpend(usd)
        _state.value = _state.value.copy(chatCostUsd = _state.value.chatCostUsd + usd)
    }

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.contentOrNull

    private fun errorMessage(body: String): String = try {
        val o = json.parseToJsonElement(body) as JsonObject
        str((o["error"] as? JsonObject)?.get("message")) ?: body.take(200)
    } catch (e: Exception) { body.take(200) }

    private fun hint(code: Int): String = when (code) {
        401 -> ". The key is wrong or revoked; paste it again in Settings."
        402 -> ". Billing problem: add credit in the Anthropic Console."
        404 -> ". Model name not found; reset the Claude model in Settings to $DEFAULT_MODEL."
        429 -> ". Rate or spend limit reached; try again later."
        529 -> ". Claude is overloaded; try again in a minute."
        else -> ""
    }
}
