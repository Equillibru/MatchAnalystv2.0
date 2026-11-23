package com.rk.betanalyst.ui.nav

/**
 * Pure rules of the bottom bar, so they can be unit tested without Android (owner request 17 Nov: from Settings, Account
 * or any other secondary screen a tap on any bottom tab must leave it, and system back must work).
 */
object TabNav {
    /** The five top-level tabs, in order. */
    val TAB_ROUTES = listOf(Routes.MATCHES, Routes.TRACKER, Routes.AGENT, Routes.TOURNAMENTS, Routes.STATS)

    /** Screens that are not tabs and are reached from a profile button or a link: Settings, Account, the profile list. */
    val SECONDARY = setOf(Routes.SETTINGS, Routes.ACCOUNT, Routes.PROFILE, Routes.TERMS)

    /** The bottom bar is on every screen. Nothing hides it. */
    @Suppress("UNUSED_PARAMETER")
    fun showsBottomBar(route: String?): Boolean = true

    /** Screens with a Back arrow in the top bar (the redesigned screens draw their own back control or none). */
    fun showsBack(route: String?): Boolean = route == Routes.DETAIL || route == Routes.MATCH || route in SECONDARY ||
        route == Routes.SCAN || route == Routes.SUGGESTIONS

    /** Which tab is lit for [route]; null when the screen belongs to no tab (Settings, Account, profile list). */
    fun selectedTab(route: String?): String? = when (route) {
        Routes.MATCHES, Routes.DETAIL, Routes.MATCH, Routes.SCAN, Routes.SUGGESTIONS, Routes.SERVER_MATCH, Routes.BUILDER -> Routes.MATCHES
        Routes.TOURNAMENTS, Routes.CREATE_TOURNAMENT, Routes.JOIN -> Routes.TOURNAMENTS
        Routes.AGENT -> Routes.AGENT
        Routes.TRACKER -> Routes.TRACKER
        Routes.STATS -> Routes.STATS
        else -> null
    }

    enum class Plan {
        /** Already on the tab's own screen: nothing to do. */
        STAY,
        /** Pop everything above the start screen (the Matches tab). */
        POP_TO_START,
        /** Leave a secondary screen for a tab: pop it and open the tab fresh, without restoring a saved stack that could bring it back. */
        OPEN_FRESH,
        /** Normal tab switch that keeps each tab's own scroll position and sub-screens. */
        OPEN_KEEPING_STATE,
    }

    /** What a tap on [tab] does when the current screen is [current]. Every combination leaves the current screen. */
    fun planFor(current: String?, tab: String): Plan = when {
        current == tab -> Plan.STAY
        current == Routes.CREATE_TOURNAMENT || current == Routes.JOIN -> if (tab == Routes.MATCHES) Plan.POP_TO_START else Plan.OPEN_FRESH
        current in SECONDARY -> if (tab == Routes.MATCHES) Plan.POP_TO_START else Plan.OPEN_FRESH
        tab == Routes.MATCHES -> Plan.POP_TO_START
        else -> Plan.OPEN_KEEPING_STATE
    }
}
