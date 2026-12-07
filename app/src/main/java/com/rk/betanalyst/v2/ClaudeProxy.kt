package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The app's only route to Claude: the claude-proxy Edge Function. The prompts, the agent's tool definitions, the model choice
 * and the Anthropic key all live on the server; the app sends task data only (see backend/supabase/functions/claude-proxy).
 */
object ClaudeProxy {
    const val FUNCTION = "claude-proxy"
    private val json = Json { ignoreUnknownKeys = true }

    class Result(val code: Int, val root: JsonObject?, val error: String?)

    /** Signed in = can use Claude (the server decides the rest: allowlist, genuine app, budget). */
    fun available(context: Context): Boolean = SessionStore(context.applicationContext).load() != null

    suspend fun call(context: Context, body: JsonObject): Result {
        val store = SessionStore(context.applicationContext)
        val api = SupabaseApi(store)
        val userId = api.currentUserId() ?: return Result(401, null, "Sign in on the Account tab to use Claude.")
        val raw = body.toString()
        val headers = AppIntegrity.token(context, userId, raw)?.let { mapOf("X-Integrity-Token" to it) } ?: emptyMap()
        val r = try {
            api.invokeFunction(FUNCTION, raw, headers)
        } catch (e: SupabaseException) {
            return Result(e.code, null, e.message)
        }
        val root = try {
            json.parseToJsonElement(r.body).jsonObject
        } catch (e: Exception) {
            null
        }
        if (r.code in 200..299 && root != null) return Result(r.code, root, null)
        return Result(r.code, root, message(r.code, root))
    }

    /** Plain-language reason for a refused call. Pure; unit-tested. */
    fun message(code: Int, root: JsonObject?): String {
        val err = (root?.get("error") as? JsonPrimitive)?.contentOrNull
        return when {
            err == "MONTHLY_BUDGET_USED" -> "The monthly Claude budget is used up."
            err == "HOURLY_LIMIT" -> "Too many Claude requests in the last hour. Try again later."
            err == "INTEGRITY_UNAVAILABLE" -> "The app check is unavailable right now. Try again in a few minutes."
            code == 403 -> "Claude is not available for this account or this copy of the app."
            code == 401 -> "Session expired, sign in again."
            err == "INVALID_REQUEST" -> "The app sent a request the server refused (${(root?.get("detail") as? JsonPrimitive)?.contentOrNull ?: "invalid"})."
            err == "UPSTREAM" -> "Claude did not answer. Try again in a few minutes."
            else -> "Claude service error ($code)."
        }
    }
}
