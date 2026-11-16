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
