package com.rk.betanalyst.v2

import com.rk.betanalyst.engine.ml.MlProbs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class MatchSortTest {
    private val utc = ZoneId.of("UTC")
    private fun sf(h: Double?, d: Double?, a: Double?) = SharedForecast(1, "blend", h, d, a, 0.5, 0.5)
    private fun fx(id: Long, iso: String, fc: SharedForecast?, home: String = "H$id", away: String = "A$id") =
        FixtureWithForecast(id, iso, "Danish Superliga", home, away, fc)
    private fun mp(h: Double, d: Double, a: Double) = MlProbs(h, d, a, 0.5, 0.5)
    private val mineMap = HashMap<Long, MlProbs>()
    private val mine: (Long) -> MlProbs? = { mineMap[it] }
    private fun ids(l: List<FixtureWithForecast>) = l.map { it.id }

    private val list = listOf(
        fx(1, "2026-11-21T15:00:00+00:00", sf(0.50, 0.30, 0.20)),
        fx(2, "2026-11-20T12:00:00+00:00", sf(0.20, 0.25, 0.55)),
        fx(3, "2026-11-22T12:00:00+00:00", sf(0.40, 0.40, 0.20)),
        fx(4, "2026-11-19T12:00:00+00:00", null),
        fx(5, "2026-11-23T12:00:00+00:00", sf(0.50, 0.30, 0.20)), // ties with 1, later kickoff
    )

    @Test fun kickoffOrderIsDefaultAndStable() {
        assertEquals(listOf(4L, 2L, 1L, 3L, 5L), ids(MatchSortLogic.sort(list, MatchSort.DEFAULT, mine)))
    }

    @Test fun sharedStrongestFavouriteDescendingTiesByKickoffMissingLast() {
        val r = MatchSortLogic.sort(list, MatchSort(SortSource.SHARED, SortOutcome.FAVOURITE), mine)
        // 55 (id 2), 50 (id 1 before id 5 by kickoff), 40 (id 3), then no forecast (id 4)
        assertEquals(listOf(2L, 1L, 5L, 3L, 4L), ids(r))
    }

    @Test fun eachOutcomeRanksItsOwnNumber() {
        assertEquals(listOf(1L, 5L, 3L, 2L, 4L), ids(MatchSortLogic.sort(list, MatchSort(SortSource.SHARED, SortOutcome.HOME), mine)))
        // Draw: 40 (3), 30 (1, 5), 25 (2), none (4)
        assertEquals(listOf(3L, 1L, 5L, 2L, 4L), ids(MatchSortLogic.sort(list, MatchSort(SortSource.SHARED, SortOutcome.DRAW), mine)))
        // Away: 55 (2), 20 (1, 3, 5 by kickoff: 1 on 21st, 3 on 22nd, 5 on 23rd), none (4)
        assertEquals(listOf(2L, 1L, 3L, 5L, 4L), ids(MatchSortLogic.sort(list, MatchSort(SortSource.SHARED, SortOutcome.AWAY), mine)))
    }

    @Test fun myModelMissingGoesToTheEndInKickoffOrderAndNothingIsInvented() {
        mineMap.clear()
        mineMap[1] = mp(0.30, 0.30, 0.40)
        mineMap[3] = mp(0.70, 0.20, 0.10)
        val s = MatchSort(SortSource.MY_MODEL, SortOutcome.FAVOURITE)
        // 70 (3), 40 (1), then 2, 4, 5 without numbers in kickoff order: 4, 2, 5
        assertEquals(listOf(3L, 1L, 4L, 2L, 5L), ids(MatchSortLogic.sort(list, s, mine)))
        assertNull(MatchSortLogic.valueFor(list[1], s, mine))
        assertEquals(SortedValue("H3", 70), MatchSortLogic.valueFor(list[2], s, mine))
        // a match with only a shared forecast is not given a My model number
        assertNull(MatchSortLogic.value(MatchSortLogic.mine(null), SortOutcome.HOME, "a", "b"))
    }

    @Test fun myModelOutcomesUseMyModelNotShared() {
        mineMap.clear()
        mineMap[1] = mp(0.20, 0.50, 0.30)
        mineMap[2] = mp(0.60, 0.10, 0.30)
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.sort(list, MatchSort(SortSource.MY_MODEL, SortOutcome.HOME), mine)).take(2))
        assertEquals(listOf(1L, 2L), ids(MatchSortLogic.sort(list, MatchSort(SortSource.MY_MODEL, SortOutcome.DRAW), mine)).take(2))
    }

    @Test fun comparesTheNumbersAsDisplayed() {
        // 0.504 and 0.496 both show 50%: a tie, so the earlier kickoff wins
        val a = fx(1, "2026-11-21T15:00:00+00:00", sf(0.496, 0.3, 0.2))
        val b = fx(2, "2026-11-20T15:00:00+00:00", sf(0.504, 0.3, 0.2))
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.sort(listOf(a, b), MatchSort(SortSource.SHARED, SortOutcome.HOME), mine)))
    }

    @Test fun favouriteValueNamesTheTeamAndKeepsTheTieOrder() {
        assertEquals(SortedValue("Arsenal", 52), MatchSortLogic.value(Probs3(0.52, 0.26, 0.22), SortOutcome.FAVOURITE, "Arsenal", "Chelsea"))
        assertEquals(SortedValue("Chelsea", 41), MatchSortLogic.value(Probs3(0.30, 0.29, 0.41), SortOutcome.FAVOURITE, "Arsenal", "Chelsea"))
        assertEquals(SortedValue("Draw", 36), MatchSortLogic.value(Probs3(0.32, 0.36, 0.32), SortOutcome.FAVOURITE, "Arsenal", "Chelsea"))
        assertEquals(SortedValue("Arsenal", 40), MatchSortLogic.value(Probs3(0.40, 0.40, 0.20), SortOutcome.FAVOURITE, "Arsenal", "Chelsea"))
        assertNull(MatchSortLogic.value(Probs3(null, Double.NaN, null), SortOutcome.FAVOURITE, "a", "b"))
        assertNull(MatchSortLogic.value(Probs3(0.5, null, 0.5), SortOutcome.DRAW, "a", "b"))
    }

    @Test fun unreadableDatesSortLastWithinEqualNumbers() {
        val l = listOf(fx(1, "soon", sf(0.5, 0.3, 0.2)), fx(2, "2026-11-21T15:00:00+00:00", sf(0.5, 0.3, 0.2)))
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.sort(l, MatchSort(SortSource.SHARED, SortOutcome.FAVOURITE), mine)))
    }

    @Test fun sortingNeverAddsOrDropsMatches() {
        MatchSort.ALL.forEach { s -> assertEquals(ids(list).sorted(), ids(MatchSortLogic.sort(list, s, mine)).sorted()) }
        assertEquals(emptyList<FixtureWithForecast>(), MatchSortLogic.sort(emptyList(), MatchSort(SortSource.SHARED, SortOutcome.HOME), mine))
    }

    @Test fun sortChoicePersistsThroughTheKeyValueSeam() {
        val map = HashMap<String, String>()
        val kv = object : StringKv {
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { map[key] = value }
        }
        assertEquals(MatchSort.DEFAULT, MatchSortPref(kv).load())
        MatchSort.ALL.forEach { s -> MatchSortPref(kv).save(s); assertEquals(s, MatchSortPref(kv).load()) }
        MatchSortPref(kv).save(MatchSort(SortSource.MY_MODEL, SortOutcome.AWAY))
        assertEquals("MY_MODEL:AWAY", map[MatchSortPref.KEY])
        MatchSortPref(kv).save(MatchSort.DEFAULT)
        assertEquals("KICKOFF", map[MatchSortPref.KEY])
        // damaged values fall back
        listOf("", "nonsense", "SHARED:???", "KICKOFF:HOME").forEach { v ->
            map[MatchSortPref.KEY] = v
            val s = MatchSortPref(kv).load()
            assertTrue(v, s == MatchSort.DEFAULT || s == MatchSort(SortSource.SHARED, SortOutcome.FAVOURITE))
        }
        assertEquals(MatchSort(SortSource.SHARED, SortOutcome.FAVOURITE), MatchSort.decode("SHARED:???"))
        assertEquals(MatchSort.DEFAULT, MatchSort.decode("KICKOFF:HOME"))
    }

    @Test fun pillAndDescriptionsAndDateTime() {
        assertEquals("Sort", MatchSortLogic.pillLabel(MatchSort.DEFAULT))
        assertEquals("Sort: My model", MatchSortLogic.pillLabel(MatchSort(SortSource.MY_MODEL, SortOutcome.HOME)))
        assertEquals("Sort: Shared", MatchSortLogic.pillLabel(MatchSort(SortSource.SHARED, SortOutcome.DRAW)))
        assertEquals("Strongest favourite, My model", MatchSortLogic.describe(MatchSort(SortSource.MY_MODEL, SortOutcome.FAVOURITE)))
        assertEquals("Sat 21 Nov 15:00", MatchSortLogic.dateTime("2026-11-21T15:00:00+00:00", utc))
        assertEquals("soon", MatchSortLogic.dateTime("soon", utc))
        assertEquals(9, MatchSort.ALL.size)
    }

    @Test fun myModelNoteIsShortAndHonest() {
        assertEquals("My model n/a", MatchSortLogic.noMyModelNote(MyModelPhase.Error))
        assertEquals("My model n/a", MatchSortLogic.noMyModelNote(MyModelPhase.Ready(emptyMap(), 0)))
        assertEquals("My model loading", MatchSortLogic.noMyModelNote(MyModelPhase.Loading))
    }

    @Test fun sortControlMovesToASecondLineOnlyWhenCrowded() {
        assertFalse(MatchSortLogic.sortOnSecondLine(1.0f, 412, false))
        assertTrue(MatchSortLogic.sortOnSecondLine(1.0f, 412, true))
        assertFalse(MatchSortLogic.sortOnSecondLine(1.0f, 480, true))
        assertTrue(MatchSortLogic.sortOnSecondLine(1.3f, 412, false))
        assertTrue(MatchSortLogic.sortOnSecondLine(2.0f, 412, false))
        assertTrue(MatchSortLogic.sortOnSecondLine(1.0f, 340, false))
    }

    @Test fun flatRowTextStillHasDateTimeAndBothTeams() {
        listOf(null, sf(0.5, 0.3, 0.2), sf(0.2, 0.3, 0.5)).forEach { fc ->
            val t = MatchRowText.rowTexts(fx(1, "2026-11-21T15:00:00+00:00", fc, "Arsenal", "Chelsea"), utc, withDate = true)
            assertEquals("Sat 21 Nov 15:00", t.time); assertEquals("Arsenal", t.home); assertEquals("Chelsea", t.away)
        }
        listOf(360, 412).forEach { w -> assertTrue(MatchRowText.teamColumnDp(w, false, flat = true) >= MatchRowText.MIN_TEAM_DP) }
        assertTrue(MatchRowText.teamColumnDp(320, true, flat = true) >= MatchRowText.MIN_TEAM_DP)
    }

    @Test fun expandedStripTextForAllMyModelStates() {
        val fc = sf(0.58, 0.23, 0.19)
        assertEquals(Triple("58%", "23%", "19%"), ExpandedStrip.sharedCells(fc))
        assertEquals(Triple("-", "23%", "-"), ExpandedStrip.sharedCells(sf(null, 0.23, Double.NaN)))
        val ready = MyModelPhase.Ready(mapOf(7L to MyModelResult.Ready(mp(0.31, 0.29, 0.40), false, false), 8L to MyModelResult.NotCovered, 9L to MyModelResult.TeamNotMatched), 10)
        assertEquals(MyCells.Numbers("31%", "29%", "40%"), ExpandedStrip.myCells(ready, 7))
        assertEquals(MyCells.Note("n/a", MyModelText.NOT_COVERED), ExpandedStrip.myCells(ready, 8))
        assertEquals(MyCells.Note("n/a", MyModelText.TEAM_NOT_MATCHED), ExpandedStrip.myCells(ready, 9))
        assertEquals(MyCells.Note("n/a", MyModelText.NOT_AVAILABLE_FOR_MATCH), ExpandedStrip.myCells(ready, 99))
        assertEquals(MyCells.Note("n/a", MyModelText.NOT_AVAILABLE), ExpandedStrip.myCells(MyModelPhase.Error, 7))
        assertEquals("loading...", (ExpandedStrip.myCells(MyModelPhase.Loading, 7) as MyCells.Note).short)
        assertEquals("catching up", (ExpandedStrip.myCells(MyModelPhase.CatchingUp(4), 7) as MyCells.Note).short)
        assertNull(ExpandedStrip.myProbs(MyModelPhase.Loading, 7))
        assertEquals(0.40, ExpandedStrip.myProbs(ready, 7)!!.away, 0.0)
        assertNull(ExpandedStrip.myProbs(ready, 8))
    }

    @Test fun expandedStripSpokenSentence() {
        val fc = sf(0.58, 0.23, 0.19)
        assertEquals(
            "Danish Superliga, Shared forecast: home 58 percent, draw 23 percent, away 19 percent, My model does not cover this competition.",
            ExpandedStrip.spoken("Danish Superliga", fc, ExpandedStrip.myCells(MyModelPhase.Ready(mapOf(1L to MyModelResult.NotCovered), 0), 1)),
        )
        val withMine = ExpandedStrip.spoken("X", fc, MyCells.Numbers("31%", "29%", "40%"))
        assertTrue(withMine, withMine.endsWith("My model: home 31 percent, draw 29 percent, away 40 percent"))
    }

    @Test fun newWordingIsPlainShortAndHasNoBannedWords() {
        val banned = listOf("sure thing", "guaranteed", "easy money", "bet now", "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge", "tip", "tips", "pick", "odds")
        val words = listOf("tail", "kind", "blend", "mass", "probability", "implied", "kelly", "ev")
        (MatchSortLogic.allStrings + ExpandedStrip.allStrings).forEach { t ->
            val s = t.lowercase()
            assertTrue("long: $t", t.length <= 60)
            val tokens = s.split(Regex("\\W+"))
            banned.forEach { w -> assertFalse("'$w' in: $t", if (w.contains(' ')) s.contains(w) else tokens.contains(w)) }
            words.forEach { w -> assertFalse("'$w' in: $t", tokens.contains(w)) }
        }
    }
}
