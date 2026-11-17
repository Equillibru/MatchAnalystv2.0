package com.rk.betanalyst.v2

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BadgeUrlsTest {
    @Test fun acceptsFootballDataCrestsAndFlags() {
        assertEquals("https://crests.football-data.org/57.png", BadgeUrls.accept("https://crests.football-data.org/57.png"))
        assertEquals("https://crests.football-data.org/758.svg", BadgeUrls.accept(" https://crests.football-data.org/758.svg "))
    }

    @Test fun refusesHttpOtherHostsAndTricks() {
        listOf(
            "http://crests.football-data.org/57.png",              // not https
            "https://evil.example/57.png",                          // other host
            "https://crests.football-data.org.evil.example/57.png", // look-alike host
            "https://evil.example/crests.football-data.org/57.png", // host only in the path
            "https://user:pw@crests.football-data.org/57.png",      // login in the address
            "https://crests.football-data.org:8443/57.png",         // other port
            "https://crests.football-data.org/57.html",             // not an image type
            "https://crests.football-data.org/57",                  // no file type
            "file:///sdcard/x.png", "content://x/y.png", "javascript:alert(1)", "", "   ", "not a url",
            "https://crests.football-data.org/" + "a".repeat(400) + ".png", // too long
        ).forEach { assertNull(it, BadgeUrls.accept(it)) }
        assertNull(BadgeUrls.accept(null))
    }

    @Test fun everyRedirectHopIsChecked() {
        assertTrue(BadgeUrls.hostAllowed("https://crests.football-data.org/a.svg".toHttpUrl()))
        assertTrue(!BadgeUrls.hostAllowed("https://other.example/a.svg".toHttpUrl()))
        assertTrue(!BadgeUrls.hostAllowed("http://crests.football-data.org/a.svg".toHttpUrl()))
    }

    @Test fun sizeIsBounded() {
        val u = "https://crests.football-data.org/a.svg".toHttpUrl()
        assertNull(BadgeUrls.refusal(u, 5_000))
        assertNull(BadgeUrls.refusal(u, -1))
        assertNotNull(BadgeUrls.refusal(u, BadgeUrls.MAX_BYTES + 1))
        assertNotNull(BadgeUrls.refusal("https://other.example/a.svg".toHttpUrl(), 10))
    }
}
