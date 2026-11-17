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

enum class ThemeId(val label: String, val blurb: String) {
    PITCH("Pitch", "Green on black"),
    MIDNIGHT("Midnight", "Deep blue on near-black"),
    GRAPHITE("Graphite", "Neutral grey, white accent"),
    DAYLIGHT("Daylight", "Light, green accent"),
    SUNRISE("Sunrise", "Warm light, orange accent"),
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
        bg = 0xFF070B16, card = 0xFF0F1626, inner = 0xFF17203A, line = 0xFF26314F,
        text = 0xFFE6ECFA, muted = 0xFFA5B1CC, accent = 0xFF5B9DFF, accent2 = 0xFFC9D3F5, onAccent = 0xFF04112B,
        nav = 0xFF0A1020, badges = badges,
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

    /** The five concrete palettes (what the unit test checks). */
    val concrete: List<ThemeSpec> = listOf(pitch, midnight, graphite, daylight, sunrise)

    /** Concrete palette for a choice; "Follow phone" switches between Pitch and Daylight. */
    fun resolve(id: ThemeId, systemDark: Boolean): ThemeSpec = when (id) {
        ThemeId.PITCH -> pitch
        ThemeId.MIDNIGHT -> midnight
        ThemeId.GRAPHITE -> graphite
        ThemeId.DAYLIGHT -> daylight
        ThemeId.SUNRISE -> sunrise
        ThemeId.FOLLOW -> if (systemDark) pitch else daylight
    }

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
