package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/** One leg of a bet in a tournament feed. [fixtureId] is null for an imported (legacy) leg, which cannot be copied. */
data class FeedLeg(
    val legNo: Int, val fixtureId: Long?, val label: String, val kickoffIso: String, val market: String, val selection: String,
    val line: Double?, val odds: Double?, val result: String?,
)

/** One bet placed in a tournament, by any member (the caller's own included). */
data class FeedBet(
    val id: String, val userId: String, val name: String, val mine: Boolean, val status: String, val stake: Double?,
    val odds: Double?, val payout: Double?, val placedAt: String, val legs: List<FeedLeg>,
)

/**
 * The bets placed in one tournament, readable by its members from placement (migration 0007, decision of 23 Nov 2026), and
 * "Copy bet": the open legs go into the bet slip with that tournament selected; the server prices them again at today's odds.
 */
object TournamentFeed {
    data class Entry(val loading: Boolean = false, val bets: List<FeedBet>? = null, val error: String? = null)

    private val _state = MutableStateFlow<Map<String, Entry>>(emptyMap())
    val state: StateFlow<Map<String, Entry>> = _state.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }

    private fun set(tid: String, e: Entry) { _state.value = _state.value + (tid to e) }

    suspend fun load(context: Context, tournamentId: String) {
        val store = SessionStore(context)
        val session = store.load() ?: run { set(tournamentId, Entry(error = "Sign in to see the tournament's bets.")); return }
        val api = SupabaseApi(store)
        set(tournamentId, (_state.value[tournamentId] ?: Entry()).copy(loading = true, error = null))
        try {
            val betsBody = api.read("bets", listOf(
                "select" to "id,user_id,status,stake,odds_at_placement,payout,placed_at",
                "tournament_id" to "eq.$tournamentId", "status" to "neq.cancelled", "order" to "placed_at.desc", "limit" to "30",
            ))
            val ids = parseIds(betsBody)
            val legsBody = if (ids.isEmpty()) "[]" else api.read("bet_legs", listOf(
                "select" to "bet_id,leg_no,fixture_id,fixture_label,kickoff_at_placement,market,selection,line,odds_at_placement,result",
                "bet_id" to "in.(${ids.joinToString(",")})", "order" to "leg_no.asc",
            ))
            val names = try {
                val r = api.rpc("get_leaderboard", """{"p_tournament_id":"$tournamentId"}""")
                if (r.code in 200..299) parseNames(r.body) else emptyMap()
            } catch (e: Exception) { emptyMap() }
            set(tournamentId, Entry(bets = parse(betsBody, legsBody, names, session.userId)))
        } catch (e: java.io.IOException) {
            set(tournamentId, Entry(bets = _state.value[tournamentId]?.bets, error = "No connection. The tournament's bets need internet."))
        } catch (e: Exception) {
            set(tournamentId, Entry(bets = _state.value[tournamentId]?.bets, error = "Could not read the tournament's bets."))
        }
    }

    // ---------------- pure parts (unit tested) ----------------

    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun dbl(e: JsonElement?): Double? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

    fun parseIds(betsBody: String): List<String> =
        (json.parseToJsonElement(betsBody) as? JsonArray)?.mapNotNull { str((it as? JsonObject)?.get("id")) } ?: emptyList()

    /** get_leaderboard rows -> user id to display name. */
    fun parseNames(body: String): Map<String, String> =
        (json.parseToJsonElement(body) as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o["user_id"]) ?: return@mapNotNull null
            id to (str(o["display_name"]) ?: "Member")
        }?.toMap() ?: emptyMap()

    fun parse(betsBody: String, legsBody: String, names: Map<String, String>, me: String?): List<FeedBet> {
        val legs = ((json.parseToJsonElement(legsBody) as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject }
            .groupBy { str(it["bet_id"]) }
        return ((json.parseToJsonElement(betsBody) as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o["id"]) ?: return@mapNotNull null
            val uid = str(o["user_id"]) ?: ""
            FeedBet(
                id = id, userId = uid, name = if (uid == me) "You" else names[uid] ?: "Member", mine = uid == me,
                status = str(o["status"]) ?: "pending", stake = dbl(o["stake"]), odds = dbl(o["odds_at_placement"]),
                payout = dbl(o["payout"]), placedAt = str(o["placed_at"]) ?: "",
                legs = (legs[id] ?: emptyList()).map { l ->
                    FeedLeg(
                        legNo = (l["leg_no"] as? JsonPrimitive)?.intOrNull ?: 0,
                        fixtureId = (l["fixture_id"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull,
                        label = str(l["fixture_label"]) ?: "", kickoffIso = str(l["kickoff_at_placement"]) ?: "",
                        market = str(l["market"]) ?: "", selection = str(l["selection"]) ?: "", line = dbl(l["line"]),
                        odds = dbl(l["odds_at_placement"]), result = str(l["result"]),
                    )
                }.sortedBy { it.legNo },
            )
        }
    }

    private fun epoch(iso: String): Long = try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (e: Exception) { 0L }

    /** "Arsenal to win", "Draw", "Over 2.5 goals", "Arsenal or draw", "Both teams to score" from the stored leg. */
    fun title(l: FeedLeg): String {
        val sides = l.label.split(" v ", limit = 2)
        val home = sides.getOrNull(0)?.trim().orEmpty().ifEmpty { "Home" }
        val away = sides.getOrNull(1)?.trim().orEmpty().ifEmpty { "Away" }
        val ln = l.line?.let { if (it == Math.floor(it)) it.toInt().toString() else it.toString() }
        return when (l.market) {
            "match_result" -> when (l.selection) { "1" -> "$home to win"; "2" -> "$away to win"; else -> "Draw" }
            "double_chance" -> when (l.selection) { "1X" -> "$home or draw"; "X2" -> "$away or draw"; else -> "$home or $away" }
            "total_goals" -> "${if (l.selection == "under") "Under" else "Over"} ${ln ?: ""} goals".replace("  ", " ")
            "btts" -> if (l.selection == "no") "Both teams to score: no" else "Both teams to score"
            else -> "${l.market} ${l.selection}"
        }
    }

    /** The legs that can still be bet on: a real fixture that has not kicked off. */
    fun openLegs(b: FeedBet, nowMs: Long): List<FeedLeg> = b.legs.filter { it.fixtureId != null && epoch(it.kickoffIso) > nowMs }

    fun canCopy(b: FeedBet, nowMs: Long): Boolean = !b.mine && b.status == "pending" && openLegs(b, nowMs).isNotEmpty()

    /** A copied leg as a slip leg. The key matches a leg added from the match screen, so the same pick is never doubled. */
    fun toServerLeg(l: FeedLeg): ServerLeg {
        val sides = l.label.split(" v ", limit = 2)
        return ServerLeg(
            key = "${l.fixtureId}:${l.market}:${l.selection}:${l.line ?: ""}",
            fixtureId = l.fixtureId ?: 0L, matchLabel = l.label, kickoffIso = l.kickoffIso, title = title(l),
            market = l.market, selection = l.selection, line = l.line, odds = l.odds ?: 0.0,
            homeName = sides.getOrNull(0)?.trim().orEmpty(), awayName = sides.getOrNull(1)?.trim().orEmpty(),
        )
    }

    /** "Copy bet": replaces the slip with the open legs of [b] and selects its tournament. -> how many legs were left out. */
    fun copy(b: FeedBet, tournamentId: String, nowMs: Long): Int {
        val open = openLegs(b, nowMs)
        ServerBetStore.clear()
        open.forEach { ServerBetStore.toggle(toServerLeg(it)) }
        BetFlow.select(tournamentId)
        return b.legs.size - open.size
    }
}
