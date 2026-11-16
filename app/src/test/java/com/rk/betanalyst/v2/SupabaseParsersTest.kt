package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SupabaseParsersTest {
    @Test fun sessionParses() {
        val s = SupabaseParsers.parseSession("""{"access_token":"a","refresh_token":"r","expires_in":3600,"user":{"id":"u1","email":"x@y.z"}}""")
        assertEquals("a", s.accessToken); assertEquals("u1", s.userId); assertEquals("x@y.z", s.email)
    }

    @Test fun profileParsesAndEmptyIsNull() {
        assertEquals("Player AB123", SupabaseParsers.parseProfile("""[{"display_name":"Player AB123","avatar_id":1}]""")?.displayName)
        assertNull(SupabaseParsers.parseProfile("[]"))
    }

    @Test fun fixturesJoinForecasts() {
        val fx = """[{"id":5,"kickoff_at":"2026-11-20T19:45:00+00:00","status":"scheduled","competition":{"name":"Premier League"},"home":{"name":"A"},"away":{"name":"B"}},
                     {"id":6,"kickoff_at":"2026-11-21T19:45:00+00:00","competition":{"name":"X"},"home":{"name":"C"},"away":{"name":"D"}}]"""
        val fc = """[{"fixture_id":5,"basis":"blend","market_probabilities":{"match_result":{"1":0.5,"X":0.25,"2":0.25},"total_goals":{"2.5":{"over":0.55,"under":0.45}},"btts":{"yes":0.6,"no":0.4}}}]"""
        val out = SupabaseParsers.parseFixtures(fx, fc)
        assertEquals(listOf(5L, 6L), SupabaseParsers.fixtureIds(fx))
        assertNotNull(out[0].forecast); assertEquals(0.5, out[0].forecast!!.home!!, 1e-9)
        assertEquals(0.55, out[0].forecast!!.over25!!, 1e-9); assertEquals(0.6, out[0].forecast!!.bttsYes!!, 1e-9)
        assertNull(out[1].forecast)
    }

    @Test fun nonceIsHexSha256() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", GoogleSignIn.sha256Hex("abc"))
    }
}
