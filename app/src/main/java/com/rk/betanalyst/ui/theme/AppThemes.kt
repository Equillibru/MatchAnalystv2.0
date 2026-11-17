package com.rk.betanalyst.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Design tokens of the selectable themes (owner request 17 Nov, replaces "follow the phone" as the only option).
 * Values are plain ARGB longs so a unit test can compute contrast ratios without Android classes.
 *
 * Roles: [accent] = Shared forecast and primary buttons; [accent2] = My model (a different lightness from [accent] in every
 * theme, so the two never differ by hue alone; the labels carry the meaning as well).
 */
class ThemeSpec(
    val id: ThemeId,
    val dark: Boolean,
    val bg: Long, val card: Long, val inner: Long, val line: Long,
    val text: Long, val muted: Long,
    val accent: Long, val accent2: Long, val onAccent: Long,
    val nav: Long,
    val badges: List<Long>, val onBadge: Long = 0xFFFFFFFF,
)

/** Picker groups (Settings > Appearance). "Follow phone" is listed on its own. */
enum class ThemeGroup(val label: String) { DARK("Dark"), LIGHT("Light"), WARM("Warm") }

enum class ThemeId(val label: String, val blurb: String) {
    PITCH("Pitch", "Green on black"),
    MIDNIGHT("Midnight", "Deep navy, soft blue accent"),
    GRAPHITE("Graphite", "Neutral grey, white accent"),
    DAYLIGHT("Daylight", "Light, green accent"),
    SUNRISE("Sunrise", "Warm light, orange accent"),
    EMBER("Ember", "Warm dark, amber accent"),
    COCOA("Cocoa", "Dark chocolate, soft gold"),
    TERRACOTTA("Terracotta", "Dark clay brown, coral accent"),
    SAND("Sand", "Warm light, terracotta accent"),
    FOLLOW("Follow phone", "Pitch at night, Daylight by day"),
}

object AppThemes {
    private val badges = listOf(0xFF2F4A3A, 0xFF3B4A66, 0xFF7A4E2F, 0xFF5A3B66, 0xFF2F5A58)

    val pitch = ThemeSpec(
        ThemeId.PITCH, true,
        bg = 0xFF0B100D, card = 0xFF151D18, inner = 0xFF1C2620, line = 0xFF2A372F,
        text = 0xFFE9F1EB, muted = 0xFFA3B5A9, accent = 0xFF22C55E, accent2 = 0xFFA8C6FF, onAccent = 0xFF06210F,
        nav = 0xFF0F1612, badges = badges,
    )
    val midnight = ThemeSpec(
        ThemeId.MIDNIGHT, true,
        bg = 0xFF0A0D14, card = 0xFF11151F, inner = 0xFF1A2030, line = 0xFF2A3144,
        text = 0xFFE4E8F0, muted = 0xFFA2ABBF, accent = 0xFF7FA3D6, accent2 = 0xFFC8D0E4, onAccent = 0xFF0A1220,
        nav = 0xFF0D1119, badges = badges,
    )
    val graphite = ThemeSpec(
        ThemeId.GRAPHITE, true,
        bg = 0xFF111214, card = 0xFF1A1C1F, inner = 0xFF24272B, line = 0xFF3A3E44,
        text = 0xFFF2F3F5, muted = 0xFFB0B5BC, accent = 0xFFFFFFFF, accent2 = 0xFF8E9BAE, onAccent = 0xFF111214,
        nav = 0xFF16181B, badges = badges,
    )
    val daylight = ThemeSpec(
        ThemeId.DAYLIGHT, false,
        bg = 0xFFF4F8F5, card = 0xFFFFFFFF, inner = 0xFFE8F0EA, line = 0xFFD0DDD3,
        text = 0xFF101A13, muted = 0xFF4A5B50, accent = 0xFF136B34, accent2 = 0xFF1E3A8A, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFFFF, badges = badges,
    )
    val sunrise = ThemeSpec(
        ThemeId.SUNRISE, false,
        bg = 0xFFFFF8F0, card = 0xFFFFFFFF, inner = 0xFFFBEBDD, line = 0xFFEBD3BE,
        text = 0xFF2A1A10, muted = 0xFF6B4F3C, accent = 0xFFB33A08, accent2 = 0xFF3B2A8F, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFFFF, badges = badges,
    )

    private val warmBadges = listOf(0xFF8A4B2A, 0xFF6B4A2E, 0xFF7A3E3E, 0xFF5E5A2E, 0xFF4F5E4A)

    /** Warm dark: charcoal-brown, amber accent. My model is a pale peach (much lighter than the amber). */
    val ember = ThemeSpec(
        ThemeId.EMBER, true,
        bg = 0xFF17120F, card = 0xFF211A16, inner = 0xFF2B221D, line = 0xFF3D3029,
        text = 0xFFF3E9E0, muted = 0xFFBDAA9C, accent = 0xFFF2A33A, accent2 = 0xFFF3D2BA, onAccent = 0xFF2A1700,
        nav = 0xFF1B1512, badges = warmBadges,
    )
    /** Dark chocolate with soft gold. */
    val cocoa = ThemeSpec(
        ThemeId.COCOA, true,
        bg = 0xFF1B1410, card = 0xFF261C17, inner = 0xFF31251E, line = 0xFF45342B,
        text = 0xFFF1E6D6, muted = 0xFFBBA791, accent = 0xFFD2A844, accent2 = 0xFFF0CDBB, onAccent = 0xFF2A1D05,
        nav = 0xFF20170F, badges = warmBadges,
    )
    /** Dark brown-clay with a coral accent. */
    val terracotta = ThemeSpec(
        ThemeId.TERRACOTTA, true,
        bg = 0xFF1F1411, card = 0xFF2B1C17, inner = 0xFF37241D, line = 0xFF4D342B,
        text = 0xFFF5E6DC, muted = 0xFFC9AD9C, accent = 0xFFF08A6C, accent2 = 0xFFF3D8C4, onAccent = 0xFF2A0F08,
        nav = 0xFF241713, badges = warmBadges,
    )
    /** Warm light: cream background, terracotta accent, My model in deep blue (a lot darker). */
    val sand = ThemeSpec(
        ThemeId.SAND, false,
        bg = 0xFFF7F0E4, card = 0xFFFFFBF3, inner = 0xFFEFE4D2, line = 0xFFDCCBB0,
        text = 0xFF2B2118, muted = 0xFF64523F, accent = 0xFFA8452A, accent2 = 0xFF2F4C73, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFBF3, badges = warmBadges,
    )

    /** The nine concrete palettes (what the unit test checks). "Follow phone" is not a palette of its own. */
    val concrete: List<ThemeSpec> = listOf(pitch, midnight, graphite, daylight, sunrise, ember, cocoa, terracotta, sand)

    /** Concrete palette for a choice; "Follow phone" switches between Pitch and Daylight. */
    fun resolve(id: ThemeId, systemDark: Boolean): ThemeSpec = when (id) {
        ThemeId.PITCH -> pitch
        ThemeId.MIDNIGHT -> midnight
        ThemeId.GRAPHITE -> graphite
        ThemeId.DAYLIGHT -> daylight
        ThemeId.SUNRISE -> sunrise
        ThemeId.EMBER -> ember
        ThemeId.COCOA -> cocoa
        ThemeId.TERRACOTTA -> terracotta
        ThemeId.SAND -> sand
        ThemeId.FOLLOW -> if (systemDark) pitch else daylight
    }

    /** The picker's groups, in display order. Every concrete theme is in exactly one group; "Follow phone" is in none. */
    val groups: List<Pair<ThemeGroup, List<ThemeId>>> = listOf(
        ThemeGroup.DARK to listOf(ThemeId.PITCH, ThemeId.MIDNIGHT, ThemeId.GRAPHITE),
        ThemeGroup.LIGHT to listOf(ThemeId.DAYLIGHT),
        ThemeGroup.WARM to listOf(ThemeId.EMBER, ThemeId.COCOA, ThemeId.TERRACOTTA, ThemeId.SAND, ThemeId.SUNRISE),
    )

    fun fromName(name: String?): ThemeId = ThemeId.values().firstOrNull { it.name == name } ?: ThemeId.PITCH
}

/** The chosen theme, remembered on this phone only (SharedPreferences). Never sent anywhere. */
object ThemeStore {
    private const val PREFS = "ui_theme"
    private const val KEY = "theme_id"
    private val _id = MutableStateFlow(ThemeId.PITCH)
    val id: StateFlow<ThemeId> = _id.asStateFlow()
    @Volatile private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val saved = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        _id.value = AppThemes.fromName(saved)
    }

    fun set(context: Context, id: ThemeId) {
        _id.value = id
        loaded = true
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id.name).apply()
    }
}
