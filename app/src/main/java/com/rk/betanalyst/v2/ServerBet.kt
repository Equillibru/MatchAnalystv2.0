package com.rk.betanalyst.v2

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** One leg chosen on a server match. [market] and [selection] follow the API contract's LegInput. */
data class ServerLeg(
    val key: String,
    val fixtureId: Long,
    val matchLabel: String,
    val kickoffIso: String,
    val title: String,
    val market: String,
    val selection: String,
    val line: Double?,
    val odds: Double,
    val homeName: String = "",
    val awayName: String = "",
    val homeImage: String? = null,
    val awayImage: String? = null,
)

/** The in-memory bet being built from server matches. Nothing is sent anywhere until the server call exists. */
object ServerBetStore {
    private val _legs = MutableStateFlow<List<ServerLeg>>(emptyList())
    val legs: StateFlow<List<ServerLeg>> = _legs.asStateFlow()

    fun toggle(leg: ServerLeg) {
        val cur = _legs.value
        _legs.value = if (cur.any { it.key == leg.key }) cur.filter { it.key != leg.key } else cur + leg
    }
    fun remove(key: String) { _legs.value = _legs.value.filter { it.key != key } }
    fun clear() { _legs.value = emptyList() }

    /** Indicative only: the product of the legs' prices. The server prices same-match legs together. */
    fun combinedOdds(legs: List<ServerLeg>): Double? = if (legs.isEmpty()) null else legs.fold(1.0) { a, l -> a * l.odds }
}

/** A row of the Markets list on the match detail screen. */
data class MarketRow(
    val key: String,
    val title: String,
    val probability: Double,
    val odds: Double?,
    val market: String,
    val selection: String,
    val line: Double?,
) {
    /** "67% / 33%": this outcome and the rest. */
    fun split(): String = "${Math.round(probability * 100)}% / ${Math.round((1 - probability) * 100)}%"
}

object MarketRows {
    /** Markets for which the Shared forecast has a probability. A price is attached where the server has one. */
    fun of(f: FixtureWithForecast): List<MarketRow> {
        val fc = f.forecast ?: return emptyList()
        val o = f.odds
        fun price(v: Double?) = v?.takeIf { it > 1.0 }
        val out = ArrayList<MarketRow>()
        fun add(key: String, title: String, p: Double?, odds: Double?, market: String, sel: String, line: Double? = null) {
            if (p != null) out.add(MarketRow(key, title, p, price(odds), market, sel, line))
        }
        add("1", "${f.homeName} to win", fc.home, o?.home, "match_result", "1")
        add("X", "Draw", fc.draw, o?.draw, "match_result", "X")
        add("2", "${f.awayName} to win", fc.away, o?.away, "match_result", "2")
        add("o25", "Over 2.5 goals", fc.over25, o?.over25, "total_goals", "over", 2.5)
        add("btts", "Both teams to score", fc.bttsYes, o?.bttsYes, "btts", "yes")
        add("1X", "${f.homeName} or draw", fc.dc1X, o?.dc1X, "double_chance", "1X")
        add("X2", "${f.awayName} or draw", fc.dcX2, o?.dcX2, "double_chance", "X2")
        add("12", "${f.homeName} or ${f.awayName}", fc.dc12, o?.dc12, "double_chance", "12")
        return out
    }

    fun leg(f: FixtureWithForecast, r: MarketRow): ServerLeg = ServerLeg(
        key = "${f.id}:${r.market}:${r.selection}:${r.line ?: ""}",
        fixtureId = f.id, matchLabel = "${f.homeName} v ${f.awayName}", kickoffIso = f.kickoffAt,
        title = r.title, market = r.market, selection = r.selection, line = r.line, odds = r.odds ?: 0.0,
        homeName = f.homeName, awayName = f.awayName, homeImage = f.homeImage, awayImage = f.awayImage,
    )

    fun oddsText(o: Double?): String = if (o == null) "-" else String.format(Locale.US, "%.2f", o)
}

/** The rule checks under the stake (redesign Builder). Pure, so the wording and the logic are unit tested. */
object BuilderChecks {
    enum class Kind { OK, INFO, PROBLEM }
    data class Check(val kind: Kind, val text: String)

    fun of(
        rules: com.rk.betanalyst.core.TournamentRules,
        combinedOdds: Double?,
        stake: Double,
        balance: Double?,
        minStake: Double?,
        earliestKickoffIso: String?,
        nowMs: Long,
    ): List<Check> {
        val out = ArrayList<Check>()
        if (combinedOdds != null) {
            val lo = rules.minSingleOdds
            val hi = rules.maxSingleOdds
            val ok = combinedOdds >= lo && (hi == null || combinedOdds <= hi)
            val range = if (hi == null) "above ${fmt(lo)}" else "between ${fmt(lo)} and ${fmt(hi)}"
            out.add(Check(if (ok) Kind.OK else Kind.PROBLEM, if (ok) "Odds within this tournament's limit ($range)" else "Odds outside this tournament's limit ($range)"))
        }
        if (balance != null) {
            val enough = stake <= balance
            val aboveMin = minStake == null || stake + 1e-9 >= minStake
            out.add(
                when {
                    !enough -> Check(Kind.PROBLEM, "Stake is more than your balance (${fmt(balance)})")
                    !aboveMin -> Check(Kind.PROBLEM, "Stake is below the tournament rule (at least ${fmt(minStake ?: 0.0)})")
                    else -> Check(Kind.OK, "Stake within the tournament rule")
                },
            )
        }
        val mins = try {
            earliestKickoffIso?.let { (java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() - nowMs) / 60_000L }
        } catch (e: Exception) { null }
        if (mins != null && mins >= 0) {
            val whenText = if (mins < 60) "$mins minutes" else "${Math.round(mins / 60.0)} hours"
            out.add(Check(Kind.INFO, "One leg starts in $whenText. You can cancel until then."))
        }
        return out
    }

    private fun fmt(v: Double) = String.format(Locale.US, "%.2f", v).removeSuffix(".00")
}
