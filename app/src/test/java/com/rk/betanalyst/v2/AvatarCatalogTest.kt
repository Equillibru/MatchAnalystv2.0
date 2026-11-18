package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class AvatarCatalogTest {
    private fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
    private fun lum(a: Long) = 0.2126 * lin(((a shr 16) and 0xFF).toInt()) + 0.7152 * lin(((a shr 8) and 0xFF).toInt()) + 0.0722 * lin((a and 0xFF).toInt())
    private fun ratio(a: Long, b: Long): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun idsAreExactlyOneToSixtyFour() {
        assertEquals(64, AvatarCatalog.COUNT); assertEquals((1..64).toList(), AvatarCatalog.all)
        assertTrue(AvatarCatalog.isValid(1) && AvatarCatalog.isValid(64))
        assertFalse(AvatarCatalog.isValid(0)); assertFalse(AvatarCatalog.isValid(65)); assertFalse(AvatarCatalog.isValid(-3)); assertFalse(AvatarCatalog.isValid(null))
    }

    @Test fun unknownIdsFallBackToTheDefaultInitialsAvatar() {
        for (bad in listOf(null, 0, -1, 65, 999, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals(1, AvatarCatalog.normalise(bad)); assertTrue(AvatarCatalog.isInitials(bad)); assertEquals(-1, AvatarCatalog.glyphOf(bad))
        }
        assertEquals(7, AvatarCatalog.normalise(7)); assertEquals(64, AvatarCatalog.normalise(64))
    }

    @Test fun everyPresetFromTwoToSixtyFourIsAUniqueGlyphAndColourwayPair() {
        val seen = HashSet<Pair<Int, Int>>()
        for (id in 2..64) {
            val g = AvatarCatalog.glyphOf(id); val k = AvatarCatalog.colourwayOf(id)
            assertTrue("$id glyph $g", g in 0 until AvatarCatalog.GLYPH_COUNT); assertTrue("$id colourway $k", k in 0 until AvatarCatalog.colourways.size)
            assertTrue("$id repeats", seen.add(g to k))
        }
        assertEquals(63, seen.size)
        assertEquals(AvatarCatalog.GLYPH_COUNT, AvatarCatalog.glyphNames.size)
        assertEquals(0 to 0, AvatarCatalog.glyphOf(2) to AvatarCatalog.colourwayOf(2))
        assertEquals(15 to 0, AvatarCatalog.glyphOf(17) to AvatarCatalog.colourwayOf(17))
        assertEquals(0 to 1, AvatarCatalog.glyphOf(18) to AvatarCatalog.colourwayOf(18))
        assertEquals(14 to 3, AvatarCatalog.glyphOf(64) to AvatarCatalog.colourwayOf(64))
    }

    @Test fun glyphIsReadableOnEveryBackground() {
        for (cw in AvatarCatalog.colourways + AvatarCatalog.initialsColourway) assertTrue("${cw.name} %.2f".format(ratio(cw.fg, cw.bg)), ratio(cw.fg, cw.bg) >= 4.5)
    }

    @Test fun descriptionsAreSpokenSentencesAndSafeForBadIds() {
        assertEquals("Avatar 1: your initials", AvatarCatalog.description(1)); assertEquals("Avatar 1: your initials", AvatarCatalog.description(500))
        assertEquals("Avatar 2: whistle on green", AvatarCatalog.description(2))
        assertEquals("Avatar 64: sun on plum", AvatarCatalog.description(64))
    }

    @Test fun initialsFromNameThenEmail() {
        assertEquals("RK", AvatarCatalog.initials("Rob King", null)); assertEquals("RO", AvatarCatalog.initials("robbie", null))
        assertEquals("AB", AvatarCatalog.initials("anna-lisa bo", "x@y.z")); assertEquals("JO", AvatarCatalog.initials("  ", "jo.smith@mail.com"))
        assertEquals("?", AvatarCatalog.initials(null, null)); assertEquals("?", AvatarCatalog.initials("1234", "99@x"))
    }

    @Test fun nameRulesMirrorTheDatabaseCheck() {
        assertNull(ProfileEdit.nameProblem("Al")); assertNull(ProfileEdit.nameProblem("  Rob King  ")); assertNull(ProfileEdit.nameProblem("x".repeat(24)))
        assertTrue(ProfileEdit.nameProblem("A")!!.contains("at least")); assertTrue(ProfileEdit.nameProblem(" a ")!!.contains("at least"))
        assertTrue(ProfileEdit.nameProblem("x".repeat(25))!!.contains("at most"))
        assertEquals("That name is not available.", ProfileEdit.nameProblem("Deleted user")); assertEquals("That name is not available.", ProfileEdit.nameProblem("d-e-l-e-t-e-d  U.S.E.R"))
    }

    @Test fun patchBodyHasOnlyTheTwoGrantedColumnsAndOnlyValidIds() {
        assertEquals("{\"avatar_id\":12}", ProfileEdit.patchBody(null, 12))
        assertEquals("{\"display_name\":\"Rob\"}", ProfileEdit.patchBody("  Rob ", null))
        assertEquals("{\"display_name\":\"Rob\",\"avatar_id\":64}", ProfileEdit.patchBody("Rob", 64))
        assertEquals("{}", ProfileEdit.patchBody(null, 65)); assertEquals("{}", ProfileEdit.patchBody(null, 0))
        assertEquals("{\"display_name\":\"A\\\"B\"}", ProfileEdit.patchBody("A\"B", null)) // quotes are escaped
    }

    @Test fun savedOnlyWhenTheServerEchoesARow() {
        assertTrue(ProfileEdit.rowUpdated("""[{"avatar_id":5}]""")); assertFalse(ProfileEdit.rowUpdated("[]")); assertFalse(ProfileEdit.rowUpdated("")); assertFalse(ProfileEdit.rowUpdated("{}"))
    }

    @Test fun errorWordingNeverShowsCodes() {
        for (c in listOf<Int?>(null, 400, 401, 403, 409, 422, 500, 503)) { val t = ProfileEdit.errorText(c); assertFalse(t, t.any { it.isDigit() }) }
        assertTrue(ProfileEdit.errorText(null).startsWith("No connection"))
    }

    @Test fun leaderboardAndMemberAvatarsKeepOnlyValidIds() {
        val body = """[{"id":"a","display_name":"A","avatar_id":3},{"id":"b","display_name":"B","avatar_id":99},{"id":"c","display_name":"C","avatar_id":null},{"id":"d","display_name":"D"}]"""
        assertEquals(mapOf("a" to 3), CorrectionApi.parseAvatars(body))
        assertEquals(emptyMap<String, Int>(), CorrectionApi.parseAvatars("nope"))
        assertEquals(mapOf("a" to "A", "b" to "B", "c" to "C", "d" to "D"), CorrectionApi.parseNames(body))
        assertEquals(1, AvatarCatalog.normalise(CorrectionApi.parseAvatars(body)["b"])) // unknown -> default
    }
}
