package com.rk.betanalyst.ui

import com.rk.betanalyst.ui.common.Fmt
import com.rk.betanalyst.ui.common.NeutralText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test fun gapIsModelMinusBookmakerImpliedChance() {
        assertEquals(12, Fmt.gapPoints(0.62, 2.0))
        assertEquals(-12, Fmt.gapPoints(0.38, 2.0))
        assertEquals(0, Fmt.gapPoints(0.50, 2.0))
        assertEquals(-12, Fmt.gapPoints(0.62, 1.36)) // 62% vs 73.5%
    }

    @Test fun gapUnknownWithoutRealPrice() {
        assertNull(Fmt.gapPoints(null, 2.0)); assertNull(Fmt.gapPoints(0.5, null))
        assertNull(Fmt.gapPoints(0.5, 1.0)); assertNull(Fmt.gapPoints(0.5, Double.NaN))
        assertNull(Fmt.gapLabel(0.5, null))
    }

    @Test fun gapTextIsNeutralAndSigned() {
        assertEquals("Gap: +4 points", Fmt.gapText(4))
        assertEquals("Gap: −6 points", Fmt.gapText(-6))
        assertEquals("Gap: 0 points", Fmt.gapText(0))
        assertEquals("Gap: +1 point", Fmt.gapText(1))
        assertEquals("Gap: −1 point", Fmt.gapText(-1))
        for (p in -20..20) {
            val t = Fmt.gapText(p).lowercase()
            for (w in listOf("value", "edge", "break")) assertFalse(t.contains(w))
        }
    }

    @Test fun oddsAndPercentagesHaveOneFormat() {
        assertEquals("2.00", Fmt.odds(2.0)); assertEquals("1.36", Fmt.odds(1.3649))
        assertEquals("72%", Fmt.pct(0.724)); assertEquals("—", Fmt.pct(null)); assertEquals("—", Fmt.odds(Double.NaN))
        assertEquals("Pays 2.50 for each 1 staked", Fmt.pays(2.5))
        assertEquals("50%", Fmt.impliedPct(2.0)); assertEquals("—", Fmt.impliedPct(1.0))
    }

    @Test fun engineWordsAreCleanedBeforeDisplay() {
        val risk = "BELOW_BREAK_EVEN: odds 1.36 need 73.5% to break even; model gives 62.0% (expected return -6%)."
        assertEquals("The bookmaker's price implies 74% and the model gives 62%.", NeutralText.clean(risk))
        val note = "No value single: every 1/2/1X/X2 price above 1.50 is below break-even by the model. The single shown is the best value available (-6% expected return) — treat it as a weak pick."
        val out = NeutralText.clean(note).lowercase()
        for (w in listOf("value", "break-even", "edge", "weak pick")) assertFalse("$w in: $out", out.contains(w))
        assertEquals("Gap and rationale", NeutralText.clean("EDGE and rationale"))
        assertFalse(NeutralText.clean("Expected value +5%; value pick with an edge").lowercase().let { it.contains("value") || it.contains("edge") })
    }
}
