package com.rk.betanalyst.engine

import com.rk.betanalyst.core.Fixture
import com.rk.betanalyst.core.MarketOdds
import com.rk.betanalyst.core.MatchInput
import com.rk.betanalyst.core.OverUnder
import com.rk.betanalyst.core.Team
import com.rk.betanalyst.core.TeamMatch
import com.rk.betanalyst.core.TeamNews
import com.rk.betanalyst.core.Triple3

/**
 * Synthetic fixtures shared by the engine tests. The same numbers live in tools/engine_reference.py
 * (ODDS_1X2, H_FOR, H_AG, A_FOR, A_AG, TOTALS_25, BTTS_ODDS); `python3 tools/engine_reference.py` prints the
 * expected lambdas, probabilities and multi-builder tiers for them.
 */
object EngineTestData {
    const val DAY = 86_400_000L
    const val HOUR = 3_600_000L

    /** 2026-11-11T10:00:00Z (a Wednesday). */
    const val NOW = 1_794_391_200_000L

    val ODDS_1X2: List<Triple3> = listOf(
        Triple3(1.55, 4.2, 6.0), Triple3(1.80, 3.6, 4.5), Triple3(2.10, 3.4, 3.6), Triple3(2.50, 3.2, 2.9),
        Triple3(1.40, 4.8, 8.0), Triple3(2.00, 3.5, 3.8), Triple3(1.65, 3.9, 5.5), Triple3(2.30, 3.3, 3.1),
    )
    val H_FOR: List<List<Int>> = listOf(
        listOf(2, 1, 3, 2, 1, 2), listOf(1, 1, 2, 0, 2, 1), listOf(1, 2, 0, 1, 1, 2), listOf(0, 1, 1, 2, 1, 0),
        listOf(3, 2, 4, 2, 3, 1), listOf(2, 0, 1, 1, 2, 1), listOf(2, 2, 1, 3, 0, 2), listOf(1, 0, 1, 2, 1, 1),
    )
    val H_AG: List<List<Int>> = listOf(
        listOf(0, 1, 1, 0, 1, 0), listOf(1, 0, 1, 1, 0, 2), listOf(1, 1, 1, 0, 2, 1), listOf(1, 1, 2, 1, 0, 1),
        listOf(0, 0, 1, 0, 1, 0), listOf(1, 1, 0, 2, 1, 1), listOf(0, 1, 1, 1, 1, 0), listOf(1, 1, 2, 1, 0, 1),
    )
    val A_FOR: List<List<Int>> = listOf(
        listOf(0, 1, 0, 1, 1, 0), listOf(1, 0, 1, 1, 0, 1), listOf(1, 1, 2, 0, 1, 1), listOf(2, 1, 1, 0, 2, 1),
        listOf(0, 0, 1, 0, 0, 1), listOf(1, 1, 0, 1, 2, 0), listOf(0, 1, 0, 1, 1, 1), listOf(1, 2, 1, 1, 0, 1),
    )
    val A_AG: List<List<Int>> = listOf(
        listOf(2, 1, 2, 1, 3, 2), listOf(1, 2, 1, 0, 2, 1), listOf(1, 1, 0, 2, 1, 1), listOf(1, 0, 1, 1, 1, 2),
        listOf(2, 3, 1, 2, 2, 1), listOf(1, 2, 1, 1, 0, 2), listOf(2, 1, 2, 0, 1, 2), listOf(1, 1, 0, 2, 1, 1),
    )
    val HOME_NAMES = listOf("Alder", "Birch", "Cedar", "Dogwood", "Elm", "Fir", "Ginkgo", "Hazel", "Holly")
    val AWAY_NAMES = listOf("Ironwood", "Juniper", "Kapok", "Larch", "Maple", "Nutmeg", "Olive", "Pine", "Quince")

    /** k = 0 is the newest match; home on even k (same as form_list in the Python reference). */
    fun form(gf: List<Int>, ga: List<Int>): List<TeamMatch> {
        val out = mutableListOf<TeamMatch>()
        for (k in gf.indices) {
            out.add(
                TeamMatch(
                    date = NOW - (k + 1).toLong() * 7L * DAY,
                    competition = "UEFA Champions League",
                    opponent = "Opponent $k",
                    home = k % 2 == 0,
                    goalsFor = gf[k],
                    goalsAgainst = ga[k],
                )
            )
        }
        return out
    }

    /** Fixture i in 0..7 uses the tables above; i = 8 reuses fixture 0's numbers with other names. */
    fun input(i: Int, homeNews: TeamNews? = null, awayNews: TeamNews? = null): MatchInput {
        val d = if (i < 8) i else 0
        val id = "t:$i"
        return MatchInput(
            fixture = Fixture(
                id = id,
                competition = "UEFA Champions League",
                home = Team("h$i", HOME_NAMES[i]),
                away = Team("a$i", AWAY_NAMES[i]),
                kickoff = NOW + (i + 1).toLong() * HOUR,
            ),
            odds = MarketOdds(
                fixtureId = id,
                bookmaker = "test",
                fetchedAt = NOW,
                matchResult = ODDS_1X2[d],
                totals = mapOf(2.5 to OverUnder(1.90, 1.90)),
                btts = OverUnder(1.85, 1.95),
            ),
            homeForm = form(H_FOR[d], H_AG[d]),
            awayForm = form(A_FOR[d], A_AG[d]),
            homeStats = null,
            awayStats = null,
            homeNews = homeNews,
            awayNews = awayNews,
        )
    }
}
