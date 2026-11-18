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

    @Test fun acceptsApiFootballLogosFromTheOneMediaHost() {
        assertEquals("https://media.api-sports.io/football/teams/50.png", BadgeUrls.accept("https://media.api-sports.io/football/teams/50.png"))
        assertEquals(setOf("crests.football-data.org", "media.api-sports.io"), BadgeUrls.ALLOWED_HOSTS)
        assertTrue(BadgeUrls.hostAllowed("https://media.api-sports.io/football/teams/50.png".toHttpUrl()))
        assertNull(BadgeUrls.refusal("https://media.api-sports.io/football/teams/50.png".toHttpUrl(), 5_000))
        assertNotNull(BadgeUrls.refusal("https://media.api-sports.io/football/teams/50.png".toHttpUrl(), BadgeUrls.MAX_BYTES + 1))
    }

    @Test fun apiSportsLookAlikesAndOtherRulesStayRefused() {
        listOf(
            "https://media.api-sports.io.evil.com/football/teams/50.png", // look-alike host
            "https://api-sports.io/football/teams/50.png",                // parent domain, not listed
            "https://cdn.api-sports.io/football/teams/50.png",            // sibling subdomain, not listed
            "https://v3.football.api-sports.io/football/teams/50.png",    // api host, not the media host
            "https://evilmedia.api-sports.io/football/teams/50.png",
            "http://media.api-sports.io/football/teams/50.png",           // not https
            "https://user:pass@media.api-sports.io/football/teams/50.png",// login in the address
            "https://media.api-sports.io:8443/football/teams/50.png",     // other port
            "https://media.api-sports.io:443@evil.example/football/teams/50.png",
            "https://media.api-sports.io/football/teams/50.gif",          // type not allowed
            "https://media.api-sports.io/football/teams/50",              // no file type
            "https://media.api-sports.io/" + "a".repeat(400) + ".png",    // too long
            "https://evil.example/media.api-sports.io/football/teams/50.png",
        ).forEach { assertNull(it, BadgeUrls.accept(it)) }
        listOf(
            "https://api-sports.io/a.png", "https://cdn.api-sports.io/a.png", "http://media.api-sports.io/a.png",
            "https://media.api-sports.io:8443/a.png", "https://u:p@media.api-sports.io/a.png",
        ).forEach { assertTrue(it, !BadgeUrls.hostAllowed(it.toHttpUrl())) }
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
