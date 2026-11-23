package com.rk.betanalyst.v2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BetApiTest {
    private fun leg(fx: Long, market: String, sel: String, line: Double? = null, title: String = "t", label: String = "H v A") =
        ServerLeg("k$fx$market$sel", fx, label, "2026-11-20T19:00:00Z", title, market, sel, line, 2.0)

    private val legs = listOf(leg(101, "match_result", "1", title = "Home win"), leg(101, "btts", "yes", title = "Both teams to score"),
        leg(102, "total_goals", "over", 2.5, "Over 2.5 goals", "X v Y"))

    @Test fun priceBuilderBodyHasOnlyIdsAndNames() {
        val o = Json.parseToJsonElement(BetRequests.priceBuilder(legs, "t-1")).jsonObject
        assertEquals("t-1", o["p_tournament_id"]!!.jsonPrimitive.content)
        val l = o["p_legs"]!!.jsonArray
        assertEquals(3, l.size)
        assertEquals("101", l[0].jsonObject["fixture_id"]!!.jsonPrimitive.content)
        assertEquals("2.5", l[2].jsonObject["line"]!!.jsonPrimitive.content)
        assertFalse(l[0].jsonObject.containsKey("line"))
        // nothing but the five leg fields can leave the phone: no odds, no probability
        l.forEach { assertTrue(it.jsonObject.keys.all { k -> k in setOf("fixture_id", "market", "selection", "line") }) }
    }

    @Test fun practiceBodyHasNullTournament() {
        val o = Json.parseToJsonElement(BetRequests.priceBuilder(legs.take(1), null)).jsonObject
        assertEquals("null", o["p_tournament_id"]!!.toString())
    }

    @Test fun placeBodyCarriesRequestIdStakeAndExpectedOdds() {
        val o = Json.parseToJsonElement(BetRequests.placeBet("11111111-1111-1111-1111-111111111111", null, legs.take(1), 25.0, 4.625)).jsonObject
        assertEquals("11111111-1111-1111-1111-111111111111", o["p_client_request_id"]!!.jsonPrimitive.content)
        assertEquals("25.00", o["p_stake"]!!.jsonPrimitive.content)
        assertEquals("4.6250", o["p_expected_odds"]!!.jsonPrimitive.content)
        assertEquals(setOf("p_client_request_id", "p_tournament_id", "p_legs", "p_stake", "p_expected_odds"), o.keys)
    }

    @Test fun stakeIsRoundedToTwoDecimals() {
        val o = Json.parseToJsonElement(BetRequests.placeBet("i", "t", legs.take(1), 10.1, 2.0)).jsonObject
        assertEquals("10.10", o["p_stake"]!!.jsonPrimitive.content)
    }

    @Test fun cancelAndJoinBodies() {
        assertEquals("""{"p_bet_id":"b"}""", BetRequests.cancelBet("b"))
        assertEquals("""{"p_code":"ABC123"}""", BetRequests.joinTournament("  ABC123 "))
    }

    private val priceJson = """{"price":{"legs":[{"leg_no":1,"odds":2.1,"pricing_source":"bookmaker"},{"leg_no":2,"odds":1.9,"pricing_source":"model"}],
        "groups":[],"combined_probability":0.2,"uncapped_odds":4.2,"odds":4.2,"odds_capped":false,"odds_cap":500},
        "stake_limits":{"balance":800.00,"min_stake":400.00,"max_stake":800.00}}"""

    @Test fun parsesPriceAndLimits() {
        val p = BetParsers.priceBuilder(priceJson)
        assertEquals(4.2, p.odds, 1e-9)
        assertFalse(p.capped)
        assertEquals(2, p.legs.size)
        assertEquals("model", p.legs[1].source)
        assertEquals(400.0, p.limits!!.minStake, 1e-9)
    }

    @Test fun practicePriceHasNoLimits() {
        val p = BetParsers.priceBuilder("""{"price":{"legs":[],"odds":3.0,"uncapped_odds":3.0,"odds_capped":false,"odds_cap":500},"stake_limits":null}""")
        assertNull(p.limits)
    }

    @Test fun parsesPlaceResultAndReplay() {
        val r = BetParsers.place("""{"bet_id":"b1","status":"pending","odds":4.2,"stake":25.00,"balance":775.00,"replayed":false}""")
        assertEquals("b1", r.betId); assertEquals(775.0, r.balance!!, 1e-9); assertFalse(r.replayed)
        val again = BetParsers.place("""{"bet_id":"b1","status":"pending","odds":4.2,"stake":25.00,"balance":null,"replayed":true}""")
        assertTrue(again.replayed); assertNull(again.balance)
    }

    @Test fun parsesCancelRow() {
        val c = BetParsers.cancel("""[{"bet_id":"b1","status":"cancelled","refunded":25.00,"balance":800.00,"already_cancelled":false}]""")
        assertEquals(25.0, c.refunded!!, 1e-9); assertFalse(c.alreadyCancelled)
        val p = BetParsers.cancel("""[{"bet_id":"b2","status":"cancelled","refunded":null,"balance":null,"already_cancelled":false}]""")
        assertNull(p.refunded)
    }

    @Test fun parsesTournamentsWithBalances() {
        val body = """[{"id":"t1","name":"Friends Cup","starts_at":"2026-11-01T00:00:00Z","ends_at":"2026-12-01T00:00:00Z","starting_balance":1000.00,
            "allowed_markets":["match_result","btts"],"staking_rule":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":100.00,"odds_cap":500,"status":"open"}]"""
        val bal = BetParsers.balances("""[{"tournament_id":"t1","user_id":"u","balance":800.00}]""")
        val t = BetParsers.tournaments(body, bal).single()
        assertEquals(800.0, t.balance!!, 1e-9)
        assertEquals(listOf("match_result", "btts"), t.allowedMarkets)
        assertEquals(0.5, t.minStakeShare!!, 1e-9)
    }

    @Test fun listMyTournamentsRowsGiveMemberCountAndTheObjectStakingRule() {
        val body = """[
          {"id":"t2","creator_id":"u1","name":"Winter Cup","starts_at":"2026-12-01T00:00:00+00:00","ends_at":"2027-01-01T00:00:00+00:00","status":"open",
           "starting_balance":1000.00,"allowed_markets":["match_result","btts"],"competition_ids":[3,7],
           "staking_rule":{"type":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":2000.00},"odds_cap":500,
           "prizes":[],"member_count":12,"created_at":"2026-11-01T00:00:00+00:00","closed_at":null,"my_role":"creator","joined_at":"2026-11-01T00:00:00+00:00","my_final_rank":null},
          {"id":"t1","creator_id":"u2","name":"Friends Cup","starts_at":"2026-11-01T00:00:00+00:00","ends_at":"2026-12-01T00:00:00+00:00","status":"open",
           "starting_balance":500,"allowed_markets":["match_result"],"staking_rule":{"type":"none"},"odds_cap":100,"member_count":1,"my_role":"member"},
          {"id":"t0","name":"Old Cup","starts_at":"2026-01-01T00:00:00+00:00","ends_at":"2026-02-01T00:00:00+00:00","status":"closed","member_count":4,"my_final_rank":2}
        ]"""
        val list = BetParsers.myTournaments(body, mapOf("t1" to 480.0))!!
        assertEquals(listOf("t1", "t2"), list.map { it.id })          // closed one dropped, earliest start first
        assertEquals(1, list[0].memberCount); assertEquals(12, list[1].memberCount)
        assertEquals("none", list[0].stakingRule); assertNull(list[0].minStakeShare)
        assertEquals("min_share_until_threshold", list[1].stakingRule)
        assertEquals(0.5, list[1].minStakeShare!!, 1e-9); assertEquals(2000.0, list[1].stakeThreshold!!, 1e-9)
        assertEquals(480.0, list[0].balance!!, 0.0); assertNull(list[1].balance)
        assertEquals("u1", list[1].creatorId)
        assertEquals("12 members", DeclutterText.members(list[1].memberCount)); assertEquals("1 member", DeclutterText.members(list[0].memberCount))
    }

    @Test fun listMyTournamentsEmptyMissingFieldsAndBadBodies() {
        assertEquals(emptyList<ServerTournament>(), BetParsers.myTournaments("[]"))
        // missing fields: defaults, no member count (no "N members" text), no crash
        val t = BetParsers.myTournaments("""[{"id":"x"}]""")!!.single()
        assertNull(t.memberCount); assertEquals("Tournament", t.name); assertEquals("open", t.status); assertEquals("none", t.stakingRule)
        assertEquals(500.0, t.oddsCap, 0.0); assertNull(DeclutterText.members(t.memberCount))
        // an element without an id, a non-object element and a negative or text count are dropped or ignored
        val l = BetParsers.myTournaments("""[{"name":"no id"}, 5, {"id":"y","member_count":-3}, {"id":"z","member_count":"many"}]""")!!
        assertEquals(listOf("y", "z"), l.map { it.id }); assertNull(l[0].memberCount); assertNull(l[1].memberCount)
        // not an array (an error object, empty text, garbage): null so the caller falls back to the plain read
        assertNull(BetParsers.myTournaments("""{"code":"P0001","message":"NOT_SIGNED_IN"}"""))
        assertNull(BetParsers.myTournaments("")); assertNull(BetParsers.myTournaments("<html>"))
    }

    @Test fun parsesBetsWithLegsInOrder() {
        val bets = """[{"id":"b1","tournament_id":null,"status":"pending","stake":10.00,"odds_at_placement":4.2,"payout":null,"placed_at":"2026-11-17T10:00:00Z","cancelled_at":null}]"""
        val legs = """[{"bet_id":"b1","leg_no":2,"fixture_label":"X v Y","kickoff_at_placement":"2026-11-20T20:00:00Z","market":"btts","selection":"yes","line":null,"odds_at_placement":1.9,"result":null},
            {"bet_id":"b1","leg_no":1,"fixture_label":"H v A","kickoff_at_placement":"2026-11-20T19:00:00Z","market":"match_result","selection":"1","line":null,"odds_at_placement":2.1,"result":null}]"""
        val b = BetParsers.bets(bets, legs).single()
        assertNull(b.tournamentId)
        assertEquals(listOf(1, 2), b.legs.map { it.legNo })
        assertEquals("2026-11-20T19:00:00Z", b.earliestKickoff)
    }

    // ---- errors ----
    private fun err(code: String, details: String? = null) = BetParsers.error(409, buildString {
        append("""{"code":"23001","message":"$code","details":""")
        append(if (details == null) "null" else Json.encodeToString(kotlinx.serialization.serializer<String>(), details))
        append(""","hint":null}""")
    })!!

    @Test fun errorCodeIsTheMessageAndDetailsAreParsed() {
        val e = err("FIXTURE_STARTED", """{"leg_no":2,"fixture_id":102}""")
        assertEquals("FIXTURE_STARTED", e.code); assertEquals(2, e.int("leg_no"))
        assertNull(BetParsers.error(500, "<html>"))
        assertNull(BetParsers.error(500, """{"message":""}"""))
    }

    private val t = ServerTournament("t", "Friends Cup", "", "", 1000.0, listOf("match_result"), "min_share_until_threshold", 0.5, 100.0, 500.0, "open", 800.0)
    private val ctx = ErrorContext(t, legs, oldOdds = 4.0)

    @Test fun oddsChangedShowsOldAndNew() {
        val e = err("ODDS_CHANGED", """{"price":{"odds":4.5,"uncapped_odds":4.5,"odds_capped":false,"odds_cap":500,"legs":[]}}""")
        assertEquals(4.5, e.newPrice()!!.odds, 1e-9)
        assertEquals("The odds changed from 4.00 to 4.50. Check the new price before you place the bet.", BetErrors.text(e, ctx))
    }

    @Test fun roundOfCopyWording() {
        assertEquals("Friends Cup has ended. Bets can no longer be placed in it.", BetErrors.text(err("TOURNAMENT_NOT_OPEN"), ctx))
        assertEquals("Friends Cup has ended. Bets can no longer be placed in it.", BetErrors.text(err("TOURNAMENT_CLOSED"), ctx))
        assertEquals("Your balance in Friends Cup is €80.00. Lower the stake.", BetErrors.text(err("INSUFFICIENT_BALANCE", """{"balance":80}"""), ctx))
        assertEquals("Stake at least €400.00. Friends Cup's rule is 50% of your balance until your balance is above €100.00.",
            BetErrors.text(err("STAKE_BELOW_MINIMUM", """{"min_stake":400,"balance":800}"""), ctx))
        assertEquals("Enter a stake above 0.", BetErrors.text(err("INVALID_STAKE"), ctx))
        assertEquals("A bet can have at most 20 picks. Remove one to add another.", BetErrors.text(err("TOO_MANY_LEGS", """{"max_legs":20}"""), ctx))
        assertEquals("No tournament matches that code. Check it and try again.", BetErrors.text(err("INVITE_NOT_FOUND"), ctx))
    }

    @Test fun legSpecificMessagesUseTheLegNumber() {
        assertEquals("X v Y has started. That pick was removed.", BetErrors.text(err("FIXTURE_STARTED", """{"leg_no":3}"""), ctx))
        assertTrue(BetErrors.removesLeg(err("FIXTURE_STARTED", """{"leg_no":3}""")))
        assertFalse(BetErrors.removesLeg(err("FIXTURE_STARTED")))
        assertEquals("Friends Cup does not allow Over 2.5 goals. Remove this pick or choose another tournament.",
            BetErrors.text(err("MARKET_NOT_ALLOWED", """{"leg_no":3}"""), ctx))
        assertEquals("\"Home win\" and \"Both teams to score\" in H v A cannot both happen. Keep one of them.",
            BetErrors.text(err("CONTRADICTORY_LEGS", """{"leg_nos":[1,2],"fixture_id":101}"""), ctx))
    }

    @Test fun lockedAndUnknownCodes() {
        assertTrue(BetErrors.text(err("BET_LOCKED"), ctx).startsWith("This bet has locked because its first match has started."))
        val u = BetErrors.text(err("SOMETHING_NEW"), ctx)
        assertTrue(u.contains("SOMETHING_NEW")); assertTrue(u.contains("Nothing was placed"))
    }

    @Test fun noMessageUsesBannedWords() {
        val codes = listOf("ODDS_CHANGED", "ODDS_STALE", "TOURNAMENT_NOT_OPEN", "FIXTURE_STARTED", "MARKET_NOT_ALLOWED", "COMPETITION_NOT_ALLOWED",
            "FIXTURE_OUTSIDE_TOURNAMENT", "INSUFFICIENT_BALANCE", "STAKE_BELOW_MINIMUM", "INVALID_STAKE", "TOO_MANY_LEGS", "NO_LEGS", "DUPLICATE_LEG",
            "CONTRADICTORY_LEGS", "MARKET_UNAVAILABLE", "NOT_FOUND", "NOT_SIGNED_IN", "INVALID_REQUEST", "BET_LOCKED", "INVITE_NOT_FOUND", "INVITE_USED_UP", "TOURNAMENT_FULL")
        codes.forEach { c ->
            val s = BetErrors.text(err(c, """{"leg_no":1}"""), ctx).lowercase()
            assertTrue(c, !s.contains("value") && !s.contains("edge") && !s.contains("bet on"))
            assertNotNull(s)
        }
    }
}

class StakeChecksTest {
    private val t = ServerTournament("t", "Friends Cup", "", "", 1000.0, listOf("match_result"), "min_share_until_threshold", 0.5, 100.0, 500.0, "open", 80.0)
    private val lim = StakeLimits(80.0, 40.0, 80.0)

    @org.junit.Test fun stakeRules() {
        org.junit.Assert.assertEquals("Enter a stake above 0.", BetErrors.stakeProblem(null, lim, t))
        org.junit.Assert.assertEquals("Enter a stake above 0.", BetErrors.stakeProblem(0.0, null, null))
        org.junit.Assert.assertEquals("Your balance in Friends Cup is €80.00. Lower the stake.", BetErrors.stakeProblem(100.0, lim, t))
        org.junit.Assert.assertTrue(BetErrors.stakeProblem(10.0, lim, t)!!.startsWith("Stake at least €40.00."))
        org.junit.Assert.assertNull(BetErrors.stakeProblem(50.0, lim, t))
        org.junit.Assert.assertNull(BetErrors.stakeProblem(5.0, null, null)) // practice: any stake above 0
    }

    @org.junit.Test fun parseStake() {
        org.junit.Assert.assertEquals(12.5, BetErrors.parseStake(" 12,5 ")!!, 1e-9)
        org.junit.Assert.assertEquals(10.12, BetErrors.parseStake("10.123")!!, 1e-9)
        org.junit.Assert.assertNull(BetErrors.parseStake(""))
        org.junit.Assert.assertNull(BetErrors.parseStake("-3"))
        org.junit.Assert.assertNull(BetErrors.parseStake("abc"))
    }
}
