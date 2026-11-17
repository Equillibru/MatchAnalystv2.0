package com.rk.betanalyst.data

import com.rk.betanalyst.v2.SessionCodec
import com.rk.betanalyst.v2.SessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FailClosedKvTest {
    private class Fake(var failWrites: Boolean = false) : KeyValue {
        val data = HashMap<String, String>()
        var cleared = false
        override fun get(key: String) = data[key]
        override fun put(values: Map<String, String?>) {
            if (failWrites) throw IllegalStateException("keystore")
            values.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
        }
        override fun clear() { data.clear(); cleared = true }
    }

    private val s = SessionStore.Session("a", "r", "u", "e@x")

    @Test fun usesTheEncryptedBackendWhenItWorks() {
        val b = Fake(); val kv = FailClosedKv(b, HashMap())
        SessionCodec.write(kv, s)
        assertEquals(s, SessionCodec.read(kv))
        assertEquals("a", b.data["access"]); assertFalse(kv.degraded)
    }

    @Test fun noBackendMeansMemoryOnlyAndSaysSo() {
        val mem = HashMap<String, String>()
        val kv = FailClosedKv(null, mem)
        assertTrue(kv.degraded)
        SessionCodec.write(kv, s)
        assertEquals(s, SessionCodec.read(kv))           // works for this run
        assertEquals(s, SessionCodec.read(FailClosedKv(null, mem))) // and across screens in the same process
    }

    @Test fun aFailingWriteMovesToMemoryAndNeverReachesAnyOtherStore() {
        val b = Fake(failWrites = true); val kv = FailClosedKv(b, HashMap())
        SessionCodec.write(kv, s)
        assertTrue(kv.degraded)
        assertTrue(b.data.isEmpty())
        assertEquals(s, SessionCodec.read(kv))
    }

    @Test fun clearForgetsEverything() {
        val b = Fake(); val kv = FailClosedKv(b, HashMap())
        SessionCodec.write(kv, s); kv.clear()
        assertNull(SessionCodec.read(kv)); assertTrue(b.cleared)
        val mem = HashMap<String, String>(); val m = FailClosedKv(null, mem)
        SessionCodec.write(m, s); m.clear()
        assertNull(SessionCodec.read(m)); assertTrue(mem.isEmpty())
    }

    @Test fun aThrowingReadReadsAsNotSignedIn() {
        val kv = FailClosedKv(object : KeyValue {
            override fun get(key: String): String? = throw IllegalStateException("x")
            override fun put(values: Map<String, String?>) {}
            override fun clear() {}
        }, HashMap())
        assertNull(SessionCodec.read(kv))
    }
}
