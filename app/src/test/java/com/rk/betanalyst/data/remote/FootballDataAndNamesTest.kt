package com.rk.betanalyst.data.remote

import com.rk.betanalyst.core.FixtureStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * football-data.org v4 payloads (docs.football-data.org/general/v4/match.html and overtime.html: for a shoot-out
 * fullTime = regularTime + extraTime + penalties, so the 90-minute score must come from regularTime), plus
 * cross-provider name matching and competition/season helpers.
 */
class FootballDataAndNamesTest {

    private val matchesJson = """
        {"filters":{"dateFrom":"2026-11-21","dateTo":"2026-11-22"},"resultSet":{"count":2},
         "competition":{"id":2021,"name":"Premier League","code":"PL","type":"LEAGUE"},
         "matches":[
          {"area":{"id":2072,"name":"England"},"competition":{"id":2021,"name":"Premier League","code":"PL","type":"LEAGUE"},
           "season":{"id":2400,"startDate":"2026-08-22","endDate":"2027-05-30"},
           "id":540001,"utcDate":"2026-11-21T15:00:00Z","status":"TIMED","matchday":11,"stage":"REGULAR_SEASON",
           "homeTeam":{"id":66,"name":"Manchester United FC","shortName":"Man United","tla":"MUN"},
           "awayTeam":{"id":76,"name":"Wolverhampton Wanderers FC","shortName":"Wolves","tla":"WOL"},
           "score":{"winner":null,"duration":"REGULAR","fullTime":{"home":null,"away":null},"halfTime":{"home":null,"away":null}},
           "odds":{"msg":"Activate Odds-Package in User-Panel to retrieve odds."},"referees":[]},
          {"competition":{"id":2001,"name":"UEFA Champions League","code":"CL"},
           "id":540002,"utcDate":"2026-05-30T19:00:00Z","status":"FINISHED","stage":"FINAL",
           "homeTeam":{"id":5,"name":"FC Bayern München"},"awayTeam":{"id":81,"name":"FC Barcelona"},
           "score":{"winner":"HOME_TEAM","duration":"PENALTY_SHOOTOUT","fullTime":{"home":7,"away":6},
                    "halfTime":{"home":1,"away":0},"regularTime":{"home":1,"away":1},
                    "extraTime":{"home":0,"away":0},"penalties":{"home":6,"away":5}}}]}
    """.trimIndent()

    @Test
    fun timedMatchIsScheduledWithIds() {
        val list = ProviderJson.decodeFromString(FdMatches.serializer(), matchesJson).matches!!
        val f = list[0].toFixture("Premier League")!!
        assertEquals("fd:540001", f.id)
        assertEquals(FixtureStatus.SCHEDULED, f.status)
        assertEquals("66", f.providerIds["fdHome"])
        assertEquals("PL", f.providerIds["fdCode"])
        assertNull(f.homeGoals)
    }

    @Test
    fun penaltyShootoutSettlesOnRegularTime() {
        val list = ProviderJson.decodeFromString(FdMatches.serializer(), matchesJson).matches!!
        val f = list[1].toFixture(null)!!
        assertEquals("UEFA Champions League", f.competition)
        assertEquals(FixtureStatus.FINISHED, f.status)
        assertEquals(1, f.homeGoals)
        assertEquals(1, f.awayGoals)
        val tm = list[1].toTeamMatch(81)!!
        assertEquals(1, tm.goalsFor)
        assertEquals(false, tm.home)
    }

    @Test
    fun standingsTotalTables() {
        val json = """{"competition":{"code":"PL"},"season":{"id":2400},"standings":[
            {"stage":"REGULAR_SEASON","type":"TOTAL","group":null,"table":[
              {"position":1,"team":{"id":57,"name":"Arsenal FC","shortName":"Arsenal","tla":"ARS"},"playedGames":10,"points":25}]},
            {"stage":"REGULAR_SEASON","type":"HOME","group":null,"table":[]}]}"""
        val s = ProviderJson.decodeFromString(FdStandingsResponse.serializer(), json).standings!!
        assertEquals(2, s.size)
        assertEquals(25, s.first { it.type == "TOTAL" }.table!![0].points)
    }

    @Test
    fun rateLimitWaitSeconds() {
        assertEquals(52L, fdWaitSeconds("You reached your request limit. Wait 52 seconds."))
        assertNull(fdWaitSeconds("The resource you are looking for is restricted."))
        assertNull(fdWaitSeconds(null))
    }

    @Test
    fun crossProviderTeamNames() {
        val t = TeamNames.MATCH_THRESHOLD
        // football-data.org long names vs The Odds API names
        assertTrue(TeamNames.similarity("Olympique Lyonnais", "Lyon") >= t)
        assertTrue(TeamNames.similarity("Stade Rennais FC 1901", "Rennes") >= t)
        assertTrue(TeamNames.similarity("Stade Brestois 29", "Brest") >= t)
        assertTrue(TeamNames.similarity("Club Atlético de Madrid", "Atlético Madrid") >= t)
        assertTrue(TeamNames.similarity("FC Internazionale Milano", "Inter Milan") >= t)
        assertTrue(TeamNames.similarity("FC Bayern München", "Bayern Munich") >= t)
        assertTrue(TeamNames.similarity("Wolverhampton Wanderers FC", "Wolverhampton Wanderers") >= t)
        assertTrue(TeamNames.similarity("Brighton & Hove Albion FC", "Brighton and Hove Albion") >= t)
        assertTrue(TeamNames.similarity("Athletic Club", "Athletic Bilbao") >= t)
        assertTrue(TeamNames.similarity("Türkiye", "Turkey") >= t)
        assertTrue(TeamNames.similarity("Bosnia & Herzegovina", "Bosnia and Herzegovina") >= t)
        // must NOT match
        assertTrue(TeamNames.similarity("Manchester United FC", "Manchester City") < t)
        assertTrue(TeamNames.similarity("Real Madrid CF", "Real Sociedad") < t)
        assertTrue(TeamNames.similarity("Sporting Clube de Portugal", "SC Braga") < t)
    }

    @Test
    fun competitionsAndSeasons() {
        assertEquals("soccer_uefa_nations_league", Competitions.resolve("Nations League")!!.oddsSport)
        assertEquals("soccer_uefa_europa_conference_league", Competitions.resolve("UEFA Conference League")!!.oddsSport)
        assertEquals("Turkish Super Lig", Competitions.resolve("Süper Lig")!!.name)
        assertNotNull(Competitions.resolve("UEFA Nations League (demo)"))
        assertTrue(Competitions.noFreeOddsSource("Romanian SuperLiga"))
        fun ms(d: String) = LocalDate.parse(d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(2026, Competitions.seasonFor(ms("2026-11-12")))   // 2026/27 club season, UNL 2026/27
        assertEquals(2026, Competitions.seasonFor(ms("2027-03-20")))
        assertEquals(2025, Competitions.seasonFor(ms("2026-06-30")))
    }
}
