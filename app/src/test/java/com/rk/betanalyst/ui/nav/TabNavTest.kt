package com.rk.betanalyst.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner request 17 Nov: a tap on any bottom tab leaves Settings (and every other sub-screen) and lights that tab. */
class TabNavTest {
    private val tabs = TabNav.TAB_ROUTES

    @Test fun bottomBarIsOnEveryScreen() {
        val all = listOf(
            Routes.MATCHES, Routes.TOURNAMENTS, Routes.TRACKER, Routes.STATS, Routes.SETTINGS, Routes.ACCOUNT, Routes.PROFILE, Routes.TERMS, Routes.SCAN,
            Routes.SUGGESTIONS, Routes.DETAIL, Routes.MATCH, Routes.SERVER_MATCH, Routes.BUILDER, Routes.CREATE_TOURNAMENT, Routes.JOIN, null,
        )
        all.forEach { assertTrue("$it", TabNav.showsBottomBar(it)) }
    }

    @Test fun everyTabTapOnASecondaryScreenLeavesIt() {
        for (from in listOf(Routes.SETTINGS, Routes.ACCOUNT, Routes.PROFILE, Routes.TERMS, Routes.CREATE_TOURNAMENT, Routes.JOIN)) for (tab in tabs) {
            val plan = TabNav.planFor(from, tab)
            assertTrue("$from -> $tab must not stay", plan != TabNav.Plan.STAY)
            // Never restore a saved stack that could bring the sub-screen back.
            assertTrue("$from -> $tab", plan != TabNav.Plan.OPEN_KEEPING_STATE)
        }
    }

    @Test fun matchesTabPopsToTheStartScreen() {
        assertEquals(TabNav.Plan.POP_TO_START, TabNav.planFor(Routes.SETTINGS, Routes.MATCHES))
        assertEquals(TabNav.Plan.POP_TO_START, TabNav.planFor(Routes.SERVER_MATCH, Routes.MATCHES))
        assertEquals(TabNav.Plan.OPEN_FRESH, TabNav.planFor(Routes.SETTINGS, Routes.STATS))
    }

    @Test fun tappingTheCurrentTabDoesNothingAndPlainTabSwitchKeepsState() {
        for (t in tabs) assertEquals(TabNav.Plan.STAY, TabNav.planFor(t, t))
        assertEquals(TabNav.Plan.OPEN_KEEPING_STATE, TabNav.planFor(Routes.TRACKER, Routes.STATS))
    }

    @Test fun selectedTabForEveryRoute() {
        assertNull(TabNav.selectedTab(Routes.SETTINGS)); assertNull(TabNav.selectedTab(Routes.ACCOUNT)); assertNull(TabNav.selectedTab(Routes.PROFILE))
        assertEquals(Routes.MATCHES, TabNav.selectedTab(Routes.SERVER_MATCH)); assertEquals(Routes.MATCHES, TabNav.selectedTab(Routes.BUILDER))
        assertEquals(Routes.TOURNAMENTS, TabNav.selectedTab(Routes.CREATE_TOURNAMENT)); assertEquals(Routes.TOURNAMENTS, TabNav.selectedTab(Routes.JOIN))
        for (t in tabs) assertEquals(t, TabNav.selectedTab(t))
    }

    @Test fun settingsAndAccountHaveABackArrowToo() {
        assertTrue(TabNav.showsBack(Routes.SETTINGS)); assertTrue(TabNav.showsBack(Routes.ACCOUNT)); assertTrue(TabNav.showsBack(Routes.PROFILE))
    }
}
