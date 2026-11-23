package com.rk.betanalyst.v2

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class RoundsTest {
    private val utc = ZoneId.of("UTC")
    private fun fx(id: Long, iso: String, comp: String = "Bundesliga", stage: String? = null, round: String? = null) =
        FixtureWithForecast(id, iso, comp, "H$id", "A$id", null, competitionInfo = ServerCompetition(comp, null, null, "in", null), stage = stage, round = round)
    private fun all(l: List<FixtureWithForecast>) = l.map { it.id }.toSet()
    private fun day(d: String): (FixtureWithForecast) -> Boolean = { it.kickoffAt.startsWith(d) }

    // A Bundesliga matchday Fri 20 Nov to Sun 22 Nov, the midweek round on Tue 24 Nov, next weekend after.
    private val bl = listOf(
        fx(1, "2026-11-20T19:30:00Z"), fx(2, "2026-11-21T14:30:00Z"), fx(3, "2026-11-21T14:30:00Z"), fx(4, "2026-11-21T17:30:00Z"),
        fx(5, "2026-11-22T16:30:00Z"), fx(6, "2026-11-24T19:30:00Z"), fx(7, "2026-11-28T14:30:00Z"),
    )

    @Test fun windowModeShowsTheWholeMatchdayOnAnyDay() {
        val s = Rounds.sections(bl, all(bl), day("2026-11-21"))
        assertEquals(1, s.size)
        assertEquals(Rounds.Mode.WINDOW, s[0].mode)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), s[0].items.map { it.id })
        assertNull(s[0].roundLabel)
        assertEquals("Bundesliga", Rounds.title(s[0]))
    }

    @Test fun windowModeSeparatesTheMidweekRound() {
        val s = Rounds.sections(bl, all(bl), day("2026-11-24"))
        assertEquals(listOf(listOf(6L)), s.map { sec -> sec.items.map { it.id } })
    }

    @Test fun allLeaguesShowsEveryWindowAsItsOwnSectionInKickoffOrder() {
        val s = Rounds.sections(bl, all(bl)) { true }
        assertEquals(listOf(listOf(1L, 2L, 3L, 4L, 5L), listOf(6L), listOf(7L)), s.map { sec -> sec.items.map { it.id } })
    }

    @Test fun aWindowNeverLongerThanFourDays() {
        // a match every day for ten days: no gap is longer than 40 h, but a window stops at 96 h.
        val l = (0..9).map { fx(it + 1L, OffsetDateTime.parse("2026-11-10T12:00:00Z").plusDays(it.toLong()).toString()) }
        val s = Rounds.sections(l, all(l)) { true }
        assertTrue(s.size >= 2)
        s.forEach { sec ->
            val t = sec.items.map { OffsetDateTime.parse(it.kickoffAt).toInstant().toEpochMilli() }
            assertTrue((t.max() - t.min()) <= Rounds.MAX_SPAN_HOURS * 3_600_000L)
        }
        assertEquals(10, s.sumOf { it.items.size })
    }

    @Test fun roundColumnWinsWhenEveryMatchHasOne() {
        // The same dates as above but with explicit rounds: Tue 24 Nov match belongs to round 11 together with Fri 20 Nov (a rescheduled game).
        val l = listOf(
            fx(1, "2026-11-20T19:30:00Z", round = "Regular Season - 11"), fx(2, "2026-11-21T14:30:00Z", round = "Regular Season - 11"),
            fx(6, "2026-11-24T19:30:00Z", round = "Regular Season - 11"), fx(7, "2026-11-28T14:30:00Z", round = "Regular Season - 12"),
        )
        val s = Rounds.sections(l, all(l), day("2026-11-21"))
        assertEquals(1, s.size)
        assertEquals(Rounds.Mode.COLUMN, s[0].mode)
        assertEquals(listOf(1L, 2L, 6L), s[0].items.map { it.id })
        assertEquals("Round 11", s[0].roundLabel)
        assertEquals("Bundesliga · Round 11", Rounds.title(s[0]))
    }

    @Test fun stageWithANumberCountsAsARoundKeyButGenericStageDoesNot() {
        assertEquals("Regular Season - 12", Rounds.keyOf(fx(1, "2026-11-20T19:30:00Z", stage = "Regular Season - 12")))
        assertNull(Rounds.keyOf(fx(1, "2026-11-20T19:30:00Z", stage = "REGULAR_SEASON")))
        assertNull(Rounds.keyOf(fx(1, "2026-11-20T19:30:00Z", stage = null)))
        assertEquals("R9", Rounds.keyOf(fx(1, "2026-11-20T19:30:00Z", stage = "Regular Season - 12", round = " R9 ")))
    }

    @Test fun oneMatchWithoutAKeyMakesTheCompetitionFallBackToWindows() {
        val l = listOf(
            fx(1, "2026-11-20T19:30:00Z", stage = "Regular Season - 11"), fx(2, "2026-11-21T14:30:00Z", stage = "REGULAR_SEASON"),
            fx(3, "2026-11-28T14:30:00Z", stage = "Regular Season - 12"),
        )
        val s = Rounds.sections(l, all(l)) { true }
        assertTrue(s.all { it.mode == Rounds.Mode.WINDOW })
        assertEquals(listOf(listOf(1L, 2L), listOf(3L)), s.map { sec -> sec.items.map { it.id } })
    }

    @Test fun labelsReadAsRoundNumbers() {
        assertEquals("Round 12", Rounds.label("Regular Season - 12"))
        assertEquals("Round 3", Rounds.label("League Stage - 3"))
        assertEquals("Round of 16", Rounds.label("Round of 16"))
    }

    @Test fun competitionsKeepTheOwnerOrderAndStayApart() {
        val l = listOf(
            fx(1, "2026-11-21T14:30:00Z", "Ligue 1"), fx(2, "2026-11-21T14:30:00Z", "Bundesliga"), fx(3, "2026-11-21T14:30:00Z", "LaLiga"),
            fx(4, "2026-11-22T14:30:00Z", "Bundesliga"), fx(5, "2026-11-22T14:30:00Z", "Danish Superliga"),
        )
        val s = Rounds.sections(l, all(l), day("2026-11-21"))
        assertEquals(listOf("LaLiga", "Bundesliga", "Ligue 1"), s.map { it.name })
        assertEquals(listOf(2L, 4L), s[1].items.map { it.id })   // Bundesliga shows its Sunday match too
        assertEquals(listOf(3L), s[0].items.map { it.id })
    }

    @Test fun matchesHiddenByAnotherFilterStayOutOfTheirRound() {
        val s = Rounds.sections(bl, all(bl) - 4L, day("2026-11-21"))
        assertEquals(listOf(1L, 2L, 3L, 5L), s[0].items.map { it.id })
        // and a section whose only day match is hidden does not appear
        assertTrue(Rounds.sections(bl, all(bl) - 7L, day("2026-11-28")).isEmpty())
    }

    @Test fun sectionIdsAreUniqueAndItemsNeverRepeat() {
        val s = Rounds.sections(bl, all(bl)) { true }
        assertEquals(s.size, s.map { it.id }.toSet().size)
        assertEquals(bl.size, s.sumOf { it.items.size })
    }

    @Test fun unreadableDatesDoNotCrashAndGoLast() {
        val l = listOf(fx(1, "2026-11-21T14:30:00Z"), fx(2, "soon"))
        val s = Rounds.sections(l, all(l)) { true }
        assertEquals(2, s.size)
    }

    // --- fold state ---------------------------------------------------------------------------------------------------------
    private class Mem : StringKv { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    @Test fun everythingIsOpenByDefaultAndFoldingIsRemembered() {
        val kv = Mem()
        assertTrue(FoldPref(kv).collapsed().isEmpty())
        FoldPref(kv).set("bundesliga", true); FoldPref(kv).set("laliga", true)
        assertEquals(setOf("bundesliga", "laliga"), FoldPref(kv).collapsed())          // survives a restart: a new FoldPref on the same storage
        FoldPref(kv).set("laliga", false)
        assertEquals(setOf("bundesliga"), FoldPref(Mem().also { it.m.putAll(kv.m) }).collapsed())
    }

    @Test fun collapseAllAndExpandAllTouchOnlyTheGivenCompetitions() {
        val kv = Mem(); val p = FoldPref(kv)
        p.set("other", true)
        assertEquals(setOf("other", "a", "b"), p.setAll(listOf("a", "b"), true))
        assertEquals(setOf("other"), p.setAll(listOf("a", "b"), false))
    }

    @Test fun competitionKeyIgnoresCaseAccentsAndSpaces() {
        assertEquals(CompetitionOrder.keyOf("Süper  Lig"), CompetitionOrder.keyOf(" super lig"))
        assertEquals("?", CompetitionOrder.keyOf(""))
    }

    @Test fun foldWordingIsPlainAndFreeOfBannedWords() {
        assertEquals("Bundesliga, 7 matches, collapsed. Show matches", FoldText.spoken("Bundesliga", 7, true))
        assertEquals("LaLiga, 1 match, expanded. Hide matches", FoldText.spoken("LaLiga", 1, false))
        val banned = listOf("guarantee", "sure", "lock", "risk-free", "can't lose")
        FoldText.all.forEach { t -> banned.forEach { w -> assertFalse("'$w' in: $t", t.lowercase().contains(w)) } }
    }

    // --- optional columns in the fixtures select ------------------------------------------------------------------------------
    @Before @After fun resetColumns() { OptionalColumns.reset() }

    private fun run(vararg missing: String): Pair<String, List<Pair<Boolean, Boolean>>> {
        val calls = ArrayList<Pair<Boolean, Boolean>>()
        val body = runBlocking {
            OptionalColumns.fetch { o, r ->
                calls.add(o to r)
                if ((o && "order" in missing) || (r && "round" in missing)) throw SupabaseException(400, "column does not exist")
                "ok-$o-$r"
            }
        }
        return body to calls
    }

    @Test fun bothColumnsPresentIsOneCall() {
        val (b, calls) = run()
        assertEquals("ok-true-true", b); assertEquals(1, calls.size)
        assertTrue(OptionalColumns.roundSeen); assertFalse(OptionalColumns.roundMissing)
    }

    @Test fun missingRoundRetriesWithoutItAndRemembers() {
        val (b, calls) = run("round")
        assertEquals("ok-true-false", b); assertEquals(listOf(true to true, true to false), calls)
        assertTrue(OptionalColumns.roundMissing); assertFalse(OptionalColumns.orderMissing); assertFalse(OptionalColumns.roundSeen)
        assertEquals(1, run("round").second.size)     // remembered: the failed attempt is not repeated
    }

    @Test fun missingOrderOnlyKeepsRound() {
        val (b, calls) = run("order")
        assertEquals("ok-false-true", b); assertEquals(3, calls.size)
        assertTrue(OptionalColumns.orderMissing); assertFalse(OptionalColumns.roundMissing); assertTrue(OptionalColumns.roundSeen)
    }

    @Test fun bothMissingFallsBackToThePlainSelect() {
        val (b, _) = run("order", "round")
        assertEquals("ok-false-false", b)
        assertTrue(OptionalColumns.orderMissing && OptionalColumns.roundMissing)
    }

    @Test fun otherErrorsAreNotSwallowed() {
        val e = runCatching { runBlocking { OptionalColumns.fetch { _, _ -> throw SupabaseException(401, "no") } } }.exceptionOrNull() as SupabaseException
        assertEquals(401, e.code)
        assertFalse(OptionalColumns.roundMissing)
    }

    @Test fun selectStringsCarryTheColumnsOnlyWhenAsked() {
        assertTrue(SupabaseApi.fixtureSelect(true, true).contains(",round,"))
        assertTrue(SupabaseApi.fixtureSelect(true, true).contains("display_order"))
        assertFalse(SupabaseApi.fixtureSelect(false, false).contains("round"))
        assertFalse(SupabaseApi.fixtureSelect(false, false).contains("display_order"))
        assertTrue(SupabaseApi.fixtureSelect(false, true).contains(",round,") && !SupabaseApi.fixtureSelect(false, true).contains("display_order"))
    }

    @Test fun parserReadsRoundWhenPresentAndNullOtherwise() {
        val body = """[{"id":1,"kickoff_at":"2026-11-20T19:30:00+00:00","round":"Regular Season - 12","stage":"Regular Season - 12","competition":{"name":"Bundesliga"},"home":{"name":"A"},"away":{"name":"B"}},
            {"id":2,"kickoff_at":"2026-11-21T19:30:00+00:00","round":null,"competition":{"name":"Bundesliga"},"home":{"name":"A"},"away":{"name":"B"}},
            {"id":3,"kickoff_at":"2026-11-22T19:30:00+00:00","competition":{"name":"Bundesliga"},"home":{"name":"A"},"away":{"name":"B"}}]"""
        val l = SupabaseParsers.parseFixtures(body, "[]")
        assertEquals(listOf("Regular Season - 12", null, null), l.map { it.round })
    }
}
