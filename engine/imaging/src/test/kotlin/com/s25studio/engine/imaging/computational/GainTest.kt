package com.s25studio.engine.imaging.computational

import org.junit.Assert.*
import org.junit.Test

class GainTest {
    @Test fun oneStopBrightensMidtonesAndKeepsWhite() {
        val t = Gain.lut(1.0)
        assertEquals(0, t[0])
        assertEquals(255, t[255])
        // sRGB 64 is ~5% linear; one stop is ~10% linear, sRGB ~89.
        assertTrue("t[64]=${t[64]}", t[64] in 80..95)
        for (i in 1 until 256) assertTrue("monotonic at $i", t[i] >= t[i - 1])
    }

    @Test fun zeroGainLeavesImageAlone() {
        val img = com.s25studio.engine.imaging.ArgbImage(2, 1, intArrayOf(0xFF102030.toInt(), 0xFFF0E0D0.toInt()))
        Gain.apply(img, 0.0)
        assertArrayEquals(intArrayOf(0xFF102030.toInt(), 0xFFF0E0D0.toInt()), img.pixels)
    }

    private fun assertEquals(expected: Int, actual: Int, tol: Int) = assertTrue("expected $expected±$tol, got $actual", kotlin.math.abs(expected - actual) <= tol)
}
