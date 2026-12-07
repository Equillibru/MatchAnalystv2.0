package com.rk.betanalyst.v2

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class AgentDataTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = java.time.OffsetDateTime.parse("2026-11-23T12:00:00+01:00").toInstant().toEpochMilli()

    private fun fx(id: Long, comp: String, home: String, away: String, iso: String = "2026-11-28T16:00:00Z") = FixtureWithForecast(
        id, iso, comp, home, away,
        SharedForecast(id, "blend", 0.55, 0.25, 0.20, 0.52, 0.48, dc1X = 0.80, dcX2 = 0.45, dc12 = 0.75),
        odds = ServerOdds(1.70, 3.80, 4.50, 1.90, 1.95, dc1X = 1.20),
    )

    private val all = listOf(
        fx(1, "Premier League", "Tottenham Hotspur FC", "Ipswich Town FC"),
        fx(2, "Belgian Pro League", "KV Mechelen", "Club Brugge KV"),
        fx(3, "Premier League", "Arsenal FC", "Chelsea FC"),
        fx(4, "Premier League", "Old FC", "Gone FC", iso = "2026-11-20T16:00:00Z"),
    )

    private fun legs(vararg l: Pair<Long, String>): JsonArray = buildJsonArray {
        l.forEach { (id, p) -> add(buildJsonObject { put("fixture_id", id); put("pick", p) }) }
    }

    @Test fun scanFindsCompetitionByPartOfItsNameAndSkipsPlayedMatches() {
        val r = AgentData.scanCompetition(all, "premier", 7, now, zone) { null }
        val ids = r["matches"]!!.jsonArray.map { (it.jsonObject["fixture_id"] as JsonPrimitive).content.toLong() }
        assertEquals(listOf(1L, 3L), ids)
    }

    @Test fun scanUnknownCompetitionAnswersWithAnError() {
        val r = AgentData.scanCompetition(all, "Serie A", 7, now, zone) { null }
        assertTrue(r.containsKey("error"))
    }

    @Test fun marketsCarryChanceQuoteAndValue() {
        val m = AgentData.fixtureJson(all[0], zone, null)["markets"]!!.jsonArray.map { it.jsonObject }
        val home = m.first { (it["pick"] as JsonPrimitive).content == "1" }
        assertEquals("0.55", (home["chance"] as JsonPrimitive).content)
        assertEquals("1.7", (home["quote"] as JsonPrimitive).content)
        assertEquals("-0.065", (home["value"] as JsonPrimitive).content)
    }

    @Test fun findMatchByEitherTeamOrBoth() {
        val one = AgentData.findMatch(all, "brugge", now, zone) { null }["matches"]!!.jsonArray
        assertEquals(1, one.size)
        val both = AgentData.findMatch(all, "Arsenal v Chelsea", now, zone) { null }["matches"]!!.jsonArray
        assertEquals(1, both.size)
    }

    @Test fun multiMatchChanceIsTheProductOfTheSharedForecast() {
        val c = AgentData.check(all, "multi_match", "Treble", legs(1L to "1", 2L to "1X"), "why", "low", now)
        val p = (c as AgentData.Checked.Ok).proposal
        assertEquals(0.55 * 0.80, p.chance!!, 1e-9)
        assertEquals(1.70 * 1.20, p.quotes!!, 1e-9)
    }

    @Test fun sameMatchResultLegsAreIntersected() {
        val c = AgentData.check(all, "single_match", null, legs(1L to "1X", 1L to "12"), "", null, now)
        val p = (c as AgentData.Checked.Ok).proposal
        assertEquals(0.55, p.chance!!, 1e-9) // 1X and 12 both win only on a home win
        assertNull(p.quotes)
    }

    @Test fun sameMatchGoalsAndResultIsLeftToTheServer() {
        val c = AgentData.check(all, "single_match", null, legs(1L to "1", 1L to "o25"), "", null, now)
        assertNull((c as AgentData.Checked.Ok).proposal.chance)
    }

    @Test fun rejectsContradictionsWrongShapeAndPlayedMatches() {
        assertTrue(AgentData.check(all, "single_match", null, legs(1L to "1", 1L to "2"), "", null, now) is AgentData.Checked.Rejected)
        assertTrue(AgentData.check(all, "single_match", null, legs(1L to "1", 2L to "1"), "", null, now) is AgentData.Checked.Rejected)
        assertTrue(AgentData.check(all, "multi_match", null, legs(1L to "1"), "", null, now) is AgentData.Checked.Rejected)
        assertTrue(AgentData.check(all, "multi_match", null, legs(4L to "1", 1L to "1"), "", null, now) is AgentData.Checked.Rejected)
        assertTrue(AgentData.check(all, "multi_match", null, legs(99L to "1", 1L to "1"), "", null, now) is AgentData.Checked.Rejected)
        assertTrue(AgentData.check(all, "multi_match", null, legs(1L to "corners", 2L to "1"), "", null, now) is AgentData.Checked.Rejected)
    }

    @Test fun acceptedProposalTellsTheAgentWhatTheUserSees() {
        val ok = AgentData.checkedJson(AgentData.check(all, "multi_match", null, legs(1L to "1", 3L to "X2"), "", null, now))
        assertEquals("true", (ok["accepted"] as JsonPrimitive).content)
        val bad = AgentData.checkedJson(AgentData.check(all, "bogus", null, legs(1L to "1"), "", null, now))
        assertEquals("false", (bad["accepted"] as JsonPrimitive).content)
        assertFalse((bad["problems"] as JsonArray).isEmpty())
    }

    @Test fun proposalLegsAreNormalSlipLegs() {
        val p = (AgentData.check(all, "multi_match", null, legs(1L to "1", 2L to "X2"), "", null, now) as AgentData.Checked.Ok).proposal
        val keys = p.legs.map { it.leg.key }
        assertEquals(listOf("1:match_result:1:", "2:double_chance:X2:"), keys)
    }

    @Test fun requestHashMatchesTheServer() {
        // Same vector as backend/supabase/functions/claude-proxy (base64url SHA-256 of "u1\n{}", no padding).
        val h = AppIntegrity.requestHash("u1", "{}")
        assertEquals("QF248V86Ipt1iZZ-_p3fqQ1IOHVey7EAs-aZTlw7EG0", h)
        assertEquals(false, h.contains('+') || h.contains('/') || h.contains('='))
        assertEquals(h, AppIntegrity.requestHash("u1", "{}"))
        assertEquals(false, h == AppIntegrity.requestHash("u2", "{}"))
    }
}
