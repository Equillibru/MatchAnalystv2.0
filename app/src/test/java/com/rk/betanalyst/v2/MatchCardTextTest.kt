package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class MatchCardTextTest {
    private val now = Instant.parse("2026-11-27T12:00:00Z").toEpochMilli()

    @Test fun kickoffWording() {
        assertEquals("Kickoff in 20 minutes", MatchCardText.kickoffIn(now, "2026-11-27T12:20:00+00:00"))
        assertEquals("Kickoff in 3 hours", MatchCardText.kickoffIn(now, "2026-11-27T15:00:00+00:00"))
        assertEquals("Kickoff in 1 day", MatchCardText.kickoffIn(now, "2026-11-28T12:00:00+00:00"))
        assertEquals("Kickoff in 4 days", MatchCardText.kickoffIn(now, "2026-12-01T12:00:00+00:00"))
        assertEquals("Kicked off", MatchCardText.kickoffIn(now, "2026-11-27T11:00:00+00:00"))
        assertEquals("", MatchCardText.kickoffIn(now, "soon"))
    }

    @Test fun oddsAgeWording() {
        fun o(seen: String) = ServerOdds(1.9, 3.5, 4.0, null, null, null, seen)
        assertEquals("Odds updated 12 min ago", MatchCardText.oddsAge(now, o("2026-11-27T11:48:00+00:00")))
        assertEquals("Odds updated 3 hours ago", MatchCardText.oddsAge(now, o("2026-11-27T09:00:00+00:00")))
        assertEquals("No bookmaker odds yet", MatchCardText.oddsAge(now, null))
    }

    @Test fun priceLineAndInitials() {
        assertEquals("Home win pays 2.10", MatchCardText.homePays(ServerOdds(2.1, 3.4, 3.6, null, null)))
        assertEquals(null, MatchCardText.homePays(ServerOdds(null, null, null, null, null)))
        assertEquals("ARS", MatchCardText.initials("Arsenal FC")); assertEquals("?", MatchCardText.initials("123"))
    }

    @Test fun spokenSentenceCoversBothRowsAndNoMyModelWhenAbsent() {
        val f = FixtureWithForecast(1, "2026-11-28T15:00:00+00:00", "Premier League", "Arsenal", "Chelsea", null)
        val shared = SharedForecast(1, "blend", 0.52, 0.26, 0.22, 0.5, 0.5)
        assertEquals(
            "Arsenal v Chelsea, Premier League, Shared forecast: home 52 percent, draw 26 percent, away 22 percent",
            MatchCardText.spoken(f, shared, null),
        )
        val withMine = MatchCardText.spoken(f, shared, MlProbs(0.58, 0.23, 0.19, 0.5, 0.5))
        assertEquals(true, withMine.endsWith("My model: home 58 percent, draw 23 percent, away 19 percent"))
    }
}

class RedesignTextTest {
    private val shared = SharedForecast(1, "blend", 0.42, 0.27, 0.31, 0.5, 0.5)

    @org.junit.Test fun gapLineOnlyAtFivePointsAndPicksLargest() {
        assertEquals(null, MyModelText.gapLine(shared, MlProbs(0.45, 0.25, 0.30, 0.5, 0.5)))
        assertEquals("Gap: +7 points on Away win", MyModelText.gapLine(shared, MlProbs(0.38, 0.24, 0.38, 0.5, 0.5)))
        assertEquals("Gap: −6 points on Home win", MyModelText.gapLine(shared, MlProbs(0.36, 0.30, 0.34, 0.5, 0.5)))
    }

    @org.junit.Test fun staleOddsTagOnlyAfterSixHours() {
        val now = Instant.parse("2026-11-27T12:00:00Z").toEpochMilli()
        fun o(seen: String) = ServerOdds(1.9, 3.5, 4.0, null, null, null, seen)
        assertEquals(null, MyModelText.staleOddsTag(o("2026-11-27T06:30:00+00:00"), now))
        assertEquals("Odds 9 h old", MyModelText.staleOddsTag(o("2026-11-27T03:00:00+00:00"), now))
        assertEquals(null, MyModelText.staleOddsTag(null, now))
    }

    @org.junit.Test fun filtersByDay() {
        val today = java.time.LocalDate.of(2026, 11, 17) // Tuesday
        val z = java.time.ZoneOffset.UTC
        assertEquals(true, MatchFilters.matches(MatchFilter.TODAY, "2026-11-17T20:45:00+00:00", today, z))
        assertEquals(true, MatchFilters.matches(MatchFilter.TOMORROW, "2026-11-18T20:45:00+00:00", today, z))
        assertEquals(true, MatchFilters.matches(MatchFilter.WEEKEND, "2026-11-21T15:00:00+00:00", today, z))
        assertEquals(false, MatchFilters.matches(MatchFilter.WEEKEND, "2026-11-19T15:00:00+00:00", today, z))
        assertEquals(true, MatchFilters.matches(MatchFilter.ALL, "2026-12-01T15:00:00+00:00", today, z))
    }

    @org.junit.Test fun marketRowsNeedAPriceForAdd() {
        val f = FixtureWithForecast(
            1, "2026-11-28T15:00:00+00:00", "NL", "Israel", "Austria",
            SharedForecast(1, "blend", 0.23, 0.24, 0.53, 0.67, 0.67, 0.47, 0.77, 0.76),
            odds = ServerOdds(4.0, 3.5, 1.7, 1.85, 2.0, bttsYes = 1.72, dcX2 = 1.28),
        )
        val rows = MarketRows.of(f).associateBy { it.key }
        assertEquals("67% / 33%", rows["o25"]!!.split()); assertEquals(1.85, rows["o25"]!!.odds!!, 1e-9)
        assertEquals(1.28, rows["X2"]!!.odds!!, 1e-9); assertEquals("Austria or draw", rows["X2"]!!.title)
        assertEquals(null, rows["1X"]!!.odds)
    }

    @org.junit.Test fun builderChecksWording() {
        val rules = com.rk.betanalyst.core.TournamentRules(minSingleOdds = 1.5, maxSingleOdds = 500.0)
        val now = Instant.parse("2026-11-17T18:45:00Z").toEpochMilli()
        val c = BuilderChecks.of(rules, 3.18, 50.0, 1240.0, 10.0, "2026-11-17T20:45:00+00:00", now)
        assertEquals("Odds within this tournament's limit (between 1.50 and 500)", c[0].text)
        assertEquals("Stake within the tournament rule", c[1].text)
        assertEquals("One leg starts in 2 hours. You can cancel until then.", c[2].text)
        assertEquals(BuilderChecks.Kind.PROBLEM, BuilderChecks.of(rules, 1.2, 50.0, 1240.0, 10.0, null, now)[0].kind)
        assertEquals(BuilderChecks.Kind.PROBLEM, BuilderChecks.of(rules, 3.0, 5.0, 1240.0, 10.0, null, now)[1].kind)
    }
}

class TeamImageParseTest {
    @org.junit.Test
    fun imageUrlOnlyAcceptsHttp() {
        fun t(s: String) = SupabaseParsers.imageUrl(kotlinx.serialization.json.Json.parseToJsonElement(s))
        org.junit.Assert.assertEquals("https://crests.football-data.org/57.svg", t("""{"name":"A","image_url":"https://crests.football-data.org/57.svg"}"""))
        org.junit.Assert.assertNull(t("""{"name":"A","image_url":"http://crests.football-data.org/57.svg"}"""))
        org.junit.Assert.assertNull(t("""{"name":"A","image_url":null}"""))
        org.junit.Assert.assertNull(t("""{"name":"A"}"""))
        org.junit.Assert.assertNull(t("""{"name":"A","image_url":"  "}"""))
        org.junit.Assert.assertNull(t("""{"name":"A","image_url":"file:///x"}"""))
    }

    @org.junit.Test
    fun fixturesCarryBothImages() {
        val fx = """[{"id":1,"kickoff_at":"2026-11-20T19:00:00Z","home":{"name":"H","image_url":"https://crests.football-data.org/h.png"},"away":{"name":"A","image_url":null}}]"""
        val f = SupabaseParsers.parseFixtures(fx, "[]").single()
        org.junit.Assert.assertEquals("https://crests.football-data.org/h.png", f.homeImage)
        org.junit.Assert.assertNull(f.awayImage)
    }
}
