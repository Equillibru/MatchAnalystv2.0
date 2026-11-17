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

    @Test fun sixChoicesAndUnknownNameFallsBackToPitch() {
        assertEquals(6, ThemeId.values().size)
        assertEquals(ThemeId.PITCH, AppThemes.fromName("nonsense")); assertEquals(ThemeId.PITCH, AppThemes.fromName(null))
        assertEquals(ThemeId.SUNRISE, AppThemes.fromName("SUNRISE"))
    }
}
