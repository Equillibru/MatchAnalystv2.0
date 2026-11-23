package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class TipsTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 11, 18)
    private val now = Instant.parse("2026-11-18T10:00:00Z").toEpochMilli()

    private fun sf(h: Double?, d: Double?, a: Double?, withDc: Boolean = true) = SharedForecast(
        1, "blend", h, d, a, 0.5, 0.5,
        dc1X = if (withDc && h != null && d != null) h + d else null,
        dcX2 = if (withDc && d != null && a != null) d + a else null,
        dc12 = if (withDc && h != null && a != null) h + a else null,
    )
    private fun od(home: Double? = null, draw: Double? = null, away: Double? = null, dc1X: Double? = null, dcX2: Double? = null, dc12: Double? = null) =
        ServerOdds(home, draw, away, null, null, dc1X = dc1X, dcX2 = dcX2, dc12 = dc12)
    private fun fx(id: Long, iso: String, shared: SharedForecast?, odds: ServerOdds?, home: String = "H$id", away: String = "A$id") =
        FixtureWithForecast(id, iso, "LaLiga", home, away, shared, odds = odds)
    private fun mp(h: Double, d: Double, a: Double) = MlProbs(h, d, a, 0.5, 0.5)
    private val mineMap = HashMap<Long, MlProbs>()
    private val mine: (Long) -> MlProbs? = { mineMap[it] }
    private fun pick(l: List<FixtureWithForecast>, source: TipSource = TipSource.AUTO, filter: MatchFilter = MatchFilter.TODAY) =
        TipsLogic.select(l, now, today, source, mine, filter, utc)
    private val kick = "2026-11-18T18:00:00+00:00"

    // --- threshold ---------------------------------------------------------------------------------------------------------

    @Test fun thresholdIsOneThirtyFiveInclusive() {
        assertTrue(TipsLogic.qualifies(1.35))
        assertFalse(TipsLogic.qualifies(1.34))
        assertTrue(TipsLogic.qualifies(1.36))
        assertTrue(TipsLogic.qualifies(1.349)) // shows as 1.35, so it counts
        assertFalse(TipsLogic.qualifies(1.3449))
        assertFalse(TipsLogic.qualifies(null)); assertFalse(TipsLogic.qualifies(1.0)); assertFalse(TipsLogic.qualifies(Double.NaN)); assertFalse(TipsLogic.qualifies(0.0))
        val f = fx(1, kick, sf(0.6, 0.25, 0.15), od(home = 1.35))
        assertEquals(TipPick.HOME, TipsLogic.bestFor(f, TipSource.SHARED, mine)!!.pick)
        assertNull(TipsLogic.bestFor(fx(1, kick, sf(0.6, 0.25, 0.15), od(home = 1.34)), TipSource.SHARED, mine))
    }

    // --- pick types --------------------------------------------------------------------------------------------------------

    @Test fun everyAllowedPickTypeCanBeChosen() {
        val s = sf(0.45, 0.30, 0.25)
        val cases = listOf(
            od(home = 2.0) to TipPick.HOME, od(away = 2.0) to TipPick.AWAY,
            od(dc1X = 1.5) to TipPick.DC_1X, od(dcX2 = 1.8) to TipPick.DC_X2, od(dc12 = 1.4) to TipPick.DC_12,
        )
        for ((o, expected) in cases) {
            val t = TipsLogic.bestFor(fx(1, kick, s, o), TipSource.SHARED, mine)
            assertNotNull(expected.name, t)
            assertEquals(expected, t!!.pick)
            assertEquals(TipBasis.SHARED, t.basis)
        }
    }

    @Test fun aDrawOnItsOwnIsNeverAPick() {
        assertNull(TipsLogic.bestFor(fx(1, kick, sf(0.3, 0.5, 0.2), od(draw = 3.2)), TipSource.SHARED, mine))
        assertEquals(setOf("1", "2", "1X", "X2", "12"), TipPick.values().map { it.code }.toSet())
    }

    @Test fun anOutcomeWithoutAStoredQuoteIsSkippedNotInvented() {
        // Probability exists for everything, quote only for the away win.
        val t = TipsLogic.bestFor(fx(1, kick, sf(0.6, 0.25, 0.15), od(away = 5.0)), TipSource.SHARED, mine)
        assertEquals(TipPick.AWAY, t!!.pick)
        assertNull(TipsLogic.bestFor(fx(1, kick, sf(0.6, 0.25, 0.15), null), TipSource.SHARED, mine))
        assertNull(TipsLogic.bestFor(fx(1, kick, null, od(home = 2.0)), TipSource.SHARED, mine))
    }

    @Test fun highestModelProbabilityWinsAmongQualifyingPicks() {
        // 1X (85%) beats 1 (60%) when both quotes qualify; the 12 pick is the likeliest but its quote is below the threshold.
        val s = sf(0.60, 0.25, 0.15)
        val t = TipsLogic.bestFor(fx(1, kick, s, od(home = 1.60, dc1X = 1.36, dc12 = 1.20)), TipSource.SHARED, mine)!!
        assertEquals(TipPick.DC_1X, t.pick); assertEquals(85, t.percent); assertEquals(1.36, t.quote, 0.0)
        // Without the 1X quote the next best qualifying pick is 1.
        assertEquals(TipPick.HOME, TipsLogic.bestFor(fx(1, kick, s, od(home = 1.60, dc12 = 1.20)), TipSource.SHARED, mine)!!.pick)
    }

    @Test fun inAPerMatchTieTheHigherQuoteWinsThenTheFixedOrder() {
        // Both 1 and 12 shown as 50 percent: higher quote wins.
        val s = SharedForecast(1, "blend", 0.50, 0.30, 0.20, 0.5, 0.5, dc1X = 0.50, dcX2 = 0.10, dc12 = 0.50)
        assertEquals(TipPick.DC_12, TipsLogic.bestFor(fx(1, kick, s, od(home = 1.80, dc12 = 1.90)), TipSource.SHARED, mine)!!.pick)
        assertEquals(TipPick.HOME, TipsLogic.bestFor(fx(1, kick, s, od(home = 1.90, dc12 = 1.80)), TipSource.SHARED, mine)!!.pick)
        // Same quote too: 1 comes before 12 in the order 1, 2, 1X, X2, 12.
        assertEquals(TipPick.HOME, TipsLogic.bestFor(fx(1, kick, s, od(home = 1.80, dc12 = 1.80)), TipSource.SHARED, mine)!!.pick)
    }

    // --- source ------------------------------------------------------------------------------------------------------------

    @Test fun autoUsesMyModelWhereItCoversTheMatchElseShared() {
        mineMap.clear(); mineMap[1] = mp(0.70, 0.20, 0.10)
        val l = listOf(
            fx(1, kick, sf(0.40, 0.30, 0.30), od(home = 1.80)),
            fx(2, kick, sf(0.55, 0.25, 0.20), od(home = 1.80)),
        )
        val r = pick(l)
        val t1 = r.tips.first { it.fixture.id == 1L }; val t2 = r.tips.first { it.fixture.id == 2L }
        assertEquals(TipBasis.MY_MODEL, t1.basis); assertEquals(70, t1.percent)
        assertEquals(TipBasis.SHARED, t2.basis); assertEquals(55, t2.percent)
        assertEquals(listOf(1L, 2L), r.tips.map { it.fixture.id })
    }

    @Test fun forcedSourcesUseOnlyThatSource() {
        mineMap.clear(); mineMap[1] = mp(0.70, 0.20, 0.10)
        val l = listOf(fx(1, kick, sf(0.40, 0.30, 0.30), od(home = 1.80)), fx(2, kick, sf(0.55, 0.25, 0.20), od(home = 1.80)))
        val my = pick(l, TipSource.MY_MODEL)
        assertEquals(listOf(1L), my.tips.map { it.fixture.id }); assertEquals(TipBasis.MY_MODEL, my.tips[0].basis)
        val sh = pick(l, TipSource.SHARED)
        assertEquals(listOf(2L, 1L), sh.tips.map { it.fixture.id }); assertTrue(sh.tips.all { it.basis == TipBasis.SHARED })
        assertEquals(40, sh.tips.first { it.fixture.id == 1L }.percent) // Shared number, although My model covers match 1
    }

    @Test fun mySharedDoubleChanceIsNeverDerivedOnThePhone() {
        // Shared has no double-chance numbers: a 1X quote cannot be tipped from Shared, but can from My model (sums).
        val l = fx(1, kick, sf(0.5, 0.3, 0.2, withDc = false), od(dc1X = 1.5))
        assertNull(TipsLogic.bestFor(l, TipSource.SHARED, mine))
        mineMap.clear(); mineMap[1] = mp(0.5, 0.3, 0.2)
        val t = TipsLogic.bestFor(l, TipSource.AUTO, mine)!!
        assertEquals(TipPick.DC_1X, t.pick); assertEquals(80, t.percent); assertEquals(TipBasis.MY_MODEL, t.basis)
    }

    // --- ranking -----------------------------------------------------------------------------------------------------------

    @Test fun topFiveByProbabilityDescending() {
        mineMap.clear()
        val l = (1..7).map { i -> fx(i.toLong(), kick, sf(0.40 + i * 0.05, 0.1, 0.1), od(home = 1.50)) }
        val r = pick(l)
        assertEquals(5, r.tips.size)
        assertEquals(listOf(7L, 6L, 5L, 4L, 3L), r.tips.map { it.fixture.id })
        assertNull(r.reason)
    }

    @Test fun rankingTieBreaksKickoffThenQuoteThenId() {
        mineMap.clear()
        val s = sf(0.60, 0.25, 0.15)
        val l = listOf(
            fx(10, "2026-11-18T20:00:00+00:00", s, od(home = 1.50)),
            fx(11, "2026-11-18T15:00:00+00:00", s, od(home = 1.50)), // earlier kickoff first
            fx(12, "2026-11-18T19:00:00+00:00", s, od(home = 1.70)), // same percent, later kickoff than 11 but earlier than 10
            fx(13, "2026-11-18T19:00:00+00:00", s, od(home = 1.60)), // same kickoff as 12, lower quote
            fx(9, "2026-11-18T19:00:00+00:00", s, od(home = 1.60)),  // same kickoff and quote as 13, lower id
        )
        assertEquals(listOf(11L, 12L, 9L, 13L, 10L), pick(l).tips.map { it.fixture.id })
    }

    @Test fun rankingUsesTheShownWholePercent() {
        mineMap.clear()
        // 0.601 and 0.604 both show 60: the earlier kickoff goes first although its raw number is lower.
        val l = listOf(
            fx(1, "2026-11-18T20:00:00+00:00", sf(0.604, 0.2, 0.196), od(home = 1.5)),
            fx(2, "2026-11-18T15:00:00+00:00", sf(0.601, 0.2, 0.199), od(home = 1.5)),
        )
        assertEquals(listOf(2L, 1L), pick(l).tips.map { it.fixture.id })
    }

    // --- empty states ------------------------------------------------------------------------------------------------------

    @Test fun noneQualifyingGivesAReasonNotInventedTips() {
        mineMap.clear()
        val noneReach = pick(listOf(fx(1, kick, sf(0.6, 0.25, 0.15), od(home = 1.30, away = 1.20, dc1X = 1.10))))
        assertTrue(noneReach.tips.isEmpty()); assertEquals(NoTipsReason.NONE_REACH, noneReach.reason); assertEquals(today, noneReach.day)
        val noQuotes = pick(listOf(fx(1, kick, sf(0.6, 0.25, 0.15), null)))
        assertEquals(NoTipsReason.NO_QUOTES, noQuotes.reason)
        val noMy = pick(listOf(fx(1, kick, sf(0.6, 0.25, 0.15), od(home = 2.0))), TipSource.MY_MODEL)
        assertEquals(NoTipsReason.NO_MY_MODEL, noMy.reason)
        val none = pick(emptyList())
        assertNull(none.day); assertEquals(NoTipsReason.NO_MATCHES, none.reason)
        assertEquals("No tips today", TipsText.noTips(noneReach.day, today))
        assertTrue(TipsText.reason(NoTipsReason.NONE_REACH).contains("1.35"))
    }

    // --- started matches and the day ---------------------------------------------------------------------------------------

    @Test fun matchesAlreadyStartedAreExcluded() {
        mineMap.clear()
        val started = fx(1, "2026-11-18T09:00:00+00:00", sf(0.9, 0.05, 0.05), od(home = 1.50))
        val atKickoff = fx(2, "2026-11-18T10:00:00+00:00", sf(0.9, 0.05, 0.05), od(home = 1.50)) // kickoff == now: started
        val later = fx(3, kick, sf(0.5, 0.3, 0.2), od(home = 1.90))
        assertEquals(listOf(3L), pick(listOf(started, atKickoff, later)).tips.map { it.fixture.id })
    }

    @Test fun ifNothingIsLeftTodayTheNextDayWithMatchesIsUsed() {
        mineMap.clear()
        val started = fx(1, "2026-11-18T09:00:00+00:00", sf(0.9, 0.05, 0.05), od(home = 1.50))
        val thu = fx(2, "2026-11-19T19:00:00+00:00", sf(0.5, 0.3, 0.2), od(home = 1.90))
        val fri = fx(3, "2026-11-20T19:00:00+00:00", sf(0.7, 0.2, 0.1), od(home = 1.50))
        val r = pick(listOf(started, fri, thu))
        assertEquals(LocalDate.of(2026, 11, 19), r.day); assertEquals(listOf(2L), r.tips.map { it.fixture.id })
        assertEquals("No tips tomorrow", TipsText.noTips(r.day, today))
        assertEquals("No tips for Fri 20 Nov", TipsText.noTips(LocalDate.of(2026, 11, 20), today))
    }

    @Test fun todayWinsOverLaterDaysEvenWithWeakerTips() {
        mineMap.clear()
        val a = fx(1, kick, sf(0.4, 0.3, 0.3), od(home = 1.90))
        val b = fx(2, "2026-11-19T19:00:00+00:00", sf(0.8, 0.1, 0.1), od(home = 1.40))
        assertEquals(listOf(1L), pick(listOf(a, b)).tips.map { it.fixture.id })
    }

    @Test fun tomorrowAndWeekendFiltersAskForThoseDays() {
        mineMap.clear()
        val today1 = fx(1, kick, sf(0.5, 0.3, 0.2), od(home = 1.90))
        val tom = fx(2, "2026-11-19T19:00:00+00:00", sf(0.5, 0.3, 0.2), od(home = 1.90))
        val sat = fx(3, "2026-11-21T19:00:00+00:00", sf(0.5, 0.3, 0.2), od(home = 1.90))
        val l = listOf(today1, tom, sat)
        assertEquals(LocalDate.of(2026, 11, 19), pick(l, filter = MatchFilter.TOMORROW).day)
        assertEquals(LocalDate.of(2026, 11, 21), pick(l, filter = MatchFilter.WEEKEND).day)
        assertEquals(today, pick(l, filter = MatchFilter.ALL).day)
        assertNull(pick(listOf(today1), filter = MatchFilter.TOMORROW).day)
    }

    @Test fun unreadableKickoffIsNotATip() {
        mineMap.clear()
        assertTrue(pick(listOf(fx(1, "soon", sf(0.6, 0.2, 0.2), od(home = 1.5)))).tips.isEmpty())
    }

    // --- wording, persistence ----------------------------------------------------------------------------------------------

    @Test fun pickLabelsAndCardLines() {
        val f = fx(1, kick, sf(0.62, 0.2, 0.18), od(home = 1.45), "Arsenal", "Chelsea")
        val t = TipsLogic.bestFor(f, TipSource.SHARED, mine)!!
        assertEquals("Arsenal to win", TipsText.pickLabel(t))
        assertEquals("62%  ·  1.45  ·  Shared", TipsText.statLine(t))
        assertEquals("1X · Home or draw", TipPick.DC_1X.label("A", "B"))
        assertEquals("X2 · Draw or away", TipPick.DC_X2.label("A", "B"))
        assertEquals("12 · Home or away", TipPick.DC_12.label("A", "B"))
        assertEquals("Chelsea to win", TipPick.AWAY.label("Arsenal", "Chelsea"))
        assertTrue(TipsText.spoken(t, "18:00").contains("62 percent"))
        assertEquals("Tips of the day  ·  Today", TipsText.heading(today, today))
    }

    @Test fun neverAnyPromotionalWordAndTheRuleIsExplained() {
        // The owner asked for the words "Tips of the day" and "tip", so only the rest of the house list is scanned.
        val banned = listOf("sure thing", "guaranteed", "easy money", "bet now", "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge", "banker", "can't lose")
        for (t in TipsText.all) {
            val s = t.lowercase()
            banned.forEach { w -> assertFalse("'$w' in: $t", s.contains(w)) }
        }
        val info = TipsText.INFO_BODY
        assertTrue(info.contains("1.35")); assertTrue(info.contains("not betting advice")); assertTrue(info.contains("virtual"))
        assertTrue(info.contains("My model")); assertTrue(info.contains("Shared"))
    }

    @Test fun collapsedAndSourceAreRememberedAndBadValuesFallBack() {
        val m = HashMap<String, String>()
        val kv = object : StringKv { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }
        val p = TipsPref(kv)
        assertFalse(p.collapsed()); assertEquals(TipSource.AUTO, p.source())
        p.setCollapsed(true); p.setSource(TipSource.MY_MODEL)
        val again = TipsPref(kv)
        assertTrue(again.collapsed()); assertEquals(TipSource.MY_MODEL, again.source())
        m[TipsPref.KEY_SOURCE] = "NONSENSE"; assertEquals(TipSource.AUTO, again.source())
        assertEquals(TipSource.MY_MODEL, TipSource.AUTO.next()); assertEquals(TipSource.SHARED, TipSource.MY_MODEL.next()); assertEquals(TipSource.AUTO, TipSource.SHARED.next())
    }

    @Test fun tipFocusHighlightsOnlyTheTappedMatch() {
        TipFocus.clear(); assertNull(TipFocus.codeFor(1))
        TipFocus.set(1, "1X"); assertEquals("1X", TipFocus.codeFor(1)); assertNull(TipFocus.codeFor(2))
        TipFocus.clear(); assertNull(TipFocus.codeFor(1))
    }

    // --- uniform cards (owner, 20 Nov: names wrapped, clipped, cut off) ----------------------------------------------------------

    private fun tipOf(home: String, away: String, id: Long = 1): Tip {
        val f = fx(id, kick, sf(0.6, 0.25, 0.15), od(home = 1.45), home, away)
        return TipsLogic.bestFor(f, TipSource.SHARED, mine)!!
    }

    @Test fun everyCardHasTheSameFourLinesWhateverTheNames() {
        val names = listOf(
            "Lyon" to "Nice",
            "ES Troyes AC" to "Le Havre AC",
            "Cercle Brugge Koninklijke Sportvereniging" to "Royal Union Saint-Gilloise Bruxelles",
            "A\nB" to "  C   D  ",
        )
        for ((h, a) in names) {
            val lines = TipsText.cardLines(tipOf(h, a), "18:00")
            assertEquals(TipsText.CARD_LINES, lines.size)
            lines.forEach { l -> assertFalse("a line has a line break: $l", l.contains('\n')) }
            assertEquals("18:00", lines[0])
            assertTrue(lines[1].contains(" v "))
            assertEquals("60%  ·  1.45  ·  Shared", lines[3])
        }
    }

    @Test fun longOrOddNamesStayOnOneLineAndAreNeverCutByTheApp() {
        val t = tipOf("Cercle Brugge Koninklijke Sportvereniging", "Royal Union Saint-Gilloise")
        assertEquals("Cercle Brugge Koninklijke Sportvereniging v Royal Union Saint-Gilloise", TipsText.matchLine(t)) // the screen adds the ellipsis
        assertEquals("A B v C D", TipsText.matchLine(tipOf("A\nB", " C\u00A0 D ")))
        assertEquals("Le Havre AC to win", TipsText.cardLines(tipOf("ES Troyes AC", "Le Havre AC").copy(pick = TipPick.AWAY), "18:00")[2])
        // TalkBack still hears the full names.
        assertTrue(TipsText.spoken(t, "18:00").contains("Cercle Brugge Koninklijke Sportvereniging v Royal Union Saint-Gilloise"))
    }

    @Test fun cardSizeIsTheSameForAllCardsAndGrowsOnlyWithFontScale() {
        assertEquals(TipsText.cardWidthDp(412), TipsText.cardWidthDp(412))
        val h = listOf(1f, 1.15f, 1.3f, 1.5f, 2f).map { TipsText.cardHeightDp(it) }
        assertEquals(h.sorted(), h)                       // never shrinks as text grows
        assertTrue(h.last() > h.first())
        assertEquals(TipsText.cardHeightDp(1f), TipsText.cardHeightDp(0.8f))   // small text does not make a shorter, different card
        // 4 lines at 200%: 12 + 12 + 14 + 12 sp at 1.2 line height, doubled, plus padding and gaps, must fit.
        assertTrue(TipsText.cardHeightDp(2f) >= ((12 + 12 + 14 + 12) * 1.25 * 2 + 22).toInt())
        assertTrue(TipsText.cardHeightDp(1f) in 80..100)
    }

    @Test fun nextCardAlwaysPeeksOnPhonesFromSmallToLarge() {
        for (screen in listOf(320, 360, 392, 412, 480)) {
            val w = TipsText.cardWidthDp(screen)
            assertTrue("screen $screen card $w", w in TipsText.CARD_MIN_DP..TipsText.CARD_MAX_DP)
            // 8 dp list padding + card + 8 dp gap leaves room for a peek of the next card (at least about 24 dp) on 360 dp and wider.
            if (screen >= 360) assertTrue("screen $screen", screen - 8 - w - 8 >= 24)
        }
        // 412 dp (S22 Ultra class): one card, then a 44 dp peek.
        assertEquals(412 - 16 - TipsText.CARD_PEEK_DP - 8, TipsText.cardWidthDp(412))
    }
}
