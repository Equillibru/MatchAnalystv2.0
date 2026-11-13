package org.junit

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Test

class AssertionFailed(msg: String) : AssertionError(msg)

object Assert {
    private fun f(m: String?, d: String): Nothing = throw AssertionFailed((if (m != null) "$m: " else "") + d)
    @JvmStatic fun assertEquals(e: Any?, a: Any?) { if (e != a) f(null, "expected <$e> but was <$a>") }
    @JvmStatic fun assertEquals(m: String?, e: Any?, a: Any?) { if (e != a) f(m, "expected <$e> but was <$a>") }
    @JvmStatic fun assertEquals(e: Long, a: Long) { if (e != a) f(null, "expected <$e> but was <$a>") }
    @JvmStatic fun assertEquals(m: String?, e: Long, a: Long) { if (e != a) f(m, "expected <$e> but was <$a>") }
    @JvmStatic fun assertEquals(e: Double, a: Double, d: Double) { if (!(Math.abs(e - a) <= d) && e.compareTo(a) != 0) f(null, "expected <$e> but was <$a> (delta $d)") }
    @JvmStatic fun assertEquals(m: String?, e: Double, a: Double, d: Double) { if (!(Math.abs(e - a) <= d) && e.compareTo(a) != 0) f(m, "expected <$e> but was <$a> (delta $d)") }
    @JvmStatic fun assertEquals(e: Float, a: Float, d: Float) { if (!(Math.abs(e - a) <= d)) f(null, "expected <$e> but was <$a>") }
    @JvmStatic fun assertTrue(c: Boolean) { if (!c) f(null, "expected true") }
    @JvmStatic fun assertTrue(m: String?, c: Boolean) { if (!c) f(m, "expected true") }
    @JvmStatic fun assertFalse(c: Boolean) { if (c) f(null, "expected false") }
    @JvmStatic fun assertFalse(m: String?, c: Boolean) { if (c) f(m, "expected false") }
    @JvmStatic fun assertNotNull(o: Any?) { if (o == null) f(null, "expected non-null") }
    @JvmStatic fun assertNotNull(m: String?, o: Any?) { if (o == null) f(m, "expected non-null") }
    @JvmStatic fun assertNull(o: Any?) { if (o != null) f(null, "expected null but was <$o>") }
    @JvmStatic fun assertNull(m: String?, o: Any?) { if (o != null) f(m, "expected null but was <$o>") }
    @JvmStatic fun fail(m: String?): Nothing = f(m, "fail")
}
