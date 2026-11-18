package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTextTest {
    @Test fun oneButtonOneThemeRowThenThreeEntries() {
        assertEquals("Personalise", ProfileText.PERSONALISE)
        assertEquals("Theme: Midnight", ProfileText.themeRow("Midnight"))
        assertEquals("Theme: Follow phone. Tap to change.", ProfileText.themeRowSpoken("Follow phone"))
        assertEquals(listOf("Account", "Terms and disclaimer", "Settings"), ProfileText.entries.map { it.first })
        assertEquals("Terms and disclaimer", TermsText.MENU_TITLE)
        // The old separate buttons are gone from the vocabulary of the screen.
        assertFalse(ProfileText.all.any { it == "Choose a picture" || it == "Edit name" })
    }

    @Test fun theProfileFitsOnOneScreenAtDefaultFontSize() {
        val h = ProfileText.heightDp()
        // Smallest supported phone: 360 x 640 dp, status bar 28, title bar 56, bottom bar 80: about 476 dp for the content.
        assertTrue("profile $h dp", h <= 420)
        assertTrue("was ${ProfileText.OLD_HEIGHT_DP}", ProfileText.OLD_HEIGHT_DP > 2 * h)
        assertEquals(400, h)
    }

    @Test fun hintsStayOnOneLineAtDefaultSize() {
        for ((_, hint) in ProfileText.entries) assertTrue(hint, hint.length <= 40)
    }

    @Test fun disclaimerSaysEverythingTheOwnerAskedFor() {
        val all = (listOf(TermsText.DISCLAIMER_LEAD) + TermsText.DISCLAIMER_POINTS).joinToString(" ").lowercase()
        for (w in listOf("virtual", "not a bookmaker", "estimates", "often wrong", "bookmakers", "out of date", "not betting advice", "no guarantee")) assertTrue(w, all.contains(w))
        assertEquals("Disclaimer", TermsText.DISCLAIMER_HEADING)
        for (s in TermsText.DISCLAIMER_POINTS) assertTrue(s, s.length <= 130)
    }

    @Test fun newStringsKeepTheHouseRules() {
        val banned = listOf("sure thing", "banker", "can't lose", "guaranteed", "easy money", "bet now", "hurry", "boost", "bonus", "free bet", "jackpot", "win big", "cash out", "winnings", "deposit", "withdraw", "lucky", "chase", "value", "edge")
        val strings = ProfileText.all + PhotoText.all + TermsText.DISCLAIMER_HEADING + TermsText.DISCLAIMER_LEAD + TermsText.DISCLAIMER_POINTS + TermsText.MENU_TITLE + TermsText.MENU_HINT
        for (t in strings) {
            // COPY C1 itself says "anything of value"; that approved phrase is the one use of the word.
            val s = t.lowercase().replace("anything of value", "")
            banned.forEach { w -> assertFalse("'$w' in: $t", s.contains(w)) }
            assertFalse("'cash' in: $t", Regex("\\bcash\\b").containsMatchIn(s))
        }
    }

    // --- terms gate --------------------------------------------------------------------------------------------------------

    @Test fun termsRequiredIsRecognisedOnEveryFailedAnswerShape() {
        val body = """{"code":"42501","details":"{}","hint":null,"message":"TERMS_REQUIRED"}"""
        assertTrue(TermsLogic.isTermsRequired(403, body)); assertTrue(TermsLogic.isTermsRequired(400, body)); assertTrue(TermsLogic.isTermsRequired(409, body))
        assertTrue(TermsLogic.isTermsRequired(403, """{"message":"TERMS_REQUIRED","details":null}"""))
        assertFalse(TermsLogic.isTermsRequired(200, body)) // a success is never an error
        assertFalse(TermsLogic.isTermsRequired(403, """{"message":"NOT_CREATOR"}"""))
        assertFalse(TermsLogic.isTermsRequired(500, "gateway timeout")); assertFalse(TermsLogic.isTermsRequired(403, ""))
    }

    @Test fun markNeededOpensTheGate() {
        TermsGate.reset()
        assertEquals(TermsGate.Status.Unknown, TermsGate.state.value.status)
        TermsGate.markNeeded()
        assertEquals(TermsGate.Status.Needed, TermsGate.state.value.status)
        assertFalse(TermsGate.state.value.accepted)
        TermsGate.reset()
    }

    private val cfg = """[{"terms_version":"1"}]"""

    @Test fun aSignedInAccountWithNoAcceptanceSeesTheGateAtTheNextStart() {
        // The row exists but nothing was accepted (the state of every account when enforcement is switched on).
        val none = TermsLogic.stateFor("""[{"age_confirmed_at":null,"terms_accepted_at":null,"terms_version":null}]""", cfg)
        assertEquals(TermsGate.Status.Needed, none.status); assertFalse(none.accepted)
        // Age confirmed but terms not, and terms accepted but not the age box: both still need the gate.
        assertEquals(TermsGate.Status.Needed, TermsLogic.stateFor("""[{"age_confirmed_at":"2026-11-17T10:00:00+00:00","terms_accepted_at":null,"terms_version":null}]""", cfg).status)
        assertEquals(TermsGate.Status.Needed, TermsLogic.stateFor("""[{"age_confirmed_at":null,"terms_accepted_at":"2026-11-17T10:00:00+00:00","terms_version":"1"}]""", cfg).status)
        // An old version needs it again; and a server version this app does not know blocks Continue ("update the app").
        val old = TermsLogic.stateFor("""[{"age_confirmed_at":"2026-11-17T10:00:00+00:00","terms_accepted_at":"2026-11-17T10:00:00+00:00","terms_version":"0"}]""", cfg)
        assertEquals(TermsGate.Status.Needed, old.status)
        val newer = TermsLogic.stateFor("""[{"age_confirmed_at":null,"terms_accepted_at":null,"terms_version":null}]""", """[{"terms_version":"99"}]""")
        assertEquals(TermsGate.Status.Needed, newer.status); assertTrue(newer.outdated)
    }

    @Test fun noRowOrAnUnreadableAnswerAlsoShowsTheGateNeverSilence() {
        for (ps in listOf("[]", "not json", "{}")) {
            val s = TermsLogic.stateFor(ps, cfg)
            assertEquals(ps, TermsGate.Status.Needed, s.status); assertTrue(s.unreadable); assertNotNull(s.diagnostic)
        }
        assertEquals(TermsGate.Status.Needed, TermsLogic.stateFor("""[{"age_confirmed_at":"x","terms_accepted_at":"y","terms_version":"1"}]""", "[]").status)
    }

    @Test fun anAcceptedAccountPassesAndTheDateIsKept() {
        val s = TermsLogic.stateFor("""[{"age_confirmed_at":"2026-11-17T10:00:00+00:00","terms_accepted_at":"2026-11-17T10:00:00+00:00","terms_version":"1"}]""", cfg)
        assertEquals(TermsGate.Status.Ok, s.status); assertTrue(s.accepted); assertEquals("2026-11-17T10:00:00+00:00", s.acceptedAt); assertNull(s.message)
    }
}
