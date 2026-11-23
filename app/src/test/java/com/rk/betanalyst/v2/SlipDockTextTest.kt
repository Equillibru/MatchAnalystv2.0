package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class SlipDockTextTest {
    private val z = ZoneId.of("Europe/Madrid")
    private fun leg(fx: Long, title: String, odds: Double, iso: String, key: String = "$fx:$title") =
        ServerLeg(key, fx, "Home$fx v Away$fx", iso, title, "double_chance", "1X", null, odds)

    @Test fun emptySlipShowsNothing() { assertNull(SlipDockText.collapsed(emptyList(), z)) }

    @Test fun onePickShowsPickMatchAndQuote() {
        val c = SlipDockText.collapsed(listOf(leg(1, "Brentford FC or draw", 1.35, "2026-11-23T20:00:00Z")), z)!!
        assertEquals("Brentford FC or draw", c.title)
        assertEquals("Home1 v Away1  ·  Mon 21:00", c.subtitle)
        assertEquals("1.35", c.odds)
    }

    @Test fun severalPicksShowCountFirstKickoffAndCombinedQuote() {
        val c = SlipDockText.collapsed(listOf(
            leg(1, "a", 1.35, "2026-11-23T20:00:00Z"), leg(2, "b", 1.29, "2026-11-23T19:45:00Z"), leg(3, "c", 1.28, "2026-11-23T17:00:00Z"),
        ), z)!!
        assertEquals("3 picks", c.title); assertEquals("From Mon 18:00", c.subtitle); assertEquals("2.23", c.odds)
    }

    @Test fun picksInOneMatchLeaveTheQuoteToTheServer() {
        val c = SlipDockText.collapsed(listOf(leg(1, "a", 1.35, "2026-11-23T20:00:00Z"), leg(1, "b", 1.9, "2026-11-23T20:00:00Z")), z)!!
        assertEquals("2 picks · 1 match", c.title); assertEquals("-", c.odds)
    }
}
