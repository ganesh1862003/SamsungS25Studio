package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrGhostTest {
    /** A textured room at [gain] exposure with a red "face" square at [fx]. */
    private fun frame(gain: Float, fx: Int): ArgbImage {
        val w = 240; val h = 160
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val base = 0.18f + 0.06f * ((x / 12 + y / 12) % 2)
            val face = x in fx until fx + 40 && y in 60 until 100
            fun c(v: Float) = (ColorMath.linearToSrgb((v * gain).coerceIn(0f, 1f)) * 255).toInt()
            if (face) Px.pack(255, c(0.5f), c(0.08f), c(0.06f)) else Px.pack(255, c(base), c(base), c(base))
        })
    }

    @Test fun movingThingIsTakenFromOneFrameOnly() {
        val frames = listOf(frame(0.5f, 40), frame(1f, 100), frame(2f, 160))
        val out = HdrFusion.fuse(frames, HdrFusion.Params(align = false))
        fun redness(x: Int) = Px.r(out[x, 80]) - Px.g(out[x, 80])
        assertTrue("face at the reference position: ${redness(120)}", redness(120) > 60)
        assertTrue("no ghost from the dark frame: ${redness(60)}", redness(60) < 25)
        assertTrue("no ghost from the bright frame: ${redness(180)}", redness(180) < 25)
    }

    @Test fun stillScenesAreUnaffected() {
        val frames = listOf(frame(0.5f, 100), frame(1f, 100), frame(2f, 100))
        val masks = HdrFusion.motionMasks(frames.map { Px.resize(it, 120, 80) }, 1, 0.6f)
        assertTrue(masks.all { m -> m.data.all { it < 0.05f } })
    }
}
