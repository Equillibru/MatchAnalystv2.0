package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TournamentFeedTest {
    private val now = java.time.OffsetDateTime.parse("2026-11-23T12:00:00Z").toInstant().toEpochMilli()

    private val bets = """[
      {"id":"b1","user_id":"u2","status":"pending","stake":"250.00","odds_at_placement":"2.1500","payout":null,"placed_at":"2026-11-23T10:00:00Z"},
      {"id":"b2","user_id":"me","status":"won","stake":100,"odds_at_placement":1.5,"payout":150,"placed_at":"2026-11-22T10:00:00Z"}
    ]"""
    private val legs = """[
      {"bet_id":"b1","leg_no":2,"fixture_id":12,"fixture_label":"KV Mechelen v Club Brugge KV","kickoff_at_placement":"2026-11-28T19:45:00Z","market":"match_result","selection":"2","line":null,"odds_at_placement":1.38,"result":"pending"},
      {"bet_id":"b1","leg_no":1,"fixture_id":11,"fixture_label":"Tottenham Hotspur FC v Ipswich Town FC","kickoff_at_placement":"2026-11-20T15:00:00Z","market":"total_goals","selection":"over","line":2.5,"odds_at_placement":1.9,"result":"won"},
      {"bet_id":"b2","leg_no":1,"fixture_id":13,"fixture_label":"A v B","kickoff_at_placement":"2026-11-22T15:00:00Z","market":"double_chance","selection":"1X","line":null,"odds_at_placement":1.5,"result":"won"}
    ]"""
    private val names = TournamentFeed.parseNames("""[{"rank":1,"user_id":"u2","display_name":"Rares"},{"rank":2,"user_id":"me","display_name":"Me"}]""")
    private val feed = TournamentFeed.parse(bets, legs, names, "me")

    @Test fun parsesBetsLegsAndNames() {
        assertEquals(listOf("b1", "b2"), feed.map { it.id })
        assertEquals("Rares", feed[0].name); assertEquals("You", feed[1].name)
        assertEquals(250.0, feed[0].stake!!, 1e-9)
        assertEquals(listOf(1, 2), feed[0].legs.map { it.legNo })
    }

    @Test fun titlesReadLikeTheMatchScreen() {
        assertEquals("Over 2.5 goals", TournamentFeed.title(feed[0].legs[0]))
        assertEquals("Club Brugge KV to win", TournamentFeed.title(feed[0].legs[1]))
        assertEquals("A or draw", TournamentFeed.title(feed[1].legs[0]))
    }

    @Test fun onlyOthersOpenBetsCanBeCopiedAndOnlyTheirOpenLegs() {
        assertTrue(TournamentFeed.canCopy(feed[0], now))
        assertFalse(TournamentFeed.canCopy(feed[1], now)) // mine, and settled
        assertEquals(listOf(12L), TournamentFeed.openLegs(feed[0], now).map { it.fixtureId })
    }

    @Test fun copiedLegUsesTheSameKeyAsTheMatchScreen() {
        val l = TournamentFeed.toServerLeg(feed[0].legs[0])
        assertEquals("11:total_goals:over:2.5", l.key)
        assertEquals("Tottenham Hotspur FC", l.homeName)
        assertEquals("12:match_result:2:", TournamentFeed.toServerLeg(feed[0].legs[1]).key)
    }

    @Test fun stakeChipsFollowTheTournamentMinimum() {
        assertEquals(listOf(10.0, 25.0, 50.0, 100.0), BetErrors.stakeChips(null, false))
        assertEquals(listOf(500.0, 750.0, 1000.0), BetErrors.stakeChips(StakeLimits(1000.0, 500.0, 1000.0), true))
        assertEquals(listOf(250.0, 500.0, 750.0, 1000.0), BetErrors.stakeChips(StakeLimits(1000.0, 0.0, 1000.0), true))
        assertEquals("€1,000", BetErrors.chip(1000.0)); assertEquals("1000", BetErrors.field(1000.0))
        assertEquals("€1,250.00", BetErrors.num(1250.0))
    }
}
