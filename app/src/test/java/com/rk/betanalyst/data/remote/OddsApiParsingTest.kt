package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.Team
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Odds API v4 payloads, shaped after the samples in the-odds-api.com/liveapi/guides/v4 (odds, events, scores,
 * sports) with soccer-specific values (3-way h2h with "Draw", totals with "point").
 */
class OddsApiParsingTest {

    private val client = OddsApiClient(TestSettings(), ApiStore())
    private val events = ListSerializer(OddsEvent.serializer())

    private val oddsJson = """
        [{"id":"bda33adca828c09dc3cac3a856aef176","sport_key":"soccer_uefa_nations_league","sport_title":"UEFA Nations League",
          "commence_time":"2026-11-12T19:45:00Z","home_team":"England","away_team":"Croatia",
          "bookmakers":[
            {"key":"unibet_eu","title":"Unibet","last_update":"2026-11-10T08:00:00Z","markets":[
              {"key":"h2h","last_update":"2026-11-10T08:00:00Z","outcomes":[
                {"name":"Croatia","price":5.0},{"name":"England","price":1.72},{"name":"Draw","price":3.8}]}]},
            {"key":"pinnacle","title":"Pinnacle","last_update":"2026-11-10T08:00:00Z","markets":[
              {"key":"h2h","outcomes":[{"name":"Croatia","price":5.2},{"name":"England","price":1.7},{"name":"Draw","price":3.75}]},
              {"key":"totals","outcomes":[{"name":"Over","price":1.95,"point":2.5},{"name":"Under","price":1.87,"point":2.5},
                                          {"name":"Over","price":3.1,"point":3.5}]}]}
          ]},
         {"id":"e912304de2b2ce35b473ce2ecd3d1502","sport_key":"soccer_uefa_nations_league","commence_time":"2026-11-12T17:00:00Z",
          "home_team":"Armenia","away_team":"Cyprus","bookmakers":[]}]
    """.trimIndent()

    @Test
    fun decodesOddsAndPrefersPinnacle() {
        val list = ProviderJson.decodeFromString(events, oddsJson)
        assertEquals(2, list.size)
        val m = client.toMarketOdds(list[0], "odds:x", swapped = false, now = 0L)
        assertNotNull(m)
        m!!
        val r = m.matchResult!!
        assertEquals(1.7, r.a, 1e-9)    // home England (Pinnacle first)
        assertEquals(3.75, r.b, 1e-9)
        assertEquals(5.2, r.c, 1e-9)
        assertEquals(1, m.totals.size)  // 3.5 has no Under price -> dropped, never guessed
        assertEquals(1.95, m.totals[2.5]!!.over, 1e-9)
        assertNull(m.doubleChance)
        assertNull(client.toMarketOdds(list[1], "odds:y", false, 0L))
    }

    @Test
    fun swappedEventFlipsHomeAndAway() {
        val e = ProviderJson.decodeFromString(events, oddsJson)[0]
        val m = client.toMarketOdds(e, "fd:1", swapped = true, now = 0L)!!
        assertEquals(5.2, m.matchResult!!.a, 1e-9)
        assertEquals(1.7, m.matchResult!!.c, 1e-9)
    }

    @Test
    fun toFixtureCarriesSportAndEventId() {
        val e = ProviderJson.decodeFromString(events, oddsJson)[0]
        val f = client.toFixture(e, "UEFA Nations League", "soccer_uefa_nations_league", now = 0L)!!
        assertEquals("odds:bda33adca828c09dc3cac3a856aef176", f.id)
        assertEquals(1794512700000L, f.kickoff)
        assertEquals(FixtureStatus.SCHEDULED, f.status)
        assertEquals("soccer_uefa_nations_league", f.providerIds["oddsSport"])
        assertEquals("bda33adca828c09dc3cac3a856aef176", f.providerIds["odds"])
        val live = client.toFixture(e, "UEFA Nations League", "soccer_uefa_nations_league", now = 1794512700000L + 1)!!
        assertEquals(FixtureStatus.LIVE, live.status)
    }

    @Test
    fun matchesFixtureFromOtherProviderByNamesAndKickoff() {
        val list = ProviderJson.decodeFromString(events, oddsJson)
        val fx = Fixture(
            id = "af:1", competition = "UEFA Nations League",
            home = Team("af:10", "England"), away = Team("af:3", "Croatia"),
            kickoff = 1794512700000L + 30 * 60_000L,
        )
        val m = client.match(list, fx)
        assertNotNull(m)
        assertEquals("bda33adca828c09dc3cac3a856aef176", m!!.first.id)
        assertFalse(m.second)
        val reversed = fx.copy(home = Team("af:3", "Croatia"), away = Team("af:10", "England"))
        assertTrue(client.match(list, reversed)!!.second)
        val tooLate = fx.copy(kickoff = 1794512700000L + 3 * 3_600_000L)
        assertNull(client.match(list, tooLate))
    }

    @Test
    fun decodesScoresWithStringScores() {
        val json = """
            [{"id":"bda33adca828c09dc3cac3a856aef176","sport_key":"soccer_uefa_nations_league","sport_title":"UEFA Nations League",
              "commence_time":"2026-11-12T19:45:00Z","completed":true,"home_team":"England","away_team":"Croatia",
              "scores":[{"name":"England","score":"2"},{"name":"Croatia","score":"1"}],"last_update":"2026-11-12T21:50:00Z"},
             {"id":"x2","completed":false,"home_team":"A","away_team":"B","scores":null,"last_update":null}]
        """.trimIndent()
        val list = ProviderJson.decodeFromString(ListSerializer(OddsScoreEvent.serializer()), json)
        assertEquals(2, list.size)
        assertEquals(true, list[0].completed)
        assertEquals(2.0, list[0].scores!![0].score.numberOrNull()!!, 1e-9)
        assertNull(list[1].scores)
    }

    @Test
    fun decodesSportsList() {
        val json = """
            [{"key":"soccer_uefa_nations_league","group":"Soccer","title":"UEFA Nations League","description":"UEFA Nations League",
              "active":true,"has_outrights":false},
             {"key":"soccer_uefa_europa_conference_league","group":"Soccer","title":"UEFA Europa Conference League",
              "description":"UEFA Europa Conference League","active":false,"has_outrights":false}]
        """.trimIndent()
        val list = ProviderJson.decodeFromString(ListSerializer(OddsSport.serializer()), json)
        assertEquals(false, list[1].active)
        assertEquals(false, list[0].hasOutrights)
    }

    @Test
    fun quotaExhaustedIsNotAKeyProblem() {
        val body = """{"message":"Usage quota has been reached. See usage plans at https://the-odds-api.com","error_code":"OUT_OF_USAGE_CREDITS","details_url":"https://the-odds-api.com/liveapi/guides/v4/api-error-codes.html#out_of_usage_credits"}"""
        val e = oddsApiError(401, body, "odds")
        assertNull(e.missingKey)
        assertTrue(e.message.startsWith(OddsApiClient.QUOTA_PREFIX))
        // Same status without a code but with the quota text.
        assertNull(oddsApiError(401, """{"message":"Usage quota has been reached."}""", "odds").missingKey)
    }

    @Test
    fun invalidKeyAndRateLimit() {
        val bad = oddsApiError(401, """{"message":"API key is not valid","error_code":"INVALID_KEY"}""", "odds")
        assertEquals(OddsApiClient.KEY_NAME, bad.missingKey)
        val plain401 = oddsApiError(401, "", "odds")
        assertEquals(OddsApiClient.KEY_NAME, plain401.missingKey)
        val rl = oddsApiError(429, """{"message":"Too many requests","error_code":"EXCEEDED_FREQ_LIMIT"}""", "odds")
        assertNull(rl.missingKey)
        assertTrue(rl.message.contains("429"))
        val unknown = oddsApiError(404, """{"message":"Unknown sport","error_code":"UNKNOWN_SPORT"}""", "odds 'x'")
        assertTrue(unknown.message.contains("UNKNOWN_SPORT"))
    }

    @Test
    fun doubleChanceOutcomeSpellings() {
        assertEquals("1X", client.dcKind("Home/Draw", "England", "Croatia"))
        assertEquals("X2", client.dcKind("Draw or Croatia", "England", "Croatia"))
        assertEquals("12", client.dcKind("England or Croatia", "England", "Croatia"))
        assertEquals("1X", client.dcKind("England or Draw", "England", "Croatia"))
        assertNull(client.dcKind("Something else", "England", "Croatia"))
    }
}
