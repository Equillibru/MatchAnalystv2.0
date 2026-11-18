package com.rk.betanalyst.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMathTest {
    @Test fun centreSquareOfLandscapePortraitAndSquare() {
        assertEquals(PhotoMath.Square(500, 0, 1000), PhotoMath.centreSquare(2000, 1000))
        assertEquals(PhotoMath.Square(0, 750, 1000), PhotoMath.centreSquare(1000, 2500))
        assertEquals(PhotoMath.Square(0, 0, 640), PhotoMath.centreSquare(640, 640))
        // Odd differences round down: the square stays inside the image.
        val s = PhotoMath.centreSquare(1001, 600)!!
        assertEquals(200, s.x); assertEquals(600, s.side); assertTrue(s.x + s.side <= 1001)
    }

    @Test fun badSizesGiveNoSquare() {
        assertNull(PhotoMath.centreSquare(0, 100)); assertNull(PhotoMath.centreSquare(100, 0)); assertNull(PhotoMath.centreSquare(-5, 50))
    }

    @Test fun outputIs256AndDecodingStaysAtLeastTwiceThat() {
        assertEquals(256, PhotoMath.OUT_SIZE); assertEquals(512, PhotoMath.DECODE_MIN_SIDE)
        // A 12 MP photo (4000 x 3000): shorter side 3000 -> sample 4 leaves 750 >= 512; 8 would leave 375.
        assertEquals(4, PhotoMath.sampleSize(4000, 3000))
        assertEquals(1, PhotoMath.sampleSize(800, 600)) // 600 / 2 = 300 < 512
        assertEquals(1, PhotoMath.sampleSize(1023, 1023)) // 511 < 512
        assertEquals(2, PhotoMath.sampleSize(1024, 2000))
        assertEquals(1, PhotoMath.sampleSize(0, 0))
        // Whatever the size, the decoded shorter side never falls below the minimum unless the source was smaller.
        for (w in listOf(600, 1024, 1500, 3000, 4032, 8000)) for (h in listOf(600, 1024, 3024, 6000)) {
            val s = PhotoMath.sampleSize(w, h)
            assertTrue("$w x $h", s == 1 || minOf(w, h) / s >= PhotoMath.DECODE_MIN_SIDE)
            assertTrue("power of two", s and (s - 1) == 0)
        }
    }

    @Test fun scaleFactorFromTheSquareToTheOutput() {
        val s = PhotoMath.centreSquare(1500, 1000)!!
        assertEquals(0.256f, PhotoMath.OUT_SIZE / s.side.toFloat(), 0.0001f)
    }

    @Test fun exifOrientationRotation() {
        assertEquals(0, PhotoMath.rotationFor(1)); assertEquals(180, PhotoMath.rotationFor(3)); assertEquals(90, PhotoMath.rotationFor(6))
        assertEquals(270, PhotoMath.rotationFor(8)); assertEquals(0, PhotoMath.rotationFor(0)); assertEquals(0, PhotoMath.rotationFor(99))
    }

    @Test fun aPhotoBelongsToTheAccountThatSavedIt() {
        assertTrue(PhotoMath.ownerMatches("u1", "u1"))
        assertFalse(PhotoMath.ownerMatches("u1", "u2"))
        assertFalse(PhotoMath.ownerMatches("u1", null)) // signed out: not shown, and removed
        assertFalse(PhotoMath.ownerMatches(null, "u1")); assertFalse(PhotoMath.ownerMatches("", ""))
    }

    @Test fun photoWordingSaysItStaysOnThePhone() {
        assertTrue(PhotoText.PRIVACY.startsWith("Only you see this photo, on this phone."))
        assertTrue(PhotoText.PRIVACY.contains("not uploaded")); assertTrue(PhotoText.PRIVACY.contains("preset"))
        assertEquals("Use a photo from this phone", PhotoText.BUTTON); assertEquals("Remove photo", PhotoText.REMOVE)
        val banned = listOf("sure thing", "guaranteed", "easy money", "hurry", "boost", "bonus", "jackpot", "lucky", "chase", "value", "edge", "cash")
        for (t in PhotoText.all) banned.forEach { w -> assertFalse("'$w' in: $t", t.lowercase().contains(w)) }
    }
}
