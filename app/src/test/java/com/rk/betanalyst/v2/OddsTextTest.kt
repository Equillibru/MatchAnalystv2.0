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
import java.time.Instant
import java.time.ZoneId

class OddsTextTest {
    private val utc = ZoneId.of("UTC")
    private val now = Instant.parse("2026-11-20T12:00:00Z").toEpochMilli()
    private fun odds(h: Double? = 1.85, d: Double? = 3.6, a: Double? = 4.2, seen: String? = "2026-11-20T10:00:00+00:00") =
        ServerOdds(h, d, a, 1.9, 1.95, fetchedAt = seen, lastSeenAt = seen)
    private fun fx(o: ServerOdds?, comp: ServerCompetition? = ServerCompetition("Premier League", "PL", "soccer_epl", "in"), ko: String = "2026-11-21T15:00:00+00:00") =
        FixtureWithForecast(1, ko, "Premier League", "Arsenal", "Chelsea", SharedForecast(1, "blend", 0.5, 0.3, 0.2, 0.61, 0.55), comp, null, o)

    @Test fun quoteIsTwoDecimalsAndOnlyAboveOne() {
        assertEquals("1.85", OddsText.quote(1.85))
        assertEquals("4.00", OddsText.quote(4.0))
        assertEquals("1.01", OddsText.quote(1.01))
        listOf(null, 1.0, 0.0, -2.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { assertNull("$it", OddsText.quote(it)) }
    }

    @Test fun missingQuoteSaysSoNeverADash() {
        assertEquals("No quote yet", OddsText.tile(null))
        assertEquals("No quote yet", MarketRows.oddsText(null))
        assertEquals("2.10", MarketRows.oddsText(2.1))
        assertEquals("Odds No quote yet", OddsText.oneLine(now, null))
        OddsText.allStrings.forEach { assertFalse(it, it.trim() == "-") }
    }

    @Test fun ownerExampleLine() {
        // "Odds 1.85 · 3.60 · 4.20, 2 h ago"
        assertEquals("Odds 1.85 · 3.60 · 4.20, 2 h ago", OddsText.oneLine(now, odds()))
        assertEquals(Triple("1.85", "3.60", "4.20"), OddsText.stripCells(odds()))
    }

    @Test fun oneMissingCellReadsNaAndNoneMeansNoQuote() {
        assertEquals(Triple("1.85", "n/a", "4.20"), OddsText.stripCells(odds(d = null)))
        assertEquals(Triple("n/a", "n/a", "4.20"), OddsText.stripCells(odds(h = 1.0, d = Double.NaN)))
        assertNull(OddsText.stripCells(odds(null, null, null)))
        assertNull(OddsText.stripCells(null))
        // goal-line prices alone do not make a "Home / Draw / Away" line
        assertNull(OddsText.stripCells(ServerOdds(null, null, null, 1.9, 1.95)))
    }

    @Test fun agePhrases() {
        fun at(iso: String) = OddsText.ago(now, odds(seen = iso))
        assertEquals("just now", at("2026-11-20T12:00:00+00:00"))
        assertEquals("just now", at("2026-11-20T12:05:00+00:00")) // clock a little ahead: never negative
        assertEquals("25 min ago", at("2026-11-20T11:35:00+00:00"))
        assertEquals("2 h ago", at("2026-11-20T10:00:00+00:00"))
        assertEquals("30 h ago", at("2026-11-19T06:00:00+00:00"))
        assertEquals("3 days ago", at("2026-11-17T12:00:00+00:00"))
        assertNull(OddsText.ago(now, ServerOdds(1.5, 3.0, 5.0, null, null)))
        assertNull(OddsText.ago(now, null))
        // last_seen_at wins over fetched_at: the price was confirmed again later
        assertEquals("1 h ago", OddsText.ago(now, ServerOdds(1.5, 3.0, 5.0, null, null, fetchedAt = "2026-11-19T00:00:00+00:00", lastSeenAt = "2026-11-20T11:00:00+00:00")))
    }

    @Test fun asOfClockTimeTodayAndOtherDays() {
        assertEquals("as of 10:00", OddsText.asOf(now, odds(), utc))
        assertEquals("as of Thu 09:30", OddsText.asOf(now, odds(seen = "2026-11-19T09:30:00+00:00"), utc))
        assertNull(OddsText.asOf(now, null, utc))
        assertEquals("Odds as of 10:00 (2 h ago)", OddsText.detailAge(now, odds(), utc))
        assertEquals("Odds as of Thu 06:00 (3 days ago). They may have changed.",
            OddsText.detailAge(Instant.parse("2026-11-22T06:00:00Z").toEpochMilli(), odds(seen = "2026-11-19T06:00:00+00:00"), utc))
        assertFalse(OddsText.isStale(now, odds()))
        assertTrue(OddsText.isStale(now, odds(seen = "2026-11-18T12:00:00+00:00")))
    }

    @Test fun spokenLine() {
        assertEquals("Odds: home 1.85, draw 3.60, away 4.20, 2 h ago", OddsText.spoken(now, odds()))
        assertEquals("Odds: home 1.85, draw not available, away 4.20, 2 h ago", OddsText.spoken(now, odds(d = null)))
        assertEquals("Odds: no quote yet", OddsText.spoken(now, null))
    }

    @Test fun reasonWhenQuotesAreMissing() {
        // a failed read is said first
        assertTrue(OddsText.missingReason(fx(null), now, readFailed = true).startsWith("Odds could not be loaded"))
        // a competition without an odds source
        assertEquals("Odds are not available for this competition.", OddsText.missingReason(fx(null, ServerCompetition("Romania", null, null, "out")), now, false))
        // kickoff more than 48 hours away: the server has not looked yet
        assertEquals("Odds are usually added about two days before kickoff.", OddsText.missingReason(fx(null, ko = "2026-11-25T15:00:00+00:00"), now, false))
        // inside the window and still nothing stored
        assertTrue(OddsText.missingReason(fx(null), now, false).startsWith("No bookmaker odds are stored for this match yet."))
        // unknown competition info: no claim about it
        assertTrue(OddsText.missingReason(fx(null, comp = null), now, false).startsWith("No bookmaker odds are stored"))
    }

    @Test fun marketTilesShowQuoteOrNoQuoteWithTheSharedChance() {
        val withOdds = MarketRows.of(fx(odds()))
        val home = withOdds.first { it.key == "1" }
        assertEquals("1.85", OddsText.tile(home.odds)); assertEquals("Shared 50%", OddsText.sharedChance(home.probability))
        val btts = withOdds.first { it.key == "btts" }
        assertNull(btts.odds); assertEquals("No quote yet", OddsText.tile(btts.odds))
        assertEquals(OddsText.MARKET_NOT_QUOTED, OddsText.tileReason(btts, fx(odds()), now, false))
        assertNull(OddsText.tileReason(home, fx(odds()), now, false))
        // a match with no odds at all: every tile says No quote yet and the reason is the match reason
        val none = MarketRows.of(fx(null))
        assertTrue(none.all { it.odds == null && OddsText.tile(it.odds) == "No quote yet" })
        assertTrue(OddsText.tileReason(none[0], fx(null), now, false)!!.startsWith("No bookmaker odds"))
        assertNull(OddsText.sharedChance(null)); assertNull(OddsText.sharedChance(Double.NaN))
    }

    @Test fun combinedQuoteOnlyForLegsInDifferentMatchesWithQuotes() {
        fun leg(f: Long, o: Double) = ServerLeg("$f:$o", f, "A v B", "2026-11-21T15:00:00+00:00", "t", "match_result", "1", null, o)
        assertEquals(1.85 * 2.0, OddsText.combinedPreview(listOf(leg(1, 1.85), leg(2, 2.0)))!!, 1e-9)
        assertNull(OddsText.combinedPreview(emptyList()))
        assertNull(OddsText.combinedPreview(listOf(leg(1, 1.85), leg(1, 2.0))))   // same match: the server prices them together
        assertNull(OddsText.combinedPreview(listOf(leg(1, 1.85), leg(2, 0.0))))   // no quote: nothing is made up
        assertEquals("1.85", OddsText.legQuote(1.85)); assertNull(OddsText.legQuote(0.0))
    }

    @Test fun odds_rows_of_the_market_series_are_read() {
        val body = """[
          {"fixture_id":5,"fetched_at":"2026-11-20T09:00:00+00:00","last_seen_at":"2026-11-20T11:00:00+00:00",
           "prices":{"match_result":{"1":2.1,"X":3.4,"2":3.6},"total_goals":{"2.5":{"over":1.85,"under":1.95}}}},
          {"fixture_id":5,"fetched_at":"2026-11-19T09:00:00+00:00","last_seen_at":"2026-11-19T09:00:00+00:00",
           "prices":{"match_result":{"1":9.0,"X":9.0,"2":9.0}}},
          {"fixture_id":6,"fetched_at":"2026-11-20T09:00:00+00:00","last_seen_at":"2026-11-20T09:00:00+00:00","prices":{}},
          {"fixture_id":7,"fetched_at":"2026-11-20T09:00:00+00:00","last_seen_at":"2026-11-20T09:00:00+00:00","prices":{"total_goals":{"2.5":{"over":1.7,"under":2.1}}}}
        ]"""
        val m = SupabaseParsers.parseMarketOdds(body)
        assertEquals(2.1, m[5L]!!.home!!, 0.0); assertEquals(3.6, m[5L]!!.away!!, 0.0); assertEquals(1.85, m[5L]!!.over25!!, 0.0)
        assertEquals("2026-11-20T11:00:00+00:00", m[5L]!!.lastSeenAt) // the newest row wins (rows come newest first)
        assertNotNull(m[6L])             // an empty price object parses to a row with no prices: shown as No quote yet
        assertNull(m[6L]!!.home)
        assertNull(OddsText.stripCells(m[6L])); assertNull(OddsText.stripCells(m[7L]))
        // the odds are attached to the fixture and reach the market tiles
        val fx = """[{"id":5,"kickoff_at":"2026-11-21T19:45:00+00:00","competition":{"name":"PL"},"home":{"name":"A"},"away":{"name":"B"}}]"""
        val fc = """[{"fixture_id":5,"basis":"blend","market_probabilities":{"match_result":{"1":0.5,"X":0.25,"2":0.25},"total_goals":{"2.5":{"over":0.55,"under":0.45}},"btts":{"yes":0.6,"no":0.4},"double_chance":{"1X":0.75,"X2":0.5,"12":0.75}}}]"""
        val f = SupabaseParsers.parseFixtures(fx, fc, m).single()
        val rows = MarketRows.of(f)
        assertEquals(2.1, rows.first { it.key == "1" }.odds!!, 0.0)
        assertEquals(1.85, rows.first { it.key == "o25" }.odds!!, 0.0)
        assertNull(rows.first { it.key == "1X" }.odds)
        assertEquals(0.45, f.forecast!!.under25!!, 1e-9); assertEquals(0.75, f.forecast!!.dc1X!!, 1e-9)
    }

    private val fxBody = """[{"id":5,"kickoff_at":"2026-11-21T19:45:00+00:00","competition":{"name":"PL"},"home":{"name":"A"},"away":{"name":"B"}}]"""
    private val fcBody = """[{"fixture_id":5,"basis":"blend","market_probabilities":{"match_result":{"1":0.5,"X":0.25,"2":0.25},"total_goals":{"2.5":{"over":0.55,"under":0.45}},"btts":{"yes":0.6,"no":0.4},"double_chance":{"1X":0.75,"X2":0.5,"12":0.75}}}]"""

    @Test fun doubleChanceAndBttsQuotesFromTheContractRowShowAndBecomeLegs() {
        val body = """[{"fixture_id":5,"fetched_at":"2026-11-20T09:00:00+00:00","last_seen_at":"2026-11-20T11:00:00+00:00","prices":{
          "match_result":{"1":2.60,"X":3.70,"2":2.60},"double_chance":{"1X":1.50,"12":1.30,"X2":1.55},"btts":{"yes":1.80,"no":2.00},
          "total_goals":{"0.5":{"over":1.07,"under":8.5},"2.5":{"over":1.85,"under":2.02},"4.5":{"over":6.0,"under":1.1}}}}]"""
        val o = SupabaseParsers.parseMarketOdds(body)[5L]!!
        assertEquals(1.50, o.dc1X!!, 0.0); assertEquals(1.30, o.dc12!!, 0.0); assertEquals(1.55, o.dcX2!!, 0.0)
        assertEquals(1.80, o.bttsYes!!, 0.0); assertEquals(2.00, o.bttsNo!!, 0.0); assertEquals(2.02, o.under25!!, 0.0)
        val f = SupabaseParsers.parseFixtures(fxBody, fcBody, mapOf(5L to o)).single()
        val rows = MarketRows.of(f)
        fun row(k: String) = rows.first { it.key == k }
        assertEquals("1.50", OddsText.tile(row("1X").odds)); assertEquals("1.55", OddsText.tile(row("X2").odds))
        assertEquals("1.30", OddsText.tile(row("12").odds)); assertEquals("1.80", OddsText.tile(row("btts").odds))
        rows.forEach { assertNull(it.key, OddsText.tileReason(it, f, now, false)) } // every tile has its real quote: no reason line
        // the leg carries the server market/selection names and the stored quote; the server prices the slip itself
        val leg = MarketRows.leg(f, row("1X"))
        assertEquals("double_chance", leg.market); assertEquals("1X", leg.selection); assertNull(leg.line); assertEquals(1.50, leg.odds, 0.0)
        val bt = MarketRows.leg(f, row("btts"))
        assertEquals("btts", bt.market); assertEquals("yes", bt.selection); assertEquals(1.80, bt.odds, 0.0)
        val sent = Json.parseToJsonElement(BetRequests.priceBuilder(listOf(leg, bt), null)).jsonObject["p_legs"]!!.jsonArray
        assertEquals("double_chance", sent[0].jsonObject["market"]!!.jsonPrimitive.content)
        sent.forEach { assertTrue(it.jsonObject.keys.all { k -> k in setOf("fixture_id", "market", "selection", "line") }) }
    }

    @Test fun absentOrBadDoubleChanceAndBttsKeysAreNotQuotedAndNothingIsMadeUp() {
        // an older row (1X2 and goals only) or a row with only some keys: the missing ones read No quote yet / Not quoted
        val body = """[{"fixture_id":5,"fetched_at":"2026-11-20T09:00:00+00:00","last_seen_at":"2026-11-20T11:00:00+00:00","prices":{
          "match_result":{"1":2.1,"X":3.4,"2":3.6},"double_chance":{"1X":1.4,"X2":0.0,"12":"n/a"},"btts":{"yes":1.0}}}]"""
        val o = SupabaseParsers.parseMarketOdds(body)[5L]!!
        assertEquals(1.4, o.dc1X!!, 0.0)
        val f = SupabaseParsers.parseFixtures(fxBody, fcBody, mapOf(5L to o)).single()
        val rows = MarketRows.of(f)
        // 0.0 is read as a number but is not a quote (must be above 1); a text value or a missing key is no number at all
        listOf("X2", "12", "btts").forEach { k ->
            val r = rows.first { it.key == k }
            assertNull(k, r.odds); assertEquals("No quote yet", OddsText.tile(r.odds))
            assertEquals(OddsText.MARKET_NOT_QUOTED, OddsText.tileReason(r, f, now, false))
        }
        assertEquals("1.40", OddsText.tile(rows.first { it.key == "1X" }.odds))
        // no stored row at all: a match-level reason, not "Not quoted for this market"
        val none = SupabaseParsers.parseFixtures(fxBody, fcBody, emptyMap()).single()
        assertTrue(MarketRows.of(none).all { val why = OddsText.tileReason(it, none, now, false); why != null && why != OddsText.MARKET_NOT_QUOTED })
        // a leg of a tile without a quote has no price (the screen keeps that tile disabled)
        assertEquals(0.0, MarketRows.leg(f, rows.first { it.key == "btts" }).odds, 0.0)
    }

    @Test fun wordingHasNoBannedWords() {
        // "odds" itself is the word the owner asked for here; the other banned words of COPY.md still apply.
        val banned = listOf("sure thing", "guaranteed", "easy money", "bet now", "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge", "tip", "tips", "pick", "live", "current", "latest")
        val samples = OddsText.allStrings + listOf(OddsText.oneLine(now, odds()), OddsText.spoken(now, odds()), OddsText.detailAge(now, odds(), utc).orEmpty(), OddsText.missingReason(fx(null), now, false))
        samples.forEach { t ->
            val s = t.lowercase(); val tokens = s.split(Regex("\\W+"))
            banned.forEach { w -> assertFalse("'$w' in: $t", if (w.contains(' ')) s.contains(w) else tokens.contains(w)) }
        }
    }
}
