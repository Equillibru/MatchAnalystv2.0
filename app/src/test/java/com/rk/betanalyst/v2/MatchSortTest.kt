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
    private fun sfAll(h: Double, d: Double, a: Double, o: Double, b: Double?) =
        SharedForecast(1, "blend", h, d, a, o, b, dc1X = h + d, dcX2 = d + a, dc12 = h + a, under25 = 1 - o)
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
        assertEquals(listOf(4L, 2L, 1L, 3L, 5L), ids(MatchSortLogic.apply(list, MatchSort.DEFAULT, mine)))
    }

    @Test fun sharedHomeDescendingTiesByKickoffMissingLast() {
        val r = MatchSortLogic.apply(list, MatchSort(SortSource.SHARED, SortMarket.HOME), mine)
        // 50 (id 1 before id 5 by kickoff), 40 (id 3), 20 (id 2), then no forecast (id 4)
        assertEquals(listOf(1L, 5L, 3L, 2L, 4L), ids(r))
    }

    @Test fun eachOutcomeRanksItsOwnNumber() {
        assertEquals(listOf(1L, 5L, 3L, 2L, 4L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.SHARED, SortMarket.HOME), mine)))
        // Draw: 40 (3), 30 (1, 5), 25 (2), none (4)
        assertEquals(listOf(3L, 1L, 5L, 2L, 4L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.SHARED, SortMarket.DRAW), mine)))
        // Away: 55 (2), 20 (1, 3, 5 by kickoff: 1 on 21st, 3 on 22nd, 5 on 23rd), none (4)
        assertEquals(listOf(2L, 1L, 3L, 5L, 4L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.SHARED, SortMarket.AWAY), mine)))
    }

    @Test fun myModelMissingGoesToTheEndInKickoffOrderAndNothingIsInvented() {
        mineMap.clear()
        mineMap[1] = mp(0.30, 0.30, 0.40)
        mineMap[3] = mp(0.70, 0.20, 0.10)
        val s = MatchSort(SortSource.MY_MODEL, SortMarket.HOME)
        // 70 (3), 30 (1), then 2, 4, 5 without numbers in kickoff order: 4, 2, 5
        assertEquals(listOf(3L, 1L, 4L, 2L, 5L), ids(MatchSortLogic.apply(list, s, mine)))
        assertNull(MatchSortLogic.valueFor(list[1], s, mine))
        assertEquals(SortedValue("1", 70), MatchSortLogic.valueFor(list[2], s, mine))
        // a match with only a shared forecast is not given a My model number
        assertNull(MatchSortLogic.value(MatchSortLogic.mine(null), SortMarket.HOME, "a", "b"))
    }

    @Test fun myModelOutcomesUseMyModelNotShared() {
        mineMap.clear()
        mineMap[1] = mp(0.20, 0.50, 0.30)
        mineMap[2] = mp(0.60, 0.10, 0.30)
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.MY_MODEL, SortMarket.HOME), mine)).take(2))
        assertEquals(listOf(1L, 2L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.MY_MODEL, SortMarket.DRAW), mine)).take(2))
    }

    @Test fun comparesTheNumbersAsDisplayed() {
        // 0.504 and 0.496 both show 50%: a tie, so the earlier kickoff wins
        val a = fx(1, "2026-11-21T15:00:00+00:00", sf(0.496, 0.3, 0.2))
        val b = fx(2, "2026-11-20T15:00:00+00:00", sf(0.504, 0.3, 0.2))
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.apply(listOf(a, b), MatchSort(SortSource.SHARED, SortMarket.HOME), mine)))
    }

    @Test fun unreadableDatesSortLastWithinEqualNumbers() {
        val l = listOf(fx(1, "soon", sf(0.5, 0.3, 0.2)), fx(2, "2026-11-21T15:00:00+00:00", sf(0.5, 0.3, 0.2)))
        assertEquals(listOf(2L, 1L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, SortMarket.HOME), mine)))
    }

    private val someSorts = listOf(
        MatchSort.DEFAULT,
        MatchSort(onlyCovered = true),
        MatchSort(SortSource.MY_MODEL, null),
    ) + SortSource.values().flatMap { src -> SortMarket.values().flatMap { m ->
        listOf(MatchSort(src, m), MatchSort(src, m, SortOrder.LOW_FIRST, 60, true), MatchSort(src, m, SortOrder.HIGH_FIRST, 40, false))
    } }

    @Test fun sortingNeverAddsInventsOrDuplicates() {
        someSorts.forEach { s ->
            val out = ids(MatchSortLogic.apply(list, s, mine))
            assertEquals(out.distinct(), out)
            assertTrue(ids(list).containsAll(out))
            // without a filter nothing is dropped
            if (!s.onlyCovered && !s.minActive) assertEquals(ids(list).sorted(), out.sorted())
        }
        assertEquals(emptyList<FixtureWithForecast>(), MatchSortLogic.apply(emptyList(), MatchSort(SortSource.SHARED, SortMarket.HOME), mine))
    }

    @Test fun sortChoicePersistsThroughTheKeyValueSeam() {
        val map = HashMap<String, String>()
        val kv = object : StringKv {
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { map[key] = value }
        }
        assertEquals(MatchSort.DEFAULT, MatchSortPref(kv).load())
        someSorts.forEach { s -> MatchSortPref(kv).save(s); assertEquals(s.normalised(), MatchSortPref(kv).load()) }
        MatchSortPref(kv).save(MatchSort(SortSource.MY_MODEL, SortMarket.OVER25, SortOrder.LOW_FIRST, 60, true))
        assertEquals("MY_MODEL:OVER25:LOW_FIRST:60:1", map[MatchSortPref.KEY])
        assertEquals(MatchSort(SortSource.MY_MODEL, SortMarket.OVER25, SortOrder.LOW_FIRST, 60, true), MatchSortPref(kv).load())
        MatchSortPref(kv).save(MatchSort.DEFAULT)
        assertEquals("SHARED:NONE:HIGH_FIRST:0:0", map[MatchSortPref.KEY])
        // the first version saved "KICKOFF" or "SHARED:HOME"; both still load
        map[MatchSortPref.KEY] = "KICKOFF"
        assertEquals(MatchSort.DEFAULT, MatchSortPref(kv).load())
        map[MatchSortPref.KEY] = "MY_MODEL:AWAY"
        assertEquals(MatchSort(SortSource.MY_MODEL, SortMarket.AWAY), MatchSortPref(kv).load())
        // damaged values fall back to the default; an odd percentage or order falls back for that field only
        listOf("", "nonsense", "SHARED:???", "KICKOFF:HOME", "MY_MODEL", ":::", "SHARED:HOME:UP:55:x").forEach { v ->
            map[MatchSortPref.KEY] = v
            val s = MatchSortPref(kv).load()
            assertTrue(v, s == MatchSort.DEFAULT || (s.market == SortMarket.HOME && s.minPercent == 0 && s.order == SortOrder.HIGH_FIRST && !s.onlyCovered))
        }
        // the sheet that had "Strongest favourite" saved it as FAVOURITE: the other choices survive, the ranking goes back to kickoff
        assertEquals(MatchSort(SortSource.MY_MODEL, null, onlyCovered = true), MatchSort.decode("MY_MODEL:FAVOURITE:LOW_FIRST:60:1"))
        assertEquals(MatchSort.DEFAULT, MatchSort.decode("SHARED:???"))
        assertEquals(MatchSort.DEFAULT, MatchSort.decode(null))
    }

    @Test fun everyMarketRanksItsOwnNumberForBothSources() {
        val fc = sfAll(0.50, 0.30, 0.20, 0.61, 0.55)
        val p = MatchSortLogic.shared(fx(1, "2026-11-21T15:00:00+00:00", fc))!!
        fun v(m: SortMarket) = MatchSortLogic.value(p, m, "Arsenal", "Chelsea")
        assertEquals(SortedValue("1", 50), v(SortMarket.HOME))
        assertEquals(SortedValue("X", 30), v(SortMarket.DRAW))
        assertEquals(SortedValue("2", 20), v(SortMarket.AWAY))
        assertEquals(SortedValue("1X", 80), v(SortMarket.DC_1X))
        assertEquals(SortedValue("X2", 50), v(SortMarket.DC_X2))
        assertEquals(SortedValue("12", 70), v(SortMarket.DC_12))
        assertEquals(SortedValue("Over 2.5", 61), v(SortMarket.OVER25))
        assertEquals(SortedValue("Under 2.5", 39), v(SortMarket.UNDER25))
        assertEquals(SortedValue("Both score", 55), v(SortMarket.BTTS))
        // My model: every market is derived from its own five numbers
        val m = MatchSortLogic.mine(MlProbs(0.40, 0.30, 0.30, 0.45, 0.52))!!
        assertEquals(SortedValue("1X", 70), MatchSortLogic.value(m, SortMarket.DC_1X, "a", "b"))
        assertEquals(SortedValue("Under 2.5", 55), MatchSortLogic.value(m, SortMarket.UNDER25, "a", "b"))
        assertEquals(SortedValue("Both score", 52), MatchSortLogic.value(m, SortMarket.BTTS, "a", "b"))
    }

    @Test fun sharedMarketsMissingFromTheServerRowAreNotDerived() {
        // an older row without double chance or the under price: those markets have no number (not computed from 1X2)
        val p = MatchSortLogic.shared(fx(1, "2026-11-21T15:00:00+00:00", sf(0.5, 0.3, 0.2)))!!
        assertNull(MatchSortLogic.value(p, SortMarket.DC_1X, "a", "b"))
        assertNull(MatchSortLogic.value(p, SortMarket.UNDER25, "a", "b"))
        assertEquals(50, MatchSortLogic.value(p, SortMarket.OVER25, "a", "b")!!.percent)
    }

    @Test fun orderHighToLowAndLowToHighKeepMissingLast() {
        val l = listOf(
            fx(1, "2026-11-21T15:00:00+00:00", sfAll(0.5, 0.3, 0.2, 0.70, 0.5)),
            fx(2, "2026-11-20T15:00:00+00:00", sfAll(0.5, 0.3, 0.2, 0.40, 0.5)),
            fx(3, "2026-11-22T15:00:00+00:00", null),
            fx(4, "2026-11-23T15:00:00+00:00", sfAll(0.5, 0.3, 0.2, 0.55, 0.5)),
        )
        assertEquals(listOf(1L, 4L, 2L, 3L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, SortMarket.OVER25), mine)))
        assertEquals(listOf(2L, 4L, 1L, 3L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, SortMarket.OVER25, SortOrder.LOW_FIRST), mine)))
    }

    @Test fun minimumChanceKeepsOnlyNumbersAtOrAboveItAsDisplayed() {
        val l = listOf(
            fx(1, "2026-11-21T15:00:00+00:00", sf(0.496, 0.3, 0.2)), // shows 50%: meets "at least 50"
            fx(2, "2026-11-20T15:00:00+00:00", sf(0.494, 0.3, 0.2)), // shows 49%
            fx(3, "2026-11-22T15:00:00+00:00", null),                // no number: cannot meet a minimum
            fx(4, "2026-11-23T15:00:00+00:00", sf(0.70, 0.2, 0.1)),
        )
        fun go(min: Int) = ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, SortMarket.HOME, minPercent = min), mine))
        assertEquals(listOf(4L, 1L, 2L, 3L), go(0)) // Any: nothing is dropped, missing last
        assertEquals(listOf(4L, 1L), go(50))
        assertEquals(listOf(4L), go(60))
        assertEquals(listOf(4L), go(70))
        assertEquals(listOf(4L, 1L, 2L), go(40))
        // a minimum without a market means nothing
        assertEquals(listOf(2L, 1L, 3L, 4L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, null, minPercent = 70), mine)))
    }

    @Test fun minimumChanceUsesTheChosenSourceOnly() {
        mineMap.clear()
        mineMap[1] = mp(0.80, 0.10, 0.10) // My model is sure, Shared is not
        val l = listOf(fx(1, "2026-11-21T15:00:00+00:00", sf(0.45, 0.3, 0.25)), fx(2, "2026-11-22T15:00:00+00:00", sf(0.90, 0.05, 0.05)))
        assertEquals(listOf(1L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.MY_MODEL, SortMarket.HOME, minPercent = 70), mine)))
        assertEquals(listOf(2L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.SHARED, SortMarket.HOME, minPercent = 70), mine)))
    }

    @Test fun onlyCoveredKeepsMatchesWithAMyModelForecastWhateverTheSource() {
        mineMap.clear()
        mineMap[1] = mp(0.3, 0.3, 0.4); mineMap[3] = mp(0.6, 0.2, 0.2)
        // no market: still a filter, kickoff order
        assertEquals(listOf(1L, 3L), ids(MatchSortLogic.apply(list, MatchSort(onlyCovered = true), mine)))
        // Shared market with the switch on: only covered matches, ordered by the Shared number
        assertEquals(listOf(1L, 3L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.SHARED, SortMarket.HOME, onlyCovered = true), mine)))
        // My model market + switch + minimum
        assertEquals(listOf(3L), ids(MatchSortLogic.apply(list, MatchSort(SortSource.MY_MODEL, SortMarket.HOME, minPercent = 50, onlyCovered = true), mine)))
        // nothing covered: empty, nothing invented
        mineMap.clear()
        assertEquals(emptyList<Long>(), ids(MatchSortLogic.apply(list, MatchSort(onlyCovered = true), mine)))
    }

    @Test fun sortAndFilterButtonLabelsAreShort() {
        assertEquals("Sort", MatchSortLogic.sortLabel(MatchSort.DEFAULT))
        assertEquals("Filter", MatchSortLogic.filterLabel(MatchSort.DEFAULT))
        assertEquals("Sort: 1 \u2193", MatchSortLogic.sortLabel(MatchSort(SortSource.MY_MODEL, SortMarket.HOME)))
        assertEquals("Sort: X2 \u2191", MatchSortLogic.sortLabel(MatchSort(SortSource.SHARED, SortMarket.DC_X2, SortOrder.LOW_FIRST)))
        assertEquals("Sort: O2.5 \u2193", MatchSortLogic.sortLabel(MatchSort(SortSource.SHARED, SortMarket.OVER25)))
        assertEquals("Filter: My model", MatchSortLogic.filterLabel(MatchSort(SortSource.MY_MODEL, SortMarket.HOME)))
        assertEquals("Filter: 2", MatchSortLogic.filterLabel(MatchSort(SortSource.MY_MODEL, SortMarket.HOME, onlyCovered = true)))
        assertEquals("Filter: 2", MatchSortLogic.filterLabel(MatchSort(SortSource.SHARED, SortMarket.DRAW, minPercent = 50, onlyCovered = true)))
        assertEquals("Filter: 1", MatchSortLogic.filterLabel(MatchSort(onlyCovered = true)))
        assertEquals("Filter: 3", MatchSortLogic.filterLabel(MatchSort(SortSource.MY_MODEL, SortMarket.DRAW, minPercent = 50, onlyCovered = true)))
        // a sort alone does not light the Filter button, and a filter alone does not light Sort
        assertFalse(MatchSortLogic.filterActive(MatchSort(SortSource.SHARED, SortMarket.HOME)))
        assertFalse(MatchSortLogic.sortActive(MatchSort(SortSource.MY_MODEL, null, onlyCovered = true)))
        // a minimum without a market means nothing and is not counted
        assertEquals(0, MatchSortLogic.filterCount(MatchSort(SortSource.SHARED, null, minPercent = 70)))
        MatchSort.DEFAULT.let { assertEquals("Sort matches. Now: Kickoff time (default)", MatchSortLogic.sortSpoken(it)); assertEquals("Filter matches. Now: no extra filter", MatchSortLogic.filterSpoken(it)) }
        assertEquals("Sort matches. Now: 1 \u00b7 Home win, My model, Highest first", MatchSortLogic.sortSpoken(MatchSort(SortSource.MY_MODEL, SortMarket.HOME)))
    }

    @Test fun sortSheetHeaderNamesTheSourceAndOneTapSwitchesIt() {
        val s = MatchSort(SortSource.MY_MODEL, SortMarket.HOME)
        assertEquals("Ranking by: My model", MatchSortLogic.rankingBy(s))
        assertEquals("Use Shared forecast", MatchSortLogic.switchTo(s))
        assertEquals("Ranking by: Shared forecast", MatchSortLogic.rankingBy(MatchSortLogic.flipSource(s)))
        assertEquals("Use My model", MatchSortLogic.switchTo(MatchSortLogic.flipSource(s)))
        assertEquals(s, MatchSortLogic.flipSource(MatchSortLogic.flipSource(s)))
        // flipping the source keeps the market, order, minimum and the covered switch
        val t = MatchSort(SortSource.SHARED, SortMarket.DC_1X, SortOrder.LOW_FIRST, 60, true)
        assertEquals(t.copy(source = SortSource.MY_MODEL), MatchSortLogic.flipSource(t))
    }

    @Test fun separateResetsForSortAndFilter() {
        val s = MatchSort(SortSource.MY_MODEL, SortMarket.OVER25, SortOrder.LOW_FIRST, 60, true)
        // Sort reset: back to kickoff, highest first; the filter choices (source, covered) stay; a minimum needs a market so it clears
        assertEquals(MatchSort(SortSource.MY_MODEL, null, onlyCovered = true), MatchSortLogic.resetSort(s))
        // Filter reset: Shared, no switch, no minimum; the sort choice stays
        assertEquals(MatchSort(SortSource.SHARED, SortMarket.OVER25, SortOrder.LOW_FIRST, 0, false), MatchSortLogic.resetFilter(s))
        assertEquals(MatchSort.DEFAULT, MatchSortLogic.resetFilter(MatchSortLogic.resetSort(s)))
        assertEquals(s.copy(market = null).normalised(), MatchSortLogic.setMarket(s, null))
    }

    // Every market, both sources, both directions: one match per rank so the expected order is unambiguous.
    private fun probsFor(m: SortMarket, pct: Int): Pair<SharedForecast, MlProbs> {
        val x = pct / 100.0
        val rest = (1 - x) / 2
        return when (m) {
            SortMarket.HOME -> sfAll(x, rest, rest, 0.5, 0.5) to mp(x, rest, rest)
            SortMarket.DRAW -> sfAll(rest, x, rest, 0.5, 0.5) to mp(rest, x, rest)
            SortMarket.AWAY -> sfAll(rest, rest, x, 0.5, 0.5) to mp(rest, rest, x)
            SortMarket.OVER25 -> sfAll(0.4, 0.3, 0.3, x, 0.5) to MlProbs(0.4, 0.3, 0.3, x, 0.5)
            SortMarket.BTTS -> sfAll(0.4, 0.3, 0.3, 0.5, x) to MlProbs(0.4, 0.3, 0.3, 0.5, x)
            SortMarket.UNDER25 -> sfAll(0.4, 0.3, 0.3, 1 - x, 0.5) to MlProbs(0.4, 0.3, 0.3, 1 - x, 0.5)
            SortMarket.DC_1X -> sfAll(x - 0.2, 0.2, 1 - x, 0.5, 0.5) to mp(x - 0.2, 0.2, 1 - x)
            SortMarket.DC_X2 -> sfAll(1 - x, x - 0.2, 0.2, 0.5, 0.5) to mp(1 - x, x - 0.2, 0.2)
            SortMarket.DC_12 -> sfAll(x / 2, 1 - x, x / 2, 0.5, 0.5) to mp(x / 2, 1 - x, x / 2)
        }
    }

    @Test fun everyMarketSortsAscendingAndDescendingForBothSources() {
        val pcts = listOf(45, 75, 60, 55) // ids 1..4; kickoff order is id order
        SortMarket.values().forEach { m ->
            mineMap.clear()
            val l = pcts.mapIndexed { i, p ->
                val (shared, my) = probsFor(m, p)
                mineMap[(i + 1).toLong()] = my
                fx((i + 1).toLong(), "2026-11-2${i + 1}T12:00:00+00:00", shared)
            }
            SortSource.values().forEach { src ->
                assertEquals("$m $src desc", listOf(2L, 3L, 4L, 1L), ids(MatchSortLogic.apply(l, MatchSort(src, m, SortOrder.HIGH_FIRST), mine)))
                assertEquals("$m $src asc", listOf(1L, 4L, 3L, 2L), ids(MatchSortLogic.apply(l, MatchSort(src, m, SortOrder.LOW_FIRST), mine)))
            }
        }
    }

    @Test fun ownerFlowFilterMyModelThenSortDescendingByOne() {
        mineMap.clear()
        mineMap[1] = mp(0.30, 0.30, 0.40)
        mineMap[2] = mp(0.62, 0.20, 0.18)
        mineMap[3] = mp(0.48, 0.30, 0.22)
        // matches 4 and 5 have no My model number; match 5 has a huge Shared home number that must never be used as My model
        val l = listOf(
            fx(1, "2026-11-21T15:00:00+00:00", sf(0.9, 0.05, 0.05)), fx(2, "2026-11-22T15:00:00+00:00", sf(0.1, 0.1, 0.8)),
            fx(3, "2026-11-20T15:00:00+00:00", sf(0.5, 0.3, 0.2)), fx(4, "2026-11-19T15:00:00+00:00", sf(0.7, 0.2, 0.1)),
            fx(5, "2026-11-23T15:00:00+00:00", sf(0.95, 0.03, 0.02)),
        )
        // step 1: Filter = My model only covered (kickoff order)
        assertEquals(listOf(3L, 1L, 2L), ids(MatchSortLogic.apply(l, MatchSort(SortSource.MY_MODEL, null, onlyCovered = true), mine)))
        // step 2: Sort = 1, highest first: the row shows My model's own number
        val s = MatchSort(SortSource.MY_MODEL, SortMarket.HOME, SortOrder.HIGH_FIRST, 0, true)
        val out = MatchSortLogic.apply(l, s, mine)
        assertEquals(listOf(2L, 3L, 1L), ids(out))
        assertEquals(listOf("1" to 62, "1" to 48, "1" to 30), out.map { MatchSortLogic.valueFor(it, s, mine)!!.let { v -> v.name to v.percent } })
        // without the covered switch the uncovered matches follow in kickoff order, with no number
        val loose = MatchSortLogic.apply(l, s.copy(onlyCovered = false), mine)
        assertEquals(listOf(2L, 3L, 1L, 4L, 5L), ids(loose))
        assertNull(MatchSortLogic.valueFor(l[3], s, mine))
        // lowest first
        assertEquals(listOf(1L, 3L, 2L), ids(MatchSortLogic.apply(l, s.copy(order = SortOrder.LOW_FIRST), mine)))
        // X, then 1X (double chance is the sum of the same model)
        // equal 30% for matches 1 and 3: the earlier kickoff (3) goes first
        assertEquals(listOf(3L, 1L, 2L), ids(MatchSortLogic.apply(l, s.copy(market = SortMarket.DRAW), mine)))
        assertEquals(listOf(2L, 3L, 1L), ids(MatchSortLogic.apply(l, s.copy(market = SortMarket.DC_1X), mine)))
        // minimum chance for the chosen outcome
        assertEquals(listOf(2L), ids(MatchSortLogic.apply(l, s.copy(minPercent = 60), mine)))
    }

    @Test fun descriptionsAndDateTime() {
        assertEquals("1 \u00b7 Home win, My model", MatchSortLogic.describe(MatchSort(SortSource.MY_MODEL, SortMarket.HOME)))
        assertEquals("Over 2.5 goals, Shared, lowest first, at least 60%", MatchSortLogic.describe(MatchSort(SortSource.SHARED, SortMarket.OVER25, SortOrder.LOW_FIRST, 60)))
        assertEquals("Kickoff time (default)", MatchSortLogic.describe(MatchSort.DEFAULT))
        assertEquals("Sat 21 Nov 15:00", MatchSortLogic.dateTime("2026-11-21T15:00:00+00:00", utc))
        assertEquals("soon", MatchSortLogic.dateTime("soon", utc))
        assertEquals("Show 1 match", MatchSortLogic.showButton(1))
        assertEquals("Show 12 matches", MatchSortLogic.showButton(12))
    }

    @Test fun marketLabelsAreTheOnesUsersKnow() {
        assertEquals(
            listOf("1 \u00b7 Home win", "X \u00b7 Draw", "2 \u00b7 Away win", "1X \u00b7 Home or draw", "X2 \u00b7 Draw or away", "12 \u00b7 Home or away", "Over 2.5 goals", "Under 2.5 goals", "Both teams to score"),
            SortMarket.values().map { it.menuLabel },
        )
        assertEquals(listOf("Highest first", "Lowest first"), SortOrder.values().map { it.label })
        assertEquals(listOf(0, 40, 50, 60, 70), MinPercent.CHOICES)
    }

    @Test fun emptyMessageBlamesMyModelOnlyWhileItIsWorking() {
        val s = MatchSort(onlyCovered = true)
        assertEquals(MatchSortLogic.MY_MODEL_WORKING, MatchSortLogic.emptyMessage(s, MyModelPhase.Loading))
        assertEquals(MatchSortLogic.NOTHING_SHOWN, MatchSortLogic.emptyMessage(s, MyModelPhase.Ready(emptyMap(), 0)))
        assertEquals(MatchSortLogic.NOTHING_SHOWN, MatchSortLogic.emptyMessage(MatchSort(SortSource.SHARED, SortMarket.HOME, minPercent = 70), MyModelPhase.Loading))
    }

    @Test fun rowTextsForARankedRow() {
        val s = MatchSort(SortSource.MY_MODEL, SortMarket.OVER25)
        assertEquals("My model, Over 2.5 goals: 61 percent", MatchSortLogic.rankedSpoken(s, SortedValue("Over 2.5", 61), MyModelPhase.Loading))
        assertEquals("My model: not available for this match", MatchSortLogic.rankedSpoken(s, null, MyModelPhase.Loading))
        assertEquals("Shared forecast, 1 \u00b7 Home win: 58 percent", MatchSortLogic.rankedSpoken(MatchSort(SortSource.SHARED, SortMarket.HOME), SortedValue("1", 58), MyModelPhase.Loading))
        assertEquals("My model n/a", MatchSortLogic.missingNote(s, MyModelPhase.Error))
        assertEquals("My model loading", MatchSortLogic.missingNote(s, MyModelPhase.Loading))
        assertEquals("No number", MatchSortLogic.missingNote(MatchSort(SortSource.SHARED, SortMarket.DC_1X), MyModelPhase.Loading))
    }

    @Test fun myModelNoteIsShortAndHonest() {
        assertEquals("My model n/a", MatchSortLogic.noMyModelNote(MyModelPhase.Error))
        assertEquals("My model n/a", MatchSortLogic.noMyModelNote(MyModelPhase.Ready(emptyMap(), 0)))
        assertEquals("My model loading", MatchSortLogic.noMyModelNote(MyModelPhase.Loading))
    }

    @Test fun buttonsShareTheTitleRowExceptOnNarrowOrLargeText() {
        assertFalse(MatchSortLogic.buttonsOnSecondRow(1.0f, 412))
        assertFalse(MatchSortLogic.buttonsOnSecondRow(1.0f, 360))
        assertFalse(MatchSortLogic.buttonsOnSecondRow(1.0f, 480))
        assertTrue(MatchSortLogic.buttonsOnSecondRow(1.0f, 340))
        assertTrue(MatchSortLogic.buttonsOnSecondRow(1.15f, 412))
        assertTrue(MatchSortLogic.buttonsOnSecondRow(2.0f, 412))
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
            assertTrue("long: $t", t.length <= 160)
            val tokens = s.split(Regex("\\W+"))
            banned.forEach { w -> assertFalse("'$w' in: $t", if (w.contains(' ')) s.contains(w) else tokens.contains(w)) }
            words.forEach { w -> assertFalse("'$w' in: $t", tokens.contains(w)) }
        }
    }
}
