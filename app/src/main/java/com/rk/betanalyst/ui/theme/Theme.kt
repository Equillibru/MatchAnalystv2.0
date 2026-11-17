package com.rk.betanalyst.ui.theme

import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import com.rk.betanalyst.ui.redesign.toRd
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Bet Analyst brand theme: pitch-green primary, amber accent (highlights / edge), neutral dark surfaces.
 * Dynamic color is intentionally disabled so the brand always shows.
 */

// Pitch green family
private val Green300 = Color(0xFF86EFAC)
private val Green400 = Color(0xFF4ADE80)
private val Green500 = Color(0xFF22C55E)
private val Green600 = Color(0xFF16A34A)
private val Green700 = Color(0xFF15803D)
private val Green900 = Color(0xFF14532D)
private val Green950 = Color(0xFF052E16)
private val Green100 = Color(0xFFDCFCE7)

// Amber accent
private val Amber300 = Color(0xFFFCD34D)
private val Amber400 = Color(0xFFFBBF24)
private val Amber500 = Color(0xFFF59E0B)
private val Amber700 = Color(0xFFB45309)
private val Amber900 = Color(0xFF78350F)
private val Amber100 = Color(0xFFFEF3C7)

private val DarkColors = darkColorScheme(
    primary = Green500,
    onPrimary = Green950,
    primaryContainer = Green900,
    onPrimaryContainer = Green100,
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF1F2A24),
    onSecondaryContainer = Color(0xFFD9E5DD),
    tertiary = Amber400,
    onTertiary = Color(0xFF3B2300),
    tertiaryContainer = Amber900,
    onTertiaryContainer = Amber100,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFECACA),
    background = Color(0xFF0A0F0C),
    onBackground = Color(0xFFE6EDE8),
    surface = Color(0xFF0A0F0C),
    onSurface = Color(0xFFE6EDE8),
    surfaceVariant = Color(0xFF26302A),
    onSurfaceVariant = Color(0xFFA3B1A8),
    outline = Color(0xFF4B5A50),
    outlineVariant = Color(0xFF2C3630),
    surfaceDim = Color(0xFF0A0F0C),
    surfaceBright = Color(0xFF2A332D),
    surfaceContainerLowest = Color(0xFF060A08),
    surfaceContainerLow = Color(0xFF111814),
    surfaceContainer = Color(0xFF141C17),
    surfaceContainerHigh = Color(0xFF1A231D),
    surfaceContainerHighest = Color(0xFF212B24),
    inverseSurface = Color(0xFFE6EDE8),
    inverseOnSurface = Color(0xFF141C17),
    inversePrimary = Green700,
)

private val LightColors = lightColorScheme(
    primary = Green700,
    onPrimary = Color.White,
    primaryContainer = Green100,
    onPrimaryContainer = Green950,
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3EDE6),
    onSecondaryContainer = Color(0xFF16261C),
    tertiary = Amber700,
    onTertiary = Color.White,
    tertiaryContainer = Amber100,
    onTertiaryContainer = Color(0xFF451A03),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    background = Color(0xFFF6F8F6),
    onBackground = Color(0xFF111814),
    surface = Color(0xFFF6F8F6),
    onSurface = Color(0xFF111814),
    surfaceVariant = Color(0xFFE1E8E3),
    onSurfaceVariant = Color(0xFF4A5A50),
    outline = Color(0xFF8A988F),
    outlineVariant = Color(0xFFCCD6CF),
    surfaceDim = Color(0xFFDDE3DF),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FBF9),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF1F5F2),
    surfaceContainerHighest = Color(0xFFE9EFEB),
    inverseSurface = Color(0xFF1A231D),
    inverseOnSurface = Color(0xFFE6EDE8),
    inversePrimary = Green400,
)

/** Brand colours that Material's scheme has no slot for (probability bands, win/loss). */
@Immutable
data class BetColors(
    val high: Color, val onHigh: Color,         // chance >= 70%
    val mid: Color, val onMid: Color,           // 55–70%
    val low: Color, val onLow: Color,           // < 55%
    val win: Color, val loss: Color,
    val accent: Color,                          // amber highlight
    val chartLine: Color, val chartGoal: Color,
    // v1.3 chart series (distinct hues; charts also use dash patterns so colour is never the only cue)
    val seriesModel: Color = chartLine,         // our blended model
    val seriesMarket: Color = Color(0xFF3B82F6), // bookmaker (margin-free)
    val seriesLearned: Color = Color(0xFFC026D3),// learning model
    val seriesActual: Color = accent,           // what actually happened
    val chartGrid: Color = Color(0x33FFFFFF),
)

private val DarkBet = BetColors(
    high = Color(0xFF166534), onHigh = Green100,
    mid = Color(0xFF854D0E), onMid = Amber100,
    low = Color(0xFF2C3630), onLow = Color(0xFFCBD5CF),
    win = Green400, loss = Color(0xFFF87171),
    accent = Amber400,
    chartLine = Green400, chartGoal = Amber400,
    // validated (dataviz validator, dark surface #1A231D): all pass, CVD warn band -> charts add dashes + labels
    seriesModel = Color(0xFF16A34A),
    seriesMarket = Color(0xFF3B82F6),
    seriesLearned = Color(0xFFC026D3),
    seriesActual = Color(0xFFD97706),
    chartGrid = Color(0xFF2C3630),
)

private val LightBet = BetColors(
    high = Green100, onHigh = Green900,
    mid = Amber100, onMid = Color(0xFF78350F),
    low = Color(0xFFE5E9E6), onLow = Color(0xFF374151),
    win = Green700, loss = Color(0xFFDC2626),
    accent = Amber700,
    chartLine = Green600, chartGoal = Amber500,
    seriesModel = Green700,
    seriesMarket = Color(0xFF0369A1),
    seriesLearned = Color(0xFF6D28D9),
    seriesActual = Amber700,
    chartGrid = Color(0xFFDCE3DE),
)

val LocalBetColors = staticCompositionLocalOf { DarkBet }

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Scoreboard face: the platform's condensed sans (Roboto Condensed on Samsung/AOSP) for numbers and
 * headings, regular sans for reading text. Tabular figures everywhere so columns of odds line up.
 */
private val Scoreboard: FontFamily = FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

private fun appTypography(): Typography {
    val base = Typography()
    val tnum = "tnum"
    return base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        displayMedium = base.displayMedium.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        displaySmall = base.displaySmall.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        headlineLarge = base.headlineLarge.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        headlineMedium = base.headlineMedium.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        headlineSmall = base.headlineSmall.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        titleLarge = base.titleLarge.copy(fontFamily = Scoreboard, fontWeight = FontWeight.Bold, fontFeatureSettings = tnum),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = tnum),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = tnum),
        bodyLarge = base.bodyLarge.copy(fontFeatureSettings = tnum),
        bodyMedium = base.bodyMedium.copy(fontFeatureSettings = tnum),
        bodySmall = base.bodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = tnum),
        labelLarge = base.labelLarge.copy(fontFeatureSettings = tnum),
        labelMedium = base.labelMedium.copy(fontSize = 12.sp, fontFeatureSettings = tnum),
        labelSmall = base.labelSmall.copy(fontSize = 12.sp, fontFeatureSettings = tnum),
    )
}

private val AppTypography: Typography = appTypography()

/** Material scheme for a theme: the old dark/light scheme with the theme's tokens laid over it. */
private fun schemeFor(t: ThemeSpec): androidx.compose.material3.ColorScheme {
    val base = if (t.dark) DarkColors else LightColors
    return base.copy(
        primary = Color(t.accent), onPrimary = Color(t.onAccent),
        primaryContainer = Color(t.inner), onPrimaryContainer = Color(t.text),
        secondary = Color(t.accent2), onSecondary = Color(t.bg),
        secondaryContainer = Color(t.inner), onSecondaryContainer = Color(t.text),
        tertiary = Color(t.accent2), onTertiary = Color(t.bg),
        background = Color(t.bg), onBackground = Color(t.text),
        surface = Color(t.bg), onSurface = Color(t.text),
        surfaceVariant = Color(t.inner), onSurfaceVariant = Color(t.muted),
        outline = Color(t.muted), outlineVariant = Color(t.line),
        surfaceDim = Color(t.bg), surfaceBright = Color(t.inner),
        surfaceContainerLowest = Color(t.bg), surfaceContainerLow = Color(t.bg),
        surfaceContainer = Color(t.card), surfaceContainerHigh = Color(t.card), surfaceContainerHighest = Color(t.inner),
        inversePrimary = Color(t.accent),
    )
}

@Composable
fun BetAnalystTheme(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    ThemeStore.init(context)
    val choice by ThemeStore.id.collectAsState()
    val spec = AppThemes.resolve(choice, isSystemInDarkTheme())
    val tokens = remember(spec) { spec.toRd() }

    // Status and navigation bars follow the theme (colour and light/dark icons).
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            var ctx: android.content.Context? = view.context
            while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) ctx = ctx.baseContext
            val window = (ctx as? android.app.Activity)?.window
            if (window != null) {
                @Suppress("DEPRECATION")
                window.statusBarColor = Color(spec.bg).toArgb()
                @Suppress("DEPRECATION")
                window.navigationBarColor = Color(spec.nav).toArgb()
                val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !spec.dark
                controller.isAppearanceLightNavigationBars = !spec.dark
            }
        }
    }

    CompositionLocalProvider(
        LocalBetColors provides if (spec.dark) DarkBet else LightBet,
        com.rk.betanalyst.ui.redesign.LocalRd provides tokens,
    ) {
        MaterialTheme(
            colorScheme = schemeFor(spec),
            shapes = AppShapes,
            typography = AppTypography,
            content = content,
        )
    }
}
