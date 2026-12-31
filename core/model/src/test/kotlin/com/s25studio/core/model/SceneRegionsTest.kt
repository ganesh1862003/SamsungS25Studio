package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SceneRegionsTest {
    @Test fun sharesAndTheSkyAroundAPoint() {
        for (n in listOf(16, 100, 256)) {
            // Sky on the left half, water lower right, people upper right.
            val r = SceneRegions.of(ByteArray(n * n) { val x = it % n; val y = it / n; if (x < n / 2) 1 else if (y >= n / 2) 2 else 3 }, n, 7L)
            assertEquals(0.5f, r.sky, 0.001f); assertEquals(0.25f, r.water, 0.001f); assertEquals(0.25f, r.person, 0.001f); assertEquals(7L, r.timestampMs)
            assertEquals(1f, r.skyNear(0.2f, 0.9f)!!, 0.001f); assertEquals(0f, r.skyNear(0.8f, 0.1f)!!, 0.001f)
            assertEquals(0.5f, r.skyNear(0.5f, 0.5f)!!, 0.2f)
            assertEquals("a corner", 1f, r.skyNear(0f, 0f)!!, 0.001f); assertEquals("a corner", 0f, r.skyNear(1f, 1f)!!, 0.001f)
        }
        assertNull("not measured", SceneRegions(0.5f, 0f, 0f).skyNear(0.5f, 0.5f))
    }
}
