package com.rk.betanalyst.ui

import com.rk.betanalyst.core.Tournament
import com.rk.betanalyst.core.TournamentRules
import com.rk.betanalyst.ui.redesign.StatsText
import com.rk.betanalyst.ui.redesign.TournamentText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RedesignScreensTextTest {
    @Test fun netResultIsInWords() {
        assertEquals("Net result: minus 186 virtual. Losses are shown as plainly as wins.", StatsText.net(-186.2))
        assertEquals("Net result: plus 40 virtual. Losses are shown as plainly as wins.", StatsText.net(40.0))
        assertEquals("Net result: 0 virtual. Losses are shown as plainly as wins.", StatsText.net(0.0))
    }

    @Test fun rulesReadAsSentences() {
        val t = Tournament(1, "Europe", 1000.0, 5000.0, 0L, rules = TournamentRules(minSingleOdds = 1.5, maxSingleOdds = 500.0))
        val r = TournamentText.rules(t)
        assertTrue(r, r.startsWith("Start with \$1,000.00. Goal \$5,000.00. Odds between 1.50 and 500.00."))
        assertTrue(r.contains("One bet at a time."))
    }
}
