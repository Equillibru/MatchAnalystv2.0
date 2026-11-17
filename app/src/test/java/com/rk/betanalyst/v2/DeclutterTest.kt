package com.rk.betanalyst.v2

import com.rk.betanalyst.ui.redesign.badgeLetters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DeclutterTest {
    private val today = LocalDate.of(2026, 11, 20)
    private fun form(name: String = "Winter Cup", comps: Set<Int> = setOf(1, 2, 3)) =
        TournamentForm.initial(today).copy(name = name, competitionIds = comps)

    @Test fun stepsAreFourInOrderWithProgressText() {
        assertEquals(listOf("Name and dates", "Competitions", "Rules", "Review"), CreateStep.values().map { it.title })
        assertEquals("Step 2 of 4  ·  Competitions", CreateSteps.progress(CreateStep.COMPETITIONS))
        assertNull(CreateStep.NAME_DATES.previous()); assertNull(CreateStep.REVIEW.next())
        assertEquals(CreateStep.RULES, CreateStep.COMPETITIONS.next())
    }

    @Test fun everyValidatorFieldBelongsToExactlyOneStep() {
        val fields = listOf("name", "dates", "competition_ids", "starting_balance", "allowed_markets", "staking_rule", "odds_cap", "prizes")
        for (f in fields) assertEquals(f, 1, CreateStep.values().count { f in it.fields })
    }

    @Test fun aNameAloneIsEnoughForTheDefaultsToValidate() {
        // The first-time path: type a name, take the standard setup, create. Defaults must be a valid form.
        assertTrue(TournamentForms.validate(form(), today).isEmpty())
        assertNull(CreateSteps.firstStepWithProblem(TournamentForms.validate(form(), today)))
        assertTrue(CreateSteps.isStandard(form()))
    }

    @Test fun problemsGoToTheStepThatShowsThem() {
        val p = TournamentForms.validate(form(name = "", comps = emptySet()), today)
        assertEquals(CreateStep.NAME_DATES, CreateSteps.firstStepWithProblem(p))
        assertEquals(listOf("name"), CreateSteps.problemsFor(CreateStep.NAME_DATES, p).map { it.field })
        assertEquals(listOf("competition_ids"), CreateSteps.problemsFor(CreateStep.COMPETITIONS, p).map { it.field })
        assertTrue(CreateSteps.problemsFor(CreateStep.RULES, p).isEmpty())
        assertEquals(CreateStep.RULES, CreateSteps.stepOfField("odds_cap")); assertEquals(CreateStep.NAME_DATES, CreateSteps.stepOfField("zzz"))
    }

    @Test fun competitionPresets() {
        val all = listOf(1, 2, 3, 4)
        assertEquals(setOf(1, 2, 3, 4), CreateSteps.preset(all, setOf(3, 4), CreateSteps.Preset.ALL))
        assertEquals(setOf(1, 2), CreateSteps.preset(all, setOf(3, 4), CreateSteps.Preset.CLUBS))
        assertEquals(setOf(3, 4), CreateSteps.preset(all, setOf(3, 4), CreateSteps.Preset.NATIONAL))
    }

    @Test fun rulesInShortAreFourPlainSentencesAndReactToChanges() {
        val std = CreateSteps.rulesInShort(form())
        assertEquals(4, std.size)
        assertEquals("Everyone starts with 100 of virtual money.", std[0]); assertEquals("All 4 bet types are allowed.", std[1])
        val changed = CreateSteps.rulesInShort(form().copy(markets = setOf("btts"), staking = true))
        assertEquals("1 of 4 bet types are allowed.", changed[1]); assertTrue(changed[2].contains("minimum share"))
        assertFalse(CreateSteps.isStandard(form().copy(startingBalance = "250")))
        assertFalse(CreateSteps.isStandard(form().copy(prizes = listOf("Golden Boot"))))
    }

    @Test fun reviewHeadlineIsThreeLines() {
        val h = CreateSteps.reviewHeadline(form(), 3)
        assertEquals(3, h.size); assertEquals("Runs from 20 Nov to 20 Dec.", h[0]); assertEquals("3 competitions.", h[1])
        assertEquals("1 competition.", CreateSteps.reviewHeadline(form(), 1)[1])
    }

    private fun row(market: String, key: String) = MarketRow(key, key, 0.5, 2.0, market, key, null)

    @Test fun marketsAreGroupedInAFixedOrderWithTheResultFirst() {
        val rows = listOf(row("btts", "b"), row("match_result", "1"), row("total_goals", "o"), row("match_result", "X"), row("double_chance", "1X"), row("saves", "s"))
        val g = MarketGroups.group(rows)
        assertEquals(listOf("Match result", "Double chance", "Goals", "Both teams to score", "Other"), g.map { it.first })
        assertEquals(2, g[0].second.size)
        assertEquals("Goals  ·  2 chosen", MarketGroups.title("Goals", 2)); assertEquals("Goals", MarketGroups.title("Goals", 0))
        assertTrue(MarketGroups.group(emptyList()).isEmpty())
    }

    @Test fun cardStatusAndMembers() {
        val now = 1_800_000_000_000L
        assertEquals("Open", DeclutterText.status("open", "2999-01-01T00:00:00Z", now))
        assertEquals("Ended", DeclutterText.status("open", "2001-01-01T00:00:00Z", now))
        assertEquals("Ended", DeclutterText.status("closed", "2999-01-01T00:00:00Z", now))
        assertEquals("Open", DeclutterText.status("open", "not a date", now))
        assertEquals("1 member", DeclutterText.members(1)); assertEquals("3 members", DeclutterText.members(3)); assertNull(DeclutterText.members(null))
    }

    @Test fun newStringsAreShortAndKeepTheHouseRules() {
        val banned = listOf("sure thing", "guaranteed", "easy money", "bet now", "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge")
        for (t in DeclutterText.all) {
            val s = t.lowercase()
            banned.forEach { w -> assertFalse("'$w' in: $t", s.contains(w)) }
            assertFalse("long sentence: $t", t.length > 160)
            for (jargon in listOf("tail", "kind", "blend", "mass")) assertFalse("'$jargon' in: $t", Regex("\\b$jargon\\b").containsMatchIn(s))
        }
        assertTrue(DeclutterText.TERMS_SHORT.contains("virtual"))
    }

    @Test fun badgeInitialsAreTidy() {
        assertEquals("ARS", badgeLetters("Arsenal")); assertEquals("MC", badgeLetters("Man City")); assertEquals("RM", badgeLetters("Real Madrid"))
        assertEquals("?", badgeLetters("")); assertEquals("?", badgeLetters("123")); assertEquals("PS", badgeLetters("Paris Saint-Germain"))
        for (n in listOf("Arsenal", "A", "Bayer 04 Leverkusen", "Ñ")) assertTrue(badgeLetters(n).length in 1..3)
    }
}
