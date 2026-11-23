package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompetitionFilterTest {
    private fun fx(id: Long, comp: String) = FixtureWithForecast(id, "2026-11-28T16:00:00Z", comp, "H$id", "A$id", null)

    private val list = listOf(
        fx(1, "Premier League"), fx(2, "UEFA Champions League"), fx(3, "LaLiga"), fx(4, "Premier League"),
        fx(5, "UEFA Nations League"), fx(6, "Allsvenskan"), fx(7, "Belgian Pro League"),
    )

    @Test fun sectionsAreGroupedAndOrdered() {
        val s = CompetitionFilter.sections(list)
        assertEquals(
            listOf(CompetitionFilter.Group.EUROPE, CompetitionFilter.Group.DOMESTIC, CompetitionFilter.Group.INTERNATIONAL, CompetitionFilter.Group.OTHER),
            s.map { it.group },
        )
        assertEquals(listOf("LaLiga", "Premier League", "Belgian Pro League"), s[1].choices.map { it.name })
        assertEquals(2, s[1].choices.first { it.name == "Premier League" }.count)
    }

    @Test fun emptyChoiceKeepsEverythingAndAChoiceNarrows() {
        assertEquals(list, CompetitionFilter.apply(list, emptySet()))
        val pl = CompetitionFilter.keyOf(list[0])
        assertEquals(listOf(1L, 4L), CompetitionFilter.apply(list, setOf(pl)).map { it.id })
    }

    @Test fun toggleAddsAndRemoves() {
        val a = CompetitionFilter.toggle(emptySet(), "premier league")
        assertEquals(setOf("premier league"), a)
        assertTrue(CompetitionFilter.toggle(a, "premier league").isEmpty())
    }

    @Test fun savedChoicesWithoutMatchesAreIgnored() {
        assertEquals(setOf("laliga"), CompetitionFilter.clean(setOf("laliga", "serie a"), list))
    }

    @Test fun encodeDecodeRoundTrip() {
        val s = setOf("premier league", "uefa champions league")
        assertEquals(s, CompetitionFilter.decode(CompetitionFilter.encode(s)))
        assertTrue(CompetitionFilter.decode(null).isEmpty())
    }

    @Test fun filterButtonCountsCompetitions() {
        assertEquals("Filter", CompetitionFilter.filterLabel(MatchSort.DEFAULT, emptySet()))
        assertEquals("Filter: 1 league", CompetitionFilter.filterLabel(MatchSort.DEFAULT, setOf("laliga")))
        assertEquals("Filter: 2 leagues", CompetitionFilter.filterLabel(MatchSort.DEFAULT, setOf("laliga", "premier league")))
        assertEquals("Filter: 2", CompetitionFilter.filterLabel(MatchSort(onlyCovered = true), setOf("laliga")))
    }
}
