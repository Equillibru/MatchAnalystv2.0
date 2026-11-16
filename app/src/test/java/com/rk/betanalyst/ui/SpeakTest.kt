package com.rk.betanalyst.ui

import com.rk.betanalyst.ui.common.Speak
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeakTest {
    @Test fun sentenceTiesNumbersToTheMatch() {
        assertEquals(
            "Arsenal v Chelsea, Home win, odds 2.00, model chance 62 percent, gap plus 12 points",
            Speak.pick("Arsenal v Chelsea", "Home win", 2.0, 0.62, 12),
        )
    }

    @Test fun missingPartsAreLeftOutNotInvented() {
        assertEquals("A v B, Draw", Speak.pick("A v B", "Draw", null, null, null))
        assertNull(Speak.percent(null)); assertNull(Speak.odds(Double.NaN)); assertNull(Speak.gap(null))
    }

    @Test fun gapIsSpokenWithWordsNotSymbols() {
        assertEquals("gap plus 1 point", Speak.gap(1)); assertEquals("gap minus 6 points", Speak.gap(-6)); assertEquals("gap zero points", Speak.gap(0))
    }
}
