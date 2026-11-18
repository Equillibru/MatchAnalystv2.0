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

/** Picker groups (Profile > Theme). "Follow phone" is listed on its own. */
enum class ThemeGroup(val label: String) { DARK("Dark"), LIGHT("Light"), WARM("Warm") }

enum class ThemeId(val label: String, val blurb: String) {
    PITCH("Pitch", "Green on black"),
    MIDNIGHT("Midnight", "Deep navy, soft blue accent"),
    GRAPHITE("Graphite", "Neutral grey, white accent"),
    OCEAN("Ocean", "Deep teal-navy, cyan accent"),
    VIOLET("Violet", "Dark aubergine, lilac accent"),
    DAYLIGHT("Daylight", "Light, green accent"),
    SKY("Sky", "Light blue-white, blue accent"),
    COCOA("Cocoa", "Dark chocolate, soft gold"),
    SAND("Sand", "Warm light, terracotta accent"),
    ROSE("Rose", "Soft rose-white, deep rose accent"),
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
    /** Dark teal-navy with a cyan accent: the cool, green-blue dark option. My model is a pale sand (far lighter than the cyan). */
    val ocean = ThemeSpec(
        ThemeId.OCEAN, true,
        bg = 0xFF06161C, card = 0xFF0D222B, inner = 0xFF133038, line = 0xFF1F4552,
        text = 0xFFE3F4F6, muted = 0xFF9CBCC4, accent = 0xFF1FB8D1, accent2 = 0xFFF2E3BC, onAccent = 0xFF021A1F,
        nav = 0xFF0A1B22, badges = listOf(0xFF155E6B, 0xFF1F4E78, 0xFF2F6B55, 0xFF5E4A8A, 0xFF7A4F2F),
    )
    /** Dark aubergine with a lilac accent: the purple option. My model is a pale peach. */
    val violet = ThemeSpec(
        ThemeId.VIOLET, true,
        bg = 0xFF140B1A, card = 0xFF1E1226, inner = 0xFF2A1A35, line = 0xFF3F2A4D,
        text = 0xFFF1E8F7, muted = 0xFFB8A3C7, accent = 0xFFC084FC, accent2 = 0xFFF7D9B0, onAccent = 0xFF1D0733,
        nav = 0xFF180F20, badges = listOf(0xFF6B2E8A, 0xFF4A3B8F, 0xFF8A2E5E, 0xFF2E5E8A, 0xFF5A3B66),
    )
    val daylight = ThemeSpec(
        ThemeId.DAYLIGHT, false,
        bg = 0xFFF4F8F5, card = 0xFFFFFFFF, inner = 0xFFE8F0EA, line = 0xFFD0DDD3,
        text = 0xFF101A13, muted = 0xFF4A5B50, accent = 0xFF136B34, accent2 = 0xFF1E3A8A, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFFFF, badges = badges,
    )

    /** Light blue-white with a strong blue accent: the cool light option (Daylight is the green one). My model is deep plum. */
    val sky = ThemeSpec(
        ThemeId.SKY, false,
        bg = 0xFFF2F7FD, card = 0xFFFFFFFF, inner = 0xFFE3EDF9, line = 0xFFC9D9EC,
        text = 0xFF0E1A2B, muted = 0xFF475A73, accent = 0xFF1A5AC8, accent2 = 0xFF3B1F6E, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFFFF, badges = listOf(0xFF1F4E9A, 0xFF2F6B7A, 0xFF5A3B8A, 0xFF2F5A3A, 0xFF8A4B2A),
    )
    /** Soft rose-white with a deep rose accent, My model in deep teal. Replaces the old Sunrise and Terracotta. */
    val rose = ThemeSpec(
        ThemeId.ROSE, false,
        bg = 0xFFFFF4F5, card = 0xFFFFFCFC, inner = 0xFFFCE4E8, line = 0xFFEFC7CF,
        text = 0xFF2B1218, muted = 0xFF6E4650, accent = 0xFFB4234F, accent2 = 0xFF123A47, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFCFC, badges = listOf(0xFFA3294F, 0xFF7A3E8A, 0xFF8A4B2A, 0xFF2F5E6B, 0xFF5E4A2E),
    )

    private val warmBadges = listOf(0xFF8A4B2A, 0xFF6B4A2E, 0xFF7A3E3E, 0xFF5E5A2E, 0xFF4F5E4A)

    /** Dark chocolate with soft gold. */
    val cocoa = ThemeSpec(
        ThemeId.COCOA, true,
        bg = 0xFF1B1410, card = 0xFF261C17, inner = 0xFF31251E, line = 0xFF45342B,
        text = 0xFFF1E6D6, muted = 0xFFBBA791, accent = 0xFFD2A844, accent2 = 0xFFF0CDBB, onAccent = 0xFF2A1D05,
        nav = 0xFF20170F, badges = warmBadges,
    )
    /** Warm light: cream background, terracotta accent, My model in deep blue (a lot darker). */
    val sand = ThemeSpec(
        ThemeId.SAND, false,
        bg = 0xFFF7F0E4, card = 0xFFFFFBF3, inner = 0xFFEFE4D2, line = 0xFFDCCBB0,
        text = 0xFF2B2118, muted = 0xFF64523F, accent = 0xFFA8452A, accent2 = 0xFF2F4C73, onAccent = 0xFFFFFFFF,
        nav = 0xFFFFFBF3, badges = warmBadges,
    )

    /** The ten concrete palettes (what the unit test checks). "Follow phone" is not a palette of its own. */
    val concrete: List<ThemeSpec> = listOf(pitch, midnight, graphite, ocean, violet, daylight, sky, cocoa, sand, rose)

    /** Concrete palette for a choice; "Follow phone" switches between Pitch and Daylight. */
    fun resolve(id: ThemeId, systemDark: Boolean): ThemeSpec = when (id) {
        ThemeId.PITCH -> pitch
        ThemeId.MIDNIGHT -> midnight
        ThemeId.GRAPHITE -> graphite
        ThemeId.OCEAN -> ocean
        ThemeId.VIOLET -> violet
        ThemeId.DAYLIGHT -> daylight
        ThemeId.SKY -> sky
        ThemeId.COCOA -> cocoa
        ThemeId.SAND -> sand
        ThemeId.ROSE -> rose
        ThemeId.FOLLOW -> if (systemDark) pitch else daylight
    }

    /** The picker's groups, in display order. Every concrete theme is in exactly one group; "Follow phone" is in none. */
    val groups: List<Pair<ThemeGroup, List<ThemeId>>> = listOf(
        ThemeGroup.DARK to listOf(ThemeId.PITCH, ThemeId.MIDNIGHT, ThemeId.GRAPHITE, ThemeId.OCEAN, ThemeId.VIOLET),
        ThemeGroup.LIGHT to listOf(ThemeId.DAYLIGHT, ThemeId.SKY),
        ThemeGroup.WARM to listOf(ThemeId.COCOA, ThemeId.SAND, ThemeId.ROSE),
    )

    /**
     * Themes removed on 18 Nov and what a saved choice becomes (owner request: more variety of hue). Matching is exact on the
     * saved id; anything else unknown falls back to Pitch.
     */
    val migrated: Map<String, ThemeId> = mapOf(
        "EMBER" to ThemeId.COCOA,        // warm dark -> the other warm dark
        "TERRACOTTA" to ThemeId.ROSE,    // coral accent -> the rose accent
        "SUNRISE" to ThemeId.DAYLIGHT,   // light, warm -> the light default
    )

    fun fromName(name: String?): ThemeId =
        ThemeId.values().firstOrNull { it.name == name } ?: migrated[name] ?: ThemeId.PITCH

    /** True when [name] is a saved id that no longer exists and has been mapped to another theme (so the store rewrites it). */
    fun isMigrated(name: String?): Boolean = name != null && migrated.containsKey(name)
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
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY, null)
        _id.value = AppThemes.fromName(saved)
        // A removed theme is rewritten once, so the saved value is always a current id (the prefs key itself is unchanged).
        if (AppThemes.isMigrated(saved)) prefs.edit().putString(KEY, _id.value.name).apply()
    }

    fun set(context: Context, id: ThemeId) {
        _id.value = id
        loaded = true
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id.name).apply()
    }
}
