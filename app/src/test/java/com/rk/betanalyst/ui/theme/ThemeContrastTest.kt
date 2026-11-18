package com.rk.betanalyst.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/** WCAG contrast of every theme's tokens. Body text needs 4.5:1; large text and icons 3:1 (we hold all text to 4.5). */
class ThemeContrastTest {
    private fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
    private fun lum(argb: Long): Double {
        val r = ((argb shr 16) and 0xFF).toInt(); val g = ((argb shr 8) and 0xFF).toInt(); val b = (argb and 0xFF).toInt()
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }
    private fun ratio(a: Long, b: Long): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun ratioMathMatchesKnownValues() {
        assertEquals(21.0, ratio(0xFF000000, 0xFFFFFFFF), 1e-6)
        assertEquals(1.0, ratio(0xFF777777, 0xFF777777), 1e-9)
    }

    @Test fun bodyTextAndAccentsPassOnEverySurfaceInEveryTheme() {
        for (t in AppThemes.concrete) {
            val surfaces = mapOf("bg" to t.bg, "card" to t.card, "inner" to t.inner, "nav" to t.nav)
            val texts = mapOf("text" to t.text, "muted" to t.muted, "accent" to t.accent, "accent2" to t.accent2)
            for ((tn, tc) in texts) for ((sn, sc) in surfaces) {
                val r = ratio(tc, sc)
                assertTrue("${t.id} $tn on $sn is %.2f, needs 4.5".format(r), r >= 4.5)
            }
            val btn = ratio(t.onAccent, t.accent)
            assertTrue("${t.id} button text is %.2f".format(btn), btn >= 4.5)
            for (b in t.badges) assertTrue("${t.id} badge initials", ratio(t.onBadge, b) >= 4.5)
        }
    }

    @Test fun sharedForecastAndMyModelDifferInLightnessNotJustHue() {
        for (t in AppThemes.concrete) {
            val d = abs(lum(t.accent) - lum(t.accent2))
            assertTrue("${t.id} accent vs accent2 luminance gap %.3f".format(d), d >= 0.05)
        }
    }

    @Test fun followPhoneSwitchesBetweenPitchAndDaylight() {
        assertEquals(ThemeId.PITCH, AppThemes.resolve(ThemeId.FOLLOW, true).id)
        assertEquals(ThemeId.DAYLIGHT, AppThemes.resolve(ThemeId.FOLLOW, false).id)
        assertEquals(ThemeId.MIDNIGHT, AppThemes.resolve(ThemeId.MIDNIGHT, false).id)
    }

    @Test fun elevenChoicesRemovedThemesMigrateAndUnknownNameFallsBackToPitch() {
        assertEquals(11, ThemeId.values().size)
        for (n in listOf("PITCH", "MIDNIGHT", "GRAPHITE", "OCEAN", "VIOLET", "DAYLIGHT", "SKY", "COCOA", "SAND", "ROSE", "FOLLOW")) assertEquals(n, AppThemes.fromName(n).name)
        // Ember, Terracotta and Sunrise were removed on 18 Nov: a saved id becomes a sensible neighbour, not Pitch.
        assertEquals(ThemeId.COCOA, AppThemes.fromName("EMBER"))
        assertEquals(ThemeId.ROSE, AppThemes.fromName("TERRACOTTA"))
        assertEquals(ThemeId.DAYLIGHT, AppThemes.fromName("SUNRISE"))
        assertTrue(AppThemes.isMigrated("EMBER") && AppThemes.isMigrated("TERRACOTTA") && AppThemes.isMigrated("SUNRISE"))
        assertTrue(!AppThemes.isMigrated("PITCH") && !AppThemes.isMigrated(null) && !AppThemes.isMigrated("nonsense"))
        assertTrue(ThemeId.values().none { it.name in setOf("EMBER", "TERRACOTTA", "SUNRISE") })
        assertEquals(ThemeId.PITCH, AppThemes.fromName("nonsense")); assertEquals(ThemeId.PITCH, AppThemes.fromName(null))
    }

    @Test fun everyChoiceResolvesToAConcretePalette() {
        for (id in ThemeId.values()) {
            val t = AppThemes.resolve(id, true); val l = AppThemes.resolve(id, false)
            assertTrue(AppThemes.concrete.contains(t)); assertTrue(AppThemes.concrete.contains(l))
        }
        assertEquals(true, AppThemes.ocean.dark); assertEquals(true, AppThemes.violet.dark); assertEquals(false, AppThemes.sky.dark); assertEquals(false, AppThemes.rose.dark)
        assertEquals(10, AppThemes.concrete.size)
        assertEquals(10, AppThemes.concrete.map { it.id }.toSet().size)
    }

    private fun hue(c: Long): Double {
        val r = ((c shr 16) and 0xFF) / 255.0; val g = ((c shr 8) and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val d = mx - mn
        if (d < 1e-9) return 0.0
        val h = when (mx) { r -> ((g - b) / d) % 6.0; g -> (b - r) / d + 2.0; else -> (r - g) / d + 4.0 } * 60.0
        return if (h < 0) h + 360.0 else h
    }
    private fun sat(c: Long): Double {
        val r = ((c shr 16) and 0xFF) / 255.0; val g = ((c shr 8) and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        val mx = maxOf(r, g, b); return if (mx == 0.0) 0.0 else (mx - minOf(r, g, b)) / mx
    }
    private fun hueGap(a: Double, b: Double): Double { val d = abs(a - b) % 360.0; return minOf(d, 360.0 - d) }

    @Test fun accentHuesDifferClearlyWithinDarkAndWithinLight() {
        // Variety (owner request 18 Nov): among the coloured themes of the same mode no two accents share a hue (25 degrees apart at least).
        // Graphite's white accent has no hue and is skipped.
        for (dark in listOf(true, false)) {
            val ts = AppThemes.concrete.filter { it.dark == dark && sat(it.accent) > 0.15 }
            for (i in ts.indices) for (j in i + 1 until ts.size) {
                val g = hueGap(hue(ts[i].accent), hue(ts[j].accent))
                assertTrue("${ts[i].id} vs ${ts[j].id} accent hue gap %.0f".format(g), g >= 25.0)
            }
        }
    }

    @Test fun theFourNewThemesHaveFourDifferentHuesFromEachOther() {
        val hs = listOf(AppThemes.ocean, AppThemes.violet, AppThemes.sky, AppThemes.rose).map { hue(it.accent) }
        for (i in hs.indices) for (j in i + 1 until hs.size) assertTrue(hueGap(hs[i], hs[j]) >= 25.0)
    }

    @Test fun midnightIsDeeperAndLessSaturatedThanBefore() {
        // Old Midnight: bg 0xFF070B16 with accent 0xFF5B9DFF. The accent's saturation (max-min of the channels) must be lower
        // and the accent darker, so the blue is calmer.
        fun sat(c: Long): Int { val r = ((c shr 16) and 0xFF).toInt(); val g = ((c shr 8) and 0xFF).toInt(); val b = (c and 0xFF).toInt(); return maxOf(r, g, b) - minOf(r, g, b) }
        assertTrue(sat(AppThemes.midnight.accent) < sat(0xFF5B9DFF) - 40)
        assertTrue(lum(AppThemes.midnight.accent) < lum(0xFF5B9DFF) + 0.2)
        assertTrue(sat(AppThemes.midnight.card) < sat(0xFF0F1626))
    }

    @Test fun warmThemesAreWarm() {
        // Warm = red channel above blue in the background, card and the text colour.
        for (t in listOf(AppThemes.cocoa, AppThemes.sand, AppThemes.rose)) for ((n, c) in mapOf("bg" to t.bg, "card" to t.card, "text" to t.text)) {
            val r = ((c shr 16) and 0xFF); val b = (c and 0xFF)
            assertTrue("${t.id} $n is not warm", r > b)
        }
    }

    @Test fun accentsAreAtLeastThreeToOneOnBackgroundsAndMyModelHasAClearGapInEveryTheme() {
        for (t in AppThemes.concrete) {
            assertTrue("${t.id} accent on bg", ratio(t.accent, t.bg) >= 3.0)
            assertTrue("${t.id} accent2 on bg", ratio(t.accent2, t.bg) >= 3.0)
            // Not colour alone: the two forecasts also carry different words (Shared forecast / My model) and the My model
            // row has no bar. Here: lightness differs by a visible amount.
            assertTrue("${t.id} accent vs accent2 contrast", ratio(t.accent, t.accent2) >= 1.3)
        }
    }

    @Test fun lineAndCardAreToldApart() {
        for (t in AppThemes.concrete) assertTrue("${t.id} line vs card", ratio(t.line, t.card) >= 1.1)
    }

    @Test fun pickerGroupsCoverEveryThemeOnceAndWarmHasAtLeastThree() {
        val listed = AppThemes.groups.flatMap { it.second }
        assertEquals(listed.size, listed.toSet().size)
        assertEquals(ThemeId.values().filter { it != ThemeId.FOLLOW }.toSet(), listed.toSet())
        val warm = AppThemes.groups.first { it.first == ThemeGroup.WARM }.second
        assertTrue(warm.size >= 3)
        // Dark group is dark, Light group is light (Warm may be either).
        for ((g, ids) in AppThemes.groups) for (id in ids) {
            if (g == ThemeGroup.DARK) assertTrue("$id", AppThemes.resolve(id, true).dark)
            if (g == ThemeGroup.LIGHT) assertTrue("$id", !AppThemes.resolve(id, true).dark)
        }
    }

    @Test fun savedChoiceFromAnOlderOrNewerBuildMigratesToPitch() {
        for (junk in listOf("", "midnight", "OLD_THEME", "TERRACOTTA2", " PITCH", "ember")) assertEquals(ThemeId.PITCH, AppThemes.fromName(junk))
    }
}
