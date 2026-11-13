package com.rk.betanalyst.data

import com.rk.betanalyst.core.Market
import com.rk.betanalyst.core.SettledSelection
import com.rk.betanalyst.core.SuggestionSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3 must read everything v1.2 saved on the phone (DB version 1, JSON bodies without the new fields). */
class StoredDataCompatTest {

    // A SuggestionSet body exactly as v1.2 wrote it (no flags/competition/learnedProbability/modelViews/competitions).
    private val v12Body = """
        {"id":0,"scanRequestId":5,"tournamentId":1,"createdAt":1762732620000,
         "single":{"fixtureId":"odds:abc","matchLabel":"Armenia v Cyprus","kickoff":1762966800000,"market":"DOUBLE_CHANCE",
                   "pick":"1X","line":null,"odds":1.36,"fairOdds":1.449,"marketProbability":0.70,"modelProbability":0.69,
                   "reasons":["r"],"risks":[],"edge":false},
         "singleAlternatives":[],"sameGameBuilder":null,"multiBuilders":[],"stakeSuggestion":5.0,
         "notes":["n"],"aiReview":null}
    """.trimIndent()

    @Test
    fun v12SuggestionBodyStillDecodes() {
        val e = SuggestionSetEntity(id = 9, scanRequestId = 5, tournamentId = 1, createdAt = 1L, bodyJson = v12Body)
        val s: SuggestionSet? = e.toModelOrNull()
        assertNotNull(s)
        s!!
        assertEquals("1X", s.single!!.pick)
        assertTrue(s.single!!.flags.isEmpty())
        assertNull(s.single!!.learnedProbability)
        assertTrue(s.modelViews.isEmpty())
        assertTrue(s.competitions.isEmpty())
    }

    @Test
    fun v12SettledRowDecodesWithoutLearnedProbability() {
        val e = SettledEntity(id = 1, market = "MATCH_RESULT", pick = "1", predicted = 0.62, marketProbability = null,
            won = true, flagsJson = "[\"RESULT_HOME\"]", settledAt = 1L)
        val s = e.toModelOrNull()!!
        assertEquals(listOf("RESULT_HOME"), s.flags)
        assertNull(s.learnedProbability)
    }

    @Test
    fun learnedProbabilityRoundTripsThroughFlags() {
        val s = SettledSelection(market = Market.BTTS, pick = "BTTS Yes", predicted = 0.55, marketProbability = 0.5,
            won = false, flags = listOf("DRAW_RISK"), settledAt = 7L, learnedProbability = 0.4321)
        val back = s.toEntity().toModelOrNull()!!
        assertEquals(listOf("DRAW_RISK"), back.flags)
        assertEquals(0.4321, back.learnedProbability!!, 0.0)
        assertEquals(s, back)
    }
}
