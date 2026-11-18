package com.rk.betanalyst.v2

/**
 * Wording and size budget of the Profile screen (docs/v2/mobile/HANDOFF.md, "Tips, grouping, Personalise" section). Pure Kotlin, unit tested on the JVM.
 *
 * Layout, top to bottom: your picture and name, one `Personalise` button, one `Theme: <name>` row, then three entries
 * (Account, Terms and disclaimer, Settings). It has to fit on one screen without scrolling at the default font size.
 */
object ProfileText {
    const val PERSONALISE = "Personalise"
    const val PERSONALISE_SPOKEN = "Personalise: choose a picture or photo and change your name"
    const val THEME_SHEET_TITLE = "Theme"
    const val THEME_NOTE = "Stored on this phone only."
    const val ACCOUNT_TITLE = "Account"
    const val ACCOUNT_HINT = "Sign in with Google, sign out"
    const val SETTINGS_TITLE = "Settings"
    const val SETTINGS_HINT = "Keys, notifications and preferences"
    const val DONE = "Done"
    const val SIGNED_OUT_NOTE = "Sign in to choose a picture and a name. Themes work without signing in."

    fun themeRow(label: String) = "Theme: $label"
    fun themeRowSpoken(label: String) = "Theme: $label. Tap to change."

    /** Entries under the Theme row, in order: title and hint. */
    val entries: List<Pair<String, String>> = listOf(
        ACCOUNT_TITLE to ACCOUNT_HINT,
        TermsText.MENU_TITLE to TermsText.MENU_HINT,
        SETTINGS_TITLE to SETTINGS_HINT,
    )

    // Layout budget in dp at default font size (rows grow with larger text; the screen then scrolls, nothing is cut).
    const val PAD_TOP = 12
    const val GAP = 12
    const val HEADER_ROW = 64
    const val BUTTON = 48
    const val THEME_ROW = 56
    const val ENTRY = 56
    const val ENTRY_GAP = 2
    const val PAD_BOTTOM = 12

    /** Height of the whole screen content at default font size. */
    fun heightDp(entryCount: Int = entries.size): Int =
        PAD_TOP + HEADER_ROW + GAP + BUTTON + GAP + THEME_ROW + GAP + entryCount * ENTRY + (entryCount - 1) * ENTRY_GAP + PAD_BOTTOM

    /** What the screen had before: avatar row 72, two stacked buttons 2 x 48 + 8, a heading and the full picker (about 11 tiles of 72 in two columns plus 4 labels), 3 entries. About. */
    const val OLD_HEIGHT_DP = 12 + 72 + 12 + (48 + 8 + 48) + 12 + 28 + 12 + 4 * 30 + 6 * (72 + 10) + 20 + 12 + 3 * 56 + 4

    val all: List<String> = listOf(
        PERSONALISE, PERSONALISE_SPOKEN, THEME_SHEET_TITLE, THEME_NOTE, ACCOUNT_HINT, SETTINGS_HINT, DONE, SIGNED_OUT_NOTE,
        themeRow("Midnight"), themeRowSpoken("Midnight"),
    ) + entries.map { it.first } + entries.map { it.second }
}
