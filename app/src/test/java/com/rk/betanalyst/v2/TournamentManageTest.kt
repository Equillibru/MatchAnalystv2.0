package com.rk.betanalyst.v2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TournamentManageTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val today = LocalDate.of(2026, 12, 6)

    private val listBody = """[{"id":"t1","creator_id":"me","name":"One K","starts_at":"2026-11-20T23:00:00+00:00","ends_at":"2026-12-20T22:59:00+00:00",
      "status":"open","starting_balance":1000.00,"allowed_markets":["match_result","double_chance"],"competition_ids":[2,7],
      "staking_rule":{"type":"min_share_until_threshold","min_stake_share":0.5,"stake_threshold":2000},"odds_cap":500,
      "prizes":[{"final_rank":1,"title":"Gold"},{"final_rank":3,"title":"Bronze"}],"member_count":1,
      "my_role":"creator","has_bets":true,"my_pending_bets":0,"others_have_bets":false}]"""

    private fun t() = BetParsers.myTournaments(listBody)!!.single()

    @Test fun parsesTheManageFields() {
        val t = t()
        assertEquals(listOf(2, 7), t.competitionIds)
        assertEquals(listOf(1 to "Gold", 3 to "Bronze"), t.prizes)
        assertEquals(true, t.hasBets); assertEquals(0, t.myPendingBets); assertEquals(false, t.othersHaveBets)
    }

    @Test fun olderServerWithoutTheFieldsStillParses() {
        val t = BetParsers.myTournaments("""[{"id":"x","name":"Old","status":"open","starts_at":"2026-12-01T00:00:00Z","ends_at":"2026-12-31T00:00:00Z"}]""")!!.single()
        assertNull(t.hasBets); assertTrue(t.competitionIds.isEmpty())
    }

    @Test fun actionsByRole() {
        assertEquals(listOf(TournamentManage.Action.EDIT, TournamentManage.Action.DELETE), TournamentManage.actions(t(), creator = true))
        assertEquals(listOf(TournamentManage.Action.LEAVE), TournamentManage.actions(t(), creator = false))
        assertTrue(TournamentManage.actions(t().copy(status = "closed"), creator = true).isEmpty())
    }

    @Test fun deleteAndLeaveSayWhyTheyAreBlocked() {
        assertNull(TournamentManage.deleteBlocked(t()))
        assertNotNull(TournamentManage.deleteBlocked(t().copy(othersHaveBets = true)))
        assertNotNull(TournamentManage.deleteBlocked(t().copy(myPendingBets = 1)))
        assertNotNull(TournamentManage.leaveBlocked(t().copy(myPendingBets = 2)))
        assertNull(TournamentManage.leaveBlocked(t()))
    }

    @Test fun formIsPrefilledFromTheTournament() {
        val f = TournamentManage.formFrom(t(), zone, today)
        assertEquals("One K", f.name)
        assertEquals(LocalDate.of(2026, 11, 21), f.startDate)
        assertEquals(LocalDate.of(2026, 12, 20), f.endDate)
        assertEquals(setOf(2, 7), f.competitionIds)
        assertEquals("1000", f.startingBalance)
        assertTrue(f.staking); assertEquals("50", f.minSharePct); assertEquals("2000", f.threshold)
        assertEquals("500", f.oddsCap)
        assertEquals(listOf("Gold", "", "Bronze"), f.prizes)
    }

    @Test fun aRunningTournamentKeepsItsPastStart() {
        val o = TournamentManage.formFrom(t(), zone, today)
        assertTrue(TournamentManage.validate(o.copy(name = "Ten K"), o, today).isEmpty())
        assertFalse(TournamentManage.validate(o.copy(startDate = today.minusDays(1)), o, today).isEmpty())
    }

    @Test fun updateBodySendsUnchangedDatesAsTheServerHasThem() {
        val tt = t()
        val o = TournamentManage.formFrom(tt, zone, today)
        val body = Json.parseToJsonElement(TournamentManage.updateBody(tt, o.copy(name = " Ten K "), o, zone)).jsonObject
        assertEquals("t1", (body["p_tournament_id"] as JsonPrimitive).content)
        assertEquals("Ten K", (body["p_name"] as JsonPrimitive).content)
        assertEquals(tt.startsAt, (body["p_starts_at"] as JsonPrimitive).content)
        assertEquals(tt.endsAt, (body["p_ends_at"] as JsonPrimitive).content)
        assertEquals(2, (body["p_prizes"] as JsonArray).size)
        val rule = body["p_staking_rule"] as JsonObject
        assertEquals("0.50", (rule["min_stake_share"] as JsonPrimitive).content)
        val later = Json.parseToJsonElement(TournamentManage.updateBody(tt, o.copy(endDate = o.endDate.plusDays(7)), o, zone)).jsonObject
        assertTrue((later["p_ends_at"] as JsonPrimitive).content != tt.endsAt)
    }

    @Test fun errorTextsArePlain() {
        val locked = BetError("RULES_LOCKED", buildJsonObject { put("field", "competition_ids") })
        assertTrue(TournamentManage.errorText(locked, TournamentManage.Action.EDIT).contains("the competitions"))
        assertTrue(TournamentManage.errorText(BetError("OTHERS_HAVE_BETS", null), TournamentManage.Action.DELETE).contains("cannot be deleted"))
        assertTrue(TournamentManage.errorText(BetError("PENDING_BETS", null), TournamentManage.Action.LEAVE).contains("Leave after"))
        assertTrue(TournamentManage.errorText(BetError("CREATOR_CANNOT_LEAVE", null), TournamentManage.Action.LEAVE).contains("Delete it instead"))
    }

    @Test fun headerSubtitleCountsServerTournaments() {
        assertEquals("Create one to start", TournamentManage.headerSubtitle(0))
        assertEquals("1 tournament with friends", TournamentManage.headerSubtitle(1))
        assertEquals("2 tournaments with friends", TournamentManage.headerSubtitle(2))
    }
}
