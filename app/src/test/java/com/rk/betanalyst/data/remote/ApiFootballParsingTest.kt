package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.FixtureStatus
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * API-Football v3 payloads. The envelope and the free-plan error text are verified (public client code, 2026);
 * the inner shapes follow the long-standing v3 samples (the docs site refuses automated fetches), so these tests pin
 * what the parsers accept rather than prove the provider's current format.
 */
class ApiFootballParsingTest {

    private val client = ApiFootballClient(TestSettings(), ApiStore())

    private fun response(body: String) = (ProviderJson.parseToJsonElement(body) as JsonObject)["response"]

    @Test
    fun freePlanSeasonRefusalIsAPlanError() {
        val body = """{"get":"fixtures","parameters":{"league":"5","season":"2026"},
            "errors":{"plan":"Free plans do not have access to this season, try from 2022 to 2024."},"results":0,
            "paging":{"current":1,"total":1},"response":[]}"""
        assertTrue(afIsPlanError(body))
        val lastParam = """{"errors":{"plan":"Free plans do not have access to the Last parameter."},"response":[]}"""
        assertTrue(afIsPlanError(lastParam))
        assertFalse(afIsPlanError("""{"errors":[],"response":[]}"""))
        // The daily-limit message mentions "plan" (upgrade your plan) but is not a plan refusal.
        val daily = """{"errors":{"requests":"You have reached the request limit for the day, Go to https://dashboard.api-football.com to upgrade your plan."},"response":[]}"""
        assertFalse(afIsPlanError(daily))
        assertEquals("requests", afEnvelopeErrorKind(daily))
    }

    @Test
    fun keyAndRateLimitErrors() {
        assertEquals("token", afEnvelopeErrorKind("""{"errors":{"token":"Error/Missing application key. Go to https://www.api-football.com/documentation-v3 to learn how to get your API application key."},"response":[]}"""))
        assertEquals("ratelimit", afEnvelopeErrorKind("""{"errors":{"rateLimit":"Too many requests. Your rate limit is 10 requests per minute."},"response":[]}"""))
        assertNull(afEnvelopeErrorKind("""{"errors":[],"response":[]}"""))
    }

    @Test
    fun fixtureItemMapsToFixtureWithSeasonIds() {
        val body = """{"get":"fixtures","errors":[],"results":1,"response":[{
            "fixture":{"id":1208021,"referee":null,"timezone":"UTC","date":"2026-11-12T19:45:00+00:00","timestamp":1794512700,
                       "venue":{"id":489,"name":"Wembley Stadium","city":"London"},"status":{"long":"Not Started","short":"NS","elapsed":null}},
            "league":{"id":5,"name":"UEFA Nations League","country":"World","season":2026,"round":"League A - 5"},
            "teams":{"home":{"id":10,"name":"England","winner":null},"away":{"id":3,"name":"Croatia","winner":null}},
            "goals":{"home":null,"away":null},
            "score":{"halftime":{"home":null,"away":null},"fulltime":{"home":null,"away":null},
                     "extratime":{"home":null,"away":null},"penalty":{"home":null,"away":null}}}]}"""
        val items = decodeList(response(body), AfFixtureItem.serializer())
        val f = items.single().toFixture(null)!!
        assertEquals("af:1208021", f.id)
        assertEquals("UEFA Nations League", f.competition)
        assertEquals(1794512700000L, f.kickoff)
        assertEquals(FixtureStatus.SCHEDULED, f.status)
        assertEquals("2026", f.providerIds["afSeason"])
        assertEquals("5", f.providerIds["afLeague"])
        assertEquals("10", f.providerIds["afHome"])
    }

    @Test
    fun finishedAfterExtraTimeUsesFulltimeScore() {
        val body = """{"errors":[],"response":[{
            "fixture":{"id":7,"timestamp":1780167600,"status":{"short":"AET"}},
            "league":{"id":5,"name":"UEFA Nations League","season":2025},
            "teams":{"home":{"id":1,"name":"A"},"away":{"id":2,"name":"B"}},
            "goals":{"home":2,"away":1},
            "score":{"fulltime":{"home":1,"away":1},"extratime":{"home":1,"away":0}}}]}"""
        val item = decodeList(response(body), AfFixtureItem.serializer()).single()
        val f = item.toFixture("UEFA Nations League")!!
        assertEquals(FixtureStatus.FINISHED, f.status)
        assertEquals(1, f.homeGoals)
        assertEquals(1, f.awayGoals)
        val tm = item.toTeamMatch(2)!!
        assertFalse(tm.home)
        assertEquals(1, tm.goalsFor)
    }

    @Test
    fun oddsBetNamesIncludingDoubleChance() {
        val body = """{"errors":[],"response":[{"fixture":{"id":1208021},"bookmakers":[
            {"id":8,"name":"Bet365","bets":[
              {"id":1,"name":"Match Winner","values":[{"value":"Home","odd":"1.70"},{"value":"Draw","odd":"3.75"},{"value":"Away","odd":"5.00"}]},
              {"id":12,"name":"Double Chance","values":[{"value":"Home/Draw","odd":"1.20"},{"value":"Home/Away","odd":"1.25"},{"value":"Draw/Away","odd":"2.30"}]},
              {"id":5,"name":"Goals Over/Under","values":[{"value":"Over 2.5","odd":"1.95"},{"value":"Under 2.5","odd":"1.85"},{"value":"Over 3.5","odd":"3.10"}]},
              {"id":8,"name":"Both Teams Score","values":[{"value":"Yes","odd":"2.00"},{"value":"No","odd":"1.80"}]},
              {"id":45,"name":"Corners Over Under","values":[{"value":"Over 9.5","odd":"1.90"},{"value":"Under 9.5","odd":"1.90"}]}
            ]}]}]}"""
        val items = decodeList(response(body), AfOddsItem.serializer())
        val m = client.parseOdds(items, "af:1208021", 0L)!!
        assertEquals(1.70, m.matchResult!!.a, 1e-9)
        assertEquals(1.20, m.doubleChance!!.a, 1e-9)
        assertEquals(2.30, m.doubleChance!!.c, 1e-9)
        assertEquals(setOf(2.5), m.totals.keys)
        assertEquals(2.00, m.btts!!.over, 1e-9)
        assertEquals(1.90, m.cornersTotals[9.5]!!.under, 1e-9)
        assertTrue(m.cardsTotals.isEmpty())
    }

    @Test
    fun teamStatisticsStringAverages() {
        val body = """{"errors":[],"response":{
            "league":{"id":39,"season":2026},"team":{"id":33,"name":"Manchester United"},
            "fixtures":{"played":{"home":5,"away":5,"total":10}},
            "goals":{"for":{"total":{"home":9,"away":6,"total":15},"average":{"home":"1.8","away":"1.2","total":"1.5"}},
                     "against":{"total":{"home":4,"away":8,"total":12},"average":{"home":"0.8","away":"1.6","total":"1.2"}}},
            "cards":{"yellow":{"0-15":{"total":1,"percentage":"5.00%"},"16-30":{"total":null,"percentage":null},
                               "76-90":{"total":15,"percentage":"75.00%"},"":{"total":4,"percentage":"20.00%"}}}}}"""
        val s = decodeOne(response(body), AfTeamStatistics.serializer())!!.toTeamStats("af:33")!!
        assertEquals(10, s.matches)
        assertEquals(1.5, s.goalsFor!!, 1e-9)
        assertEquals(1.2, s.goalsAgainst!!, 1e-9)
        assertEquals(2.0, s.yellowCards!!, 1e-9)
    }

    @Test
    fun predictionsPercentStrings() {
        val body = """{"errors":[],"response":[{"predictions":{
            "winner":{"id":10,"name":"England","comment":"Win or draw"},"win_or_draw":true,"under_over":"-3.5",
            "goals":{"home":"-2.5","away":"-1.5"},"advice":"Double chance : England or draw",
            "percent":{"home":"50%","draw":"30%","away":"20%"}}}]}"""
        val p = decodeList(response(body), AfPredictionItem.serializer()).single().predictions!!
        assertEquals(0.5, p.percent!!.home.numberOrNull()!! / 100.0, 1e-9)
        assertEquals("-3.5", p.underOver.textOrNull())
        assertEquals("Double chance : England or draw", p.advice)
    }

    @Test
    fun standingsNestedGroups() {
        val body = """{"errors":[],"response":[{"league":{"id":5,"name":"UEFA Nations League","season":2026,"standings":[
            [{"rank":1,"team":{"id":10,"name":"England"},"points":10,"group":"League A, Group 3"},
             {"rank":2,"team":{"id":3,"name":"Croatia"},"points":7,"group":"League A, Group 3"}],
            [{"rank":1,"team":{"id":2,"name":"France"},"points":12,"group":"League A, Group 2"}]]}}]}"""
        val groups = decodeList(response(body), AfStandingsItem.serializer()).flatMap { it.league?.standings.orEmpty() }
        assertEquals(2, groups.size)
        assertEquals("Croatia", groups[0][1].team!!.name)
        assertEquals("League A, Group 2", groups[1][0].group)
    }

    @Test
    fun coachCareerCurrentEntry() {
        val body = """{"errors":[],"response":[{"id":40,"name":"T. Tuchel","career":[
            {"team":{"id":10,"name":"England"},"start":"2025-01-01","end":null},
            {"team":{"id":157,"name":"Bayern München"},"start":"2023-03-24","end":"2024-06-30"}]}]}"""
        val c = decodeList(response(body), AfCoach.serializer()).single()
        val current = c.career!!.first { it.end.isNullOrBlank() }
        assertEquals(10L, current.team!!.id)
        assertNotNull(parseDayMillis(current.start))
    }
}
