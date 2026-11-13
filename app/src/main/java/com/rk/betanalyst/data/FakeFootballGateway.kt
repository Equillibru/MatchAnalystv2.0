package com.rk.betanalyst.data

import com.rk.betanalyst.core.DataResult
import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.FixtureStatus
import com.rk.betanalyst.core.FootballDataGateway
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.OverUnder
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.TeamStats
import com.rk.betanalyst.core.Triple3
import java.util.Random

/**
 * DEMO gateway for UI previews / when no API keys are set. Teams are fictional and every number is
 * made up for display only: each fixture's competition ends with " (demo)", the bookmaker is labelled
 * "DEMO — not real odds", and every result carries a DEMO warning. Never use it for real suggestions.
 */
class FakeFootballGateway : FootballDataGateway {

    private val teams = listOf(
        "Northport (demo)", "Eastvale (demo)", "Riverton (demo)", "Lakeside (demo)",
        "Hillcrest (demo)", "Southbay (demo)", "Westmoor (demo)", "Kingsford (demo)",
    )

    override suspend fun fixtures(competitions: List<String>, from: Long, to: Long): DataResult<List<Fixture>> {
        val comps = competitions.ifEmpty { listOf("UEFA Nations League") }.map { demoName(it) }
        val start = maxOf(from, System.currentTimeMillis())
        val end = if (to > start) to else start + 2 * DAY
        val count = 4
        val step = (end - start) / (count + 1)
        val list = (0 until count).map { i ->
            val h = teams[(i * 2) % teams.size]
            val a = teams[(i * 2 + 1) % teams.size]
            Fixture(
                id = "demo:${i + 1}",
                competition = comps[i % comps.size],
                stage = "Demo round",
                home = Team("demo:t${(i * 2) % teams.size}", h),
                away = Team("demo:t${(i * 2 + 1) % teams.size}", a),
                kickoff = start + step * (i + 1),
                providerIds = mapOf("demo" to "${i + 1}"),
            )
        }
        return DataResult.Ok(list, listOf(DEMO_WARNING))
    }

    override suspend fun matchInput(fixture: Fixture): DataResult<MatchInput> {
        val rnd = Random(fixture.id.hashCode().toLong())
        val home = 1.6 + rnd.nextDouble() * 1.4
        val away = 2.4 + rnd.nextDouble() * 2.0
        val draw = 3.1 + rnd.nextDouble() * 0.6
        val odds = MarketOdds(
            fixtureId = fixture.id,
            bookmaker = "DEMO — not real odds",
            fetchedAt = System.currentTimeMillis(),
            matchResult = Triple3(r2(home), r2(draw), r2(away)),
            doubleChance = Triple3(r2(1.0 / (1.0 / home + 1.0 / draw) * 0.95), r2(1.0 / (1.0 / home + 1.0 / away) * 0.95), r2(1.0 / (1.0 / draw + 1.0 / away) * 0.95)),
            totals = mapOf(2.5 to OverUnder(r2(1.75 + rnd.nextDouble() * 0.4), r2(1.85 + rnd.nextDouble() * 0.4))),
            btts = OverUnder(r2(1.7 + rnd.nextDouble() * 0.3), r2(1.9 + rnd.nextDouble() * 0.3)),
            cornersTotals = mapOf(9.5 to OverUnder(1.9, 1.85)),
            cardsTotals = mapOf(4.5 to OverUnder(1.95, 1.8)),
        )
        val input = MatchInput(
            fixture = fixture,
            odds = odds,
            homeForm = form(fixture.home.name, fixture.kickoff, rnd),
            awayForm = form(fixture.away.name, fixture.kickoff, rnd),
            homeStats = stats(fixture.home.id, rnd),
            awayStats = stats(fixture.away.id, rnd),
            homeNews = TeamNews(fixture.home.id, notes = listOf("Demo team news")),
            awayNews = TeamNews(fixture.away.id, notes = listOf("Demo team news")),
            headToHead = emptyList(),
        )
        return DataResult.Ok(input, listOf(DEMO_WARNING))
    }

    override suspend fun result(fixture: Fixture): DataResult<Fixture> {
        if (fixture.kickoff + 2 * HOUR > System.currentTimeMillis()) return DataResult.Ok(fixture, listOf(DEMO_WARNING))
        val rnd = Random(fixture.id.hashCode().toLong() * 31)
        return DataResult.Ok(
            fixture.copy(status = FixtureStatus.FINISHED, homeGoals = rnd.nextInt(4), awayGoals = rnd.nextInt(3)),
            listOf(DEMO_WARNING),
        )
    }

    override suspend fun quotas(): Map<String, String> = mapOf("Demo data" to "No network — fictional demo data only")

    private fun demoName(name: String): String = if (name.endsWith(" (demo)")) name else "$name (demo)"

    private fun form(team: String, before: Long, rnd: Random): List<TeamMatch> = (1..7).map { i ->
        TeamMatch(
            date = before - i * 7L * DAY,
            competition = "Demo League (demo)",
            opponent = teams[(team.hashCode() + i).mod(teams.size)],
            home = i % 2 == 0,
            goalsFor = rnd.nextInt(4),
            goalsAgainst = rnd.nextInt(3),
            friendly = false,
        )
    }

    private fun stats(teamId: String, rnd: Random): TeamStats = TeamStats(
        teamId = teamId,
        matches = 7,
        goalsFor = r2(0.8 + rnd.nextDouble() * 1.4),
        goalsAgainst = r2(0.6 + rnd.nextDouble() * 1.2),
        shotsOnTargetFor = r2(3.0 + rnd.nextDouble() * 3.0),
        shotsOnTargetAgainst = r2(2.5 + rnd.nextDouble() * 3.0),
        cornersFor = r2(4.0 + rnd.nextDouble() * 2.5),
        cornersAgainst = r2(3.5 + rnd.nextDouble() * 2.5),
        yellowCards = r2(1.4 + rnd.nextDouble() * 1.2),
        fouls = r2(10.0 + rnd.nextDouble() * 4.0),
        foulsWon = r2(10.0 + rnd.nextDouble() * 4.0),
        saves = r2(2.0 + rnd.nextDouble() * 2.0),
    )

    private fun r2(x: Double): Double = Math.round(x * 100.0) / 100.0

    companion object {
        const val DEMO_WARNING = "DEMO DATA — fictional teams and made-up numbers for preview only. Add API keys in Settings for real data."
        private const val HOUR = 3_600_000L
        private const val DAY = 86_400_000L
    }
}
