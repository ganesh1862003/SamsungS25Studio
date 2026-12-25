package com.s25studio.engine.imaging

import com.s25studio.engine.imaging.computational.FaceLift
import org.junit.Assert.*
import org.junit.Test

class FaceLiftTest {
    private fun img(face: Int, window: Int) = ArgbImage(100, 100).also { im ->
        for (y in 0 until 100) for (x in 0 until 100) {
            val v = if (x < 30) window else if (x in 40..60 && y in 30..50) face else 60
            im.pixels[y * 100 + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
    private val face = listOf(FaceLift.Box(0.4f, 0.3f, 0.6f, 0.5f))

    @Test fun darkFaceAfterMergeIsBroughtBackAndTheWindowStaysRecovered() {
        val normal = img(face = 150, window = 255)
        val fused = img(face = 105, window = 225)
        val g = FaceLift.apply(fused, normal, face)
        assertTrue(g < 1.0)
        val after = FaceLift.faceLuma(fused, face)!!
        assertEquals(150 / 255.0, after, 0.02)
        val win = fused.pixels[50 * 100 + 10] and 255
        assertTrue("window $win", win in 226..245) // lifted a little, still not white
    }

    @Test fun noFacesOrAlreadyBrightLeavesTheMergeAlone() {
        val fused = img(105, 225); val before = fused.pixels.copyOf()
        assertEquals(1.0, FaceLift.apply(fused, img(150, 255), emptyList()), 0.0)
        assertEquals(1.0, FaceLift.apply(fused, img(100, 255), face), 0.0)
        assertArrayEquals(before, fused.pixels)
    }

    @Test fun liftIsCappedAtOneStop() {
        val fused = img(40, 225)
        FaceLift.apply(fused, img(200, 255), face)
        assertTrue(FaceLift.faceLuma(fused, face)!! <= 80 / 255.0 + 0.02)
    }
}
