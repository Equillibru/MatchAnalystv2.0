package com.rk.betanalyst.v2

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * "At a glance" for a tournament card and the competition picker (UI upgrade of 6 Dec): which competitions are in, grouped and
 * flagged, and the key rules as short label/value pairs. Pure parts are unit tested; [load] reads the competitions of the
 * caller's tournaments in one request (tournament_competitions is readable by members only, so it returns exactly theirs).
 */
object TournamentGlance {
    /** One competition chip: flag, name and the group it is listed under. */
    data class Chip(val id: Int, val name: String, val flag: String, val group: CompetitionFilter.Group, val order: Int)

    data class Group(val group: CompetitionFilter.Group, val chips: List<Chip>)

    /** A rule shown at a glance: "Dates" to "1 Dec – 31 Dec". */
    data class Fact(val label: String, val value: String)

    const val COLLAPSED_CHIPS = 6

    fun chip(id: Int, name: String, international: Boolean = false): Chip {
        val order = CompetitionOrder.orderOf(null, name)
        val g = if (international && !CompetitionOrder.isEuropeanCup(order)) CompetitionFilter.Group.INTERNATIONAL else CompetitionFilter.groupOf(name, order)
        return Chip(id, name, CompetitionOrder.flag(null, name), g, order)
    }

    /** Chips sorted the way the Matches list orders competitions: European cups, domestic leagues, national teams, others. */
    fun sorted(chips: List<Chip>): List<Chip> =
        chips.distinctBy { it.id }.sortedWith(compareBy<Chip>({ it.group.rank }, { it.order }, { CompetitionFilter.norm(it.name) }))

    fun grouped(chips: List<Chip>): List<Group> =
        sorted(chips).groupBy { it.group }.map { (g, cs) -> Group(g, cs) }

    /** The chips a collapsed card shows, and how many more are behind "+N more". */
    fun visible(chips: List<Chip>, expanded: Boolean, max: Int = COLLAPSED_CHIPS): Pair<List<Chip>, Int> {
        val all = sorted(chips)
        return if (expanded || all.size <= max) all to 0 else all.take(max) to (all.size - max)
    }

    /** "3 of 5 chosen" style count for one group of the picker. */
    fun groupCount(group: List<Chip>, selected: Set<Int>): String = "${group.count { it.id in selected }} of ${group.size}"

    /** Select-all / clear for one group: keeps the choices in other groups. */
    fun setGroup(selected: Set<Int>, group: List<Chip>, on: Boolean): Set<Int> =
        if (on) selected + group.map { it.id } else selected - group.map { it.id }.toSet()

    private val day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    private fun date(iso: String, zone: ZoneId): String? =
        runCatching { day.format(OffsetDateTime.parse(iso).atZoneSameInstant(zone)) }.getOrNull()

    private fun marketLabel(key: String): String = TOURNAMENT_MARKETS.firstOrNull { it.first == key }?.second ?: key

    /** The key rules: dates, starting balance, bet types, odds limit and the stake rule. Only facts the server sent. */
    fun facts(t: ServerTournament, zone: ZoneId = ZoneId.systemDefault()): List<Fact> {
        val out = ArrayList<Fact>()
        val s = date(t.startsAt, zone); val e = date(t.endsAt, zone)
        if (s != null || e != null) out.add(Fact("Dates", listOfNotNull(s, e).joinToString(" – ")))
        out.add(Fact("Start balance", BetErrors.num(t.startingBalance)))
        val m = t.allowedMarkets
        out.add(Fact("Bet types", when {
            m.isEmpty() -> "None"
            m.size >= TOURNAMENT_MARKETS.size -> "All ${TOURNAMENT_MARKETS.size}"
            else -> m.joinToString(", ") { marketLabel(it) }
        }))
        out.add(Fact("Odds limit", "×" + TournamentSentences.amount(t.oddsCap)))
        val share = t.minStakeShare
        out.add(Fact("Stake", if (t.stakingRule == "none" || share == null || share <= 0.0) "Any amount"
            else "At least ${Math.round(share * 100)}% of balance" + (t.stakeThreshold?.let { " until ${BetErrors.num(it)}" } ?: "")))
        return out
    }

    // ---------------- loading ----------------

    private val json = Json { ignoreUnknownKeys = true }

    /** Tournament id -> its competitions as chips. Missing until [load] ran. */
    private val _chips = MutableStateFlow<Map<String, List<Chip>>>(emptyMap())
    val chips: StateFlow<Map<String, List<Chip>>> = _chips.asStateFlow()

    /** Parses `tournament_competitions?select=tournament_id,competition_id,competitions(name,is_international)`. */
    fun parse(body: String): Map<String, List<Chip>> {
        val arr = json.parseToJsonElement(body) as? JsonArray ?: return emptyMap()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val tid = (o["tournament_id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val cid = (o["competition_id"] as? JsonPrimitive)?.doubleOrNull?.toInt() ?: return@mapNotNull null
            val comp = o["competitions"] as? JsonObject
            val name = (comp?.get("name") as? JsonPrimitive)?.contentOrNull ?: "Competition $cid"
            val intl = (comp?.get("is_international") as? JsonPrimitive)?.contentOrNull == "true"
            tid to chip(cid, name, intl)
        }.groupBy({ it.first }, { it.second }).mapValues { sorted(it.value) }
    }

    suspend fun load(context: Context) {
        val store = SessionStore(context)
        if (store.load() == null) return
        try {
            val body = SupabaseApi(store).read("tournament_competitions", listOf(
                "select" to "tournament_id,competition_id,competitions(name,is_international)",
            ))
            _chips.value = parse(body)
        } catch (e: Exception) {
            // The card falls back to "Competitions could not be loaded"; nothing else depends on this read.
        }
    }
}
