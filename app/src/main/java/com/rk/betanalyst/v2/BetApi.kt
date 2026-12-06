package com.rk.betanalyst.v2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.util.Locale

/*
 * Placing bets on server matches (phase 1). Everything here is pure so it is unit tested without Android.
 * The prices are the server's: the phone never computes a price for a server match, and never sends a model number.
 * Functions used (all granted to the signed-in user in migration 0001): price_builder, place_bet, cancel_bet, join_tournament.
 */

/** One server tournament the signed-in user is a member of, with their balance (from my_balances). */
data class ServerTournament(
    val id: String,
    val name: String,
    val startsAt: String,
    val endsAt: String,
    val startingBalance: Double,
    val allowedMarkets: List<String>,
    val stakingRule: String,
    val minStakeShare: Double?,
    val stakeThreshold: Double?,
    val oddsCap: Double,
    val status: String,
    val balance: Double? = null,
    val creatorId: String? = null,
    /** Only when the server row carries member_count (the plain tournaments read does not yet). */
    val memberCount: Int? = null,
    /** From list_my_tournaments: the allowed competitions and the prizes (rank to title), used to prefill Edit. */
    val competitionIds: List<Int> = emptyList(),
    val prizes: List<Pair<Int, String>> = emptyList(),
    /** 0009: a bet other than a cancelled one exists, so only the name and a later end date can change. Null = not told. */
    val hasBets: Boolean? = null,
    /** 0009: the caller's open bets in it (blocks Leave and Delete). */
    val myPendingBets: Int? = null,
    /** 0009: another member has placed a bet (blocks Delete). */
    val othersHaveBets: Boolean? = null,
)

data class StakeLimits(val balance: Double, val minStake: Double, val maxStake: Double)

data class PricedLeg(val legNo: Int, val odds: Double, val source: String?)

/** The server's price for a slip right now. */
data class ServerPrice(
    val odds: Double,
    val uncappedOdds: Double,
    val capped: Boolean,
    val cap: Double,
    val legs: List<PricedLeg>,
    val limits: StakeLimits?,
)

data class PlaceResult(val betId: String, val status: String, val odds: Double, val stake: Double?, val balance: Double?, val replayed: Boolean)

data class CancelResult(val betId: String, val refunded: Double?, val balance: Double?, val alreadyCancelled: Boolean)

data class ServerBetLeg(
    val legNo: Int, val label: String, val kickoffIso: String?, val market: String, val selection: String,
    val line: Double?, val odds: Double, val result: String?,
)

data class ServerBetRow(
    val id: String,
    val tournamentId: String?,
    val status: String,
    val stake: Double?,
    val odds: Double,
    val payout: Double?,
    val placedAt: String,
    val cancelledAt: String?,
    val legs: List<ServerBetLeg> = emptyList(),
) {
    val earliestKickoff: String? get() = legs.mapNotNull { it.kickoffIso }.minOrNull()
}

/** A failed call: the code is the message of the database error; [details] is its JSON detail. */
data class BetError(val code: String, val details: JsonObject?, val httpCode: Int = 0) {
    fun int(key: String): Int? = (details?.get(key) as? JsonPrimitive)?.intOrNull
    fun num(key: String): Double? = (details?.get(key) as? JsonPrimitive)?.doubleOrNull
    /** The new price carried by ODDS_CHANGED. */
    fun newPrice(): ServerPrice? = (details?.get("price") as? JsonObject)?.let { BetParsers.price(it, null) }
}

object BetRequests {
    private fun money(v: Double): JsonPrimitive = JsonPrimitive(BigDecimal(v).setScale(2, java.math.RoundingMode.HALF_UP))
    private fun odds4(v: Double): JsonPrimitive = JsonPrimitive(BigDecimal.valueOf(v).setScale(4, java.math.RoundingMode.HALF_UP))

    /** LegInput objects. Only what the server needs to find and price the leg: ids and names, never a probability. */
    fun legs(legs: List<ServerLeg>): JsonArray = buildJsonArray {
        legs.forEach { l ->
            add(buildJsonObject {
                put("fixture_id", l.fixtureId)
                put("market", l.market)
                put("selection", l.selection)
                if (l.line != null) put("line", JsonPrimitive(BigDecimal.valueOf(l.line)))
            })
        }
    }

    fun priceBuilder(legs: List<ServerLeg>, tournamentId: String?): String = buildJsonObject {
        put("p_legs", legs(legs))
        put("p_tournament_id", if (tournamentId == null) JsonNull else JsonPrimitive(tournamentId))
    }.toString()

    fun placeBet(requestId: String, tournamentId: String?, legs: List<ServerLeg>, stake: Double, expectedOdds: Double): String =
        buildJsonObject {
            put("p_client_request_id", requestId)
            put("p_tournament_id", if (tournamentId == null) JsonNull else JsonPrimitive(tournamentId))
            put("p_legs", legs(legs))
            put("p_stake", money(stake))
            put("p_expected_odds", odds4(expectedOdds))
        }.toString()

    fun cancelBet(betId: String): String = buildJsonObject { put("p_bet_id", betId) }.toString()
    fun joinTournament(code: String): String = buildJsonObject { put("p_code", code.trim()) }.toString()
}

object BetParsers {
    private val json = Json { ignoreUnknownKeys = true }
    private fun dbl(e: JsonElement?): Double? = (e as? JsonPrimitive)?.doubleOrNull
    private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    fun price(o: JsonObject, limits: JsonObject?): ServerPrice = ServerPrice(
        odds = dbl(o["odds"]) ?: 0.0,
        uncappedOdds = dbl(o["uncapped_odds"]) ?: dbl(o["odds"]) ?: 0.0,
        capped = (o["odds_capped"] as? JsonPrimitive)?.contentOrNull == "true",
        cap = dbl(o["odds_cap"]) ?: 0.0,
        legs = (o["legs"] as? JsonArray)?.map {
            val l = it.jsonObject
            PricedLeg((l["leg_no"] as? JsonPrimitive)?.intOrNull ?: 0, dbl(l["odds"]) ?: 0.0, str(l["pricing_source"]))
        } ?: emptyList(),
        limits = limits?.let { StakeLimits(dbl(it["balance"]) ?: 0.0, dbl(it["min_stake"]) ?: 0.0, dbl(it["max_stake"]) ?: 0.0) },
    )

    /** price_builder answer: {"price": {...}, "stake_limits": {...} | null}. */
    fun priceBuilder(body: String): ServerPrice {
        val o = json.parseToJsonElement(body).jsonObject
        return price(o["price"]!!.jsonObject, o["stake_limits"] as? JsonObject)
    }

    /** place_bet answer (a plain object; a repeated request id sets replayed). */
    fun place(body: String): PlaceResult {
        val o = json.parseToJsonElement(body).jsonObject
        return PlaceResult(
            betId = str(o["bet_id"]) ?: "", status = str(o["status"]) ?: "pending", odds = dbl(o["odds"]) ?: 0.0,
            stake = dbl(o["stake"]), balance = dbl(o["balance"]),
            replayed = (o["replayed"] as? JsonPrimitive)?.contentOrNull == "true",
        )
    }

    /** cancel_bet answer: one row in an array. */
    fun cancel(body: String): CancelResult {
        val e = json.parseToJsonElement(body)
        val o = (if (e is JsonArray) e.first() else e).jsonObject
        return CancelResult(
            str(o["bet_id"]) ?: "", dbl(o["refunded"]), dbl(o["balance"]),
            (o["already_cancelled"] as? JsonPrimitive)?.contentOrNull == "true",
        )
    }

    fun joinedTournamentId(body: String): String? = str(json.parseToJsonElement(body).jsonObject["tournament_id"])

    fun tournaments(body: String, balances: Map<String, Double> = emptyMap()): List<ServerTournament> =
        json.parseToJsonElement(body).jsonArray.map { e -> tournament(e.jsonObject, balances) }

    /**
     * One tournament object. The plain table read has staking_rule as text with min_stake_share / stake_threshold beside it;
     * list_my_tournaments (contract 4.2a) has staking_rule as an object {type, min_stake_share, stake_threshold}. Both are read.
     */
    private fun tournament(o: JsonObject, balances: Map<String, Double>): ServerTournament {
        val id = str(o["id"]) ?: ""
        val rule = o["staking_rule"] as? JsonObject
        val ruleType = if (rule != null) str(rule["type"]) ?: "none" else str(o["staking_rule"]) ?: "none"
        val minShare = if (rule != null) dbl(rule["min_stake_share"]) else dbl(o["min_stake_share"])
        val threshold = if (rule != null) dbl(rule["stake_threshold"]) else dbl(o["stake_threshold"])
        return ServerTournament(
            id = id, name = str(o["name"]) ?: "Tournament", startsAt = str(o["starts_at"]) ?: "", endsAt = str(o["ends_at"]) ?: "",
            startingBalance = dbl(o["starting_balance"]) ?: 0.0,
            allowedMarkets = (o["allowed_markets"] as? JsonArray)?.mapNotNull { str(it) } ?: emptyList(),
            stakingRule = ruleType, minStakeShare = minShare, stakeThreshold = threshold, oddsCap = dbl(o["odds_cap"]) ?: 500.0,
            status = str(o["status"]) ?: "open", balance = balances[id], creatorId = str(o["creator_id"]),
            memberCount = (o["member_count"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 },
            competitionIds = (o["competition_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: emptyList(),
            prizes = (o["prizes"] as? JsonArray)?.mapNotNull { e ->
                val p = e as? JsonObject ?: return@mapNotNull null
                val rank = (p["final_rank"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                rank to (str(p["title"]) ?: return@mapNotNull null)
            }?.sortedBy { it.first } ?: emptyList(),
            hasBets = bool(o["has_bets"]),
            myPendingBets = (o["my_pending_bets"] as? JsonPrimitive)?.intOrNull,
            othersHaveBets = bool(o["others_have_bets"]),
        )
    }

    private fun bool(e: JsonElement?): Boolean? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.let {
        when (it) { "true" -> true; "false" -> false; else -> null }
    }

    /**
     * list_my_tournaments answer: a JSON array of flat tournaments. Only open tournaments are kept (the bet builder and the
     * Tournaments tab list open ones), in the order of the plain read: start date, earliest first. Rows without an id are dropped.
     * Null when the body is not an array, so the caller can fall back to the plain read.
     */
    fun myTournaments(body: String, balances: Map<String, Double> = emptyMap()): List<ServerTournament>? = try {
        val arr = json.parseToJsonElement(body) as? JsonArray
        arr?.mapNotNull { (it as? JsonObject)?.let { o -> tournament(o, balances) } }
            ?.filter { it.id.isNotEmpty() && it.status == "open" }
            ?.sortedBy { t -> runCatching { java.time.OffsetDateTime.parse(t.startsAt).toInstant().toEpochMilli() }.getOrDefault(Long.MAX_VALUE) }
    } catch (e: Exception) { null }

    fun balances(body: String): Map<String, Double> = json.parseToJsonElement(body).jsonArray.mapNotNull {
        val o = it.jsonObject
        val id = str(o["tournament_id"]) ?: return@mapNotNull null
        val b = dbl(o["balance"]) ?: return@mapNotNull null
        id to b
    }.toMap()

    /** Own bets, newest first, with their legs attached (legs come from a second read of bet_legs). */
    fun bets(betsBody: String, legsBody: String): List<ServerBetRow> {
        val legs = json.parseToJsonElement(legsBody).jsonArray.map { it.jsonObject }.groupBy { str(it["bet_id"]) }
        return json.parseToJsonElement(betsBody).jsonArray.map { e ->
            val o = e.jsonObject
            val id = str(o["id"]) ?: ""
            ServerBetRow(
                id = id, tournamentId = str(o["tournament_id"]), status = str(o["status"]) ?: "pending", stake = dbl(o["stake"]),
                odds = dbl(o["odds_at_placement"]) ?: 0.0, payout = dbl(o["payout"]), placedAt = str(o["placed_at"]) ?: "",
                cancelledAt = str(o["cancelled_at"]),
                legs = (legs[id] ?: emptyList()).sortedBy { (it["leg_no"] as? JsonPrimitive)?.intOrNull ?: 0 }.map { l ->
                    ServerBetLeg(
                        legNo = (l["leg_no"] as? JsonPrimitive)?.intOrNull ?: 0, label = str(l["fixture_label"]) ?: "",
                        kickoffIso = str(l["kickoff_at_placement"]), market = str(l["market"]) ?: "", selection = str(l["selection"]) ?: "",
                        line = dbl(l["line"]), odds = dbl(l["odds_at_placement"]) ?: 0.0, result = str(l["result"]),
                    )
                },
            )
        }
    }

    /**
     * A failed database function call. PostgREST answers {"code": <sqlstate>, "message": "<OUR CODE>", "details": "<json text>"}.
     * Returns null when the body is not that shape (then the caller shows a generic line).
     */
    fun error(httpCode: Int, body: String): BetError? = try {
        val o = json.parseToJsonElement(body).jsonObject
        val msg = str(o["message"])?.trim()
        if (msg.isNullOrEmpty()) null else {
            val d = str(o["details"])
            val details = try { d?.let { json.parseToJsonElement(it) as? JsonObject } } catch (e: Exception) { null }
            // The wrapper of the contract (section 1) may one day answer {"error": {"code": ...}}; accept both.
            val nested = o["error"] as? JsonObject
            if (nested != null && str(nested["code"]) != null) BetError(str(nested["code"])!!, nested["details"] as? JsonObject, httpCode)
            else BetError(msg, details, httpCode)
        }
    } catch (e: Exception) { null }
}

/** What a message needs to be specific: the tournament, and the picks of the slip by number. */
data class ErrorContext(
    val tournament: ServerTournament?,
    val legs: List<ServerLeg>,
    val oldOdds: Double? = null,
) {
    fun leg(n: Int?): ServerLeg? = n?.let { legs.getOrNull(it - 1) }
    val tournamentName: String get() = tournament?.name ?: "This tournament"
}

object BetErrors {
    /** Money in bets and tournaments: euros, "€1,250.00". */
    fun num(v: Double): String = String.format(Locale.US, "€%,.2f", v)
    fun odds(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun legName(l: ServerLeg) = "${l.title}: ${l.matchLabel}"

    /** Plain wording for each error code. Wording from COPY.md C5, C7, C14, C24 where it exists; the rest is marked in the handoff. */
    fun text(e: BetError, ctx: ErrorContext): String {
        val t = ctx.tournament
        val tn = ctx.tournamentName
        val leg = ctx.leg(e.int("leg_no"))
        return when (e.code) {
            "ODDS_CHANGED" -> {
                val new = e.newPrice()?.odds
                if (new != null && ctx.oldOdds != null)
                    "The odds changed from ${odds(ctx.oldOdds)} to ${odds(new)}. Check the new price before you place the bet."
                else "The odds changed. Check the new price before you place the bet."
            }
            "ODDS_STALE" -> {
                val fx = e.num("fixture_id")?.toLong()
                val m = ctx.legs.firstOrNull { it.fixtureId == fx }?.matchLabel ?: "A match in your bet"
                "$m has no current bookmaker odds yet, so this pick cannot be placed. Odds are fetched once a day for matches in the " +
                    "next 3 days. Remove the pick or try again later."
            }
            "TOURNAMENT_NOT_OPEN", "TOURNAMENT_CLOSED", "TOURNAMENT_ENDED" -> "$tn has ended. Bets can no longer be placed in it."
            "FIXTURE_STARTED" -> leg?.let { "${it.matchLabel} has started. That pick was removed." } ?: "A match in your bet has started. Remove that pick."
            "MARKET_NOT_ALLOWED" -> "$tn does not allow ${leg?.title ?: "that market"}. Remove this pick or choose another tournament."
            "COMPETITION_NOT_ALLOWED" -> "${leg?.matchLabel ?: "That match"} is in a competition that is not part of $tn. Remove this pick or choose another tournament."
            "FIXTURE_OUTSIDE_TOURNAMENT" -> "${leg?.matchLabel ?: "That match"} is played outside the dates of $tn. Remove this pick or choose another tournament."
            "INSUFFICIENT_BALANCE" -> "Your balance in $tn is ${e.num("balance")?.let { num(it) } ?: "lower than the stake"}. Lower the stake."
            "STAKE_BELOW_MINIMUM" -> {
                val min = e.num("min_stake")?.let { num(it) } ?: "the minimum"
                if (t?.minStakeShare != null && t.stakeThreshold != null)
                    "Stake at least $min. $tn's rule is ${Math.round(t.minStakeShare * 100)}% of your balance until your balance is above ${num(t.stakeThreshold)}."
                else "Stake at least $min."
            }
            "INVALID_STAKE" -> "Enter a stake above 0."
            "TOO_MANY_LEGS" -> "A bet can have at most ${e.int("max_legs") ?: 20} picks. Remove one to add another."
            "NO_LEGS" -> "Add at least one pick."
            "DUPLICATE_LEG" -> "The same pick is in your bet twice. Remove one."
            "CONTRADICTORY_LEGS" -> {
                val nos = (e.details?.get("leg_nos") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: emptyList()
                val a = ctx.leg(nos.getOrNull(0)); val b = ctx.leg(nos.getOrNull(1))
                if (a != null && b != null)
                    "\"${a.title}\" and \"${b.title}\" in ${a.matchLabel} cannot both happen. Keep one of them."
                else "Two picks in the same match cannot both happen. Keep one of them."
            }
            "MARKET_UNAVAILABLE" -> "${leg?.let { legName(it) } ?: "That pick"} has no price yet. Remove it or try again later."
            "NOT_FOUND" -> if (t != null) "$tn could not be found, or you are not a member of it." else "That match could not be found."
            "NOT_SIGNED_IN" -> "Sign in to place a bet."
            "INVALID_REQUEST" -> "That bet could not be read. Nothing was placed."
            "BET_LOCKED" -> "This bet has locked because its first match has started. It can no longer be cancelled. Your stake stays placed."
            "INVITE_NOT_FOUND" -> "No tournament matches that code. Check it and try again."
            "TERMS_REQUIRED" -> "Confirm your age and accept the terms first."
            "RATE_LIMITED" -> "Too many tries. Wait a while and try again."
            "INVITE_USED_UP" -> "That code has been used up. Ask for a new one."
            "TOURNAMENT_FULL" -> "That tournament is full."
            else -> "Something went wrong (${e.code}). Nothing was placed."
        }
    }

    /**
     * What the stake field can check at once (FLOWS 9.1 step 2). Limits come from price_builder, so these are the server's
     * numbers; the server still checks again on place_bet. Null = nothing to say.
     */
    fun stakeProblem(stake: Double?, limits: StakeLimits?, t: ServerTournament?): String? {
        if (stake == null || stake <= 0.0) return "Enter a stake above 0."
        if (t == null || limits == null) return null
        if (stake > limits.balance + 1e-9) return "Your balance in ${t.name} is ${num(limits.balance)}. Lower the stake."
        if (limits.minStake > 0.01 && stake + 1e-9 < limits.minStake) {
            return if (t.minStakeShare != null && t.stakeThreshold != null)
                "Stake at least ${num(limits.minStake)}. ${t.name}'s rule is ${Math.round(t.minStakeShare * 100)}% of your balance until your balance is above ${num(t.stakeThreshold)}."
            else "Stake at least ${num(limits.minStake)}."
        }
        return null
    }

    /**
     * Quick stake buttons. In a tournament with limits: the minimum the rule asks for, then a quarter, half, three quarters and all of the balance
     * (whole euros, never below the minimum or above the balance). Otherwise 10, 25, 50, 100.
     */
    fun stakeChips(limits: StakeLimits?, inTournament: Boolean): List<Double> {
        if (!inTournament || limits == null) return listOf(10.0, 25.0, 50.0, 100.0)
        val bal = limits.balance
        if (bal <= 0.0) return emptyList()
        val min = if (limits.minStake > 0.01) Math.ceil(limits.minStake * 100) / 100 else 0.0
        val out = ArrayList<Double>()
        if (min > 0) out.add(min)
        for (f in listOf(0.25, 0.5, 0.75, 1.0)) {
            val v = if (f == 1.0) Math.floor(bal * 100) / 100 else Math.ceil(bal * f)
            if (v >= min && v <= bal + 1e-9 && v > 0 && out.none { Math.abs(it - v) < 0.005 }) out.add(v)
        }
        return out.sorted().take(4)
    }

    /** "€10" for whole amounts, "€12.50" otherwise. */
    fun chip(v: Double): String = if (v == Math.floor(v)) String.format(Locale.US, "€%,.0f", v) else String.format(Locale.US, "€%,.2f", v)

    /** What goes into the stake field for a chip: plain digits, no symbol or grouping. */
    fun field(v: Double): String = if (v == Math.floor(v)) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.2f", v)

    /** Parses what the user typed into the stake field. At most two decimals, above 0. */
    fun parseStake(text: String): Double? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (v <= 0.0 || v > 1_000_000_000.0) return null
        return Math.round(v * 100) / 100.0
    }

    /** The error codes that mean the slip itself must change before it can be placed. */
    fun removesLeg(e: BetError): Boolean = e.code == "FIXTURE_STARTED" && e.int("leg_no") != null
}
