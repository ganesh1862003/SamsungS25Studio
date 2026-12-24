package com.s25studio.engine.imaging

import org.junit.Assert.*
import org.junit.Test

class BrightSpotStatsTest {
    private val w = 160; private val h = 120

    private fun moon(glowLevel: Float): FloatArray {
        val g = FloatArray(w * h) { 0.06f }
        val cx = 100; val cy = 30
        for (y in 0 until h) for (x in 0 until w) {
            val d = kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble())
            if (d <= 3) g[y * w + x] = 1f else if (d <= 12) g[y * w + x] = maxOf(g[y * w + x], glowLevel)
        }
        return g
    }

    @Test fun findsTheMoonAndItsSize() {
        val s = FrameStatistics().analyzeGrid(moon(0.06f), w, h, null)
        assertEquals(100.5f / w, s.brightSpotX, 0.02f)
        assertEquals(30.5f / h, s.brightSpotY, 0.02f)
        assertTrue("box ${s.brightSpotBox}", s.brightSpotBox in 0.001f..0.005f)
        assertTrue("clean sky glow ${s.glow}", s.glow < 0.1f)
    }

    @Test fun smudgedLensShowsAsGlow() {
        val s = FrameStatistics().analyzeGrid(moon(0.5f), w, h, null)
        assertTrue("glow ${s.glow}", s.glow > 0.5f)
    }

    @Test fun lampAtRightEdgeIsGlare() {
        val g = FloatArray(w * h) { 0.3f }
        for (y in 20 until 80) for (x in w - 8 until w) g[y * w + x] = 1f
        val s = FrameStatistics().analyzeGrid(g, w, h, null)
        assertEquals("right", s.glareSide)
        assertTrue("edge ${s.edgeGlare}", s.edgeGlare > 0.3f)
    }

    @Test fun nothingBlownMeansNoSpot() {
        val s = FrameStatistics().analyzeGrid(FloatArray(w * h) { 0.4f }, w, h, null)
        assertEquals(-1f, s.brightSpotX, 0f)
        assertEquals("", s.glareSide)
    }
}
