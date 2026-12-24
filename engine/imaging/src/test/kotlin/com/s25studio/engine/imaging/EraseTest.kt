package com.s25studio.engine.imaging

import org.junit.Assert.*
import org.junit.Test

class EraseTest {
    @Test fun wireOverPlainSkyIsRemoved() {
        val sky = Px.pack(255, 120, 170, 230)
        val img = ArgbImage.filled(200, 120, sky)
        // A dark horizontal "wire" 3 px thick across the middle.
        for (y in 59..61) for (x in 0 until 200) img[x, y] = Px.pack(255, 20, 20, 20)
        Erase.apply(img, listOf(EraseStroke(listOf(0f, 0.5f, 1f, 0.5f), radius = 0.03f)))
        for (x in 0 until 200 step 10) {
            val p = img[x, 60]
            assertTrue("x=$x left ${Px.r(p)},${Px.g(p)},${Px.b(p)}", kotlin.math.abs(Px.b(p) - 230) < 12 && kotlin.math.abs(Px.r(p) - 120) < 12)
        }
        // Far from the stroke nothing changes.
        assertEquals(sky, img[100, 5])
    }

    @Test fun fillFollowsAGradient() {
        val img = ArgbImage(100, 100, IntArray(100 * 100) { i -> val x = i % 100; Px.pack(255, x * 2, x * 2, x * 2) })
        Erase.apply(img, listOf(EraseStroke(listOf(0.5f, 0.5f), radius = 0.05f)))
        val left = Px.r(img[46, 50]); val right = Px.r(img[54, 50])
        assertTrue("left $left < right $right", left < right)
    }
}
