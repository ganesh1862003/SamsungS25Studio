package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Frames that are hard to line up: smooth skies, a dark night with one bright spot, sensor noise, and frames
 * at different exposures. A wrong shift draws everything twice, so "not moved" must win unless the edges say otherwise.
 */
class AlignmentSafetyTest {
    private val w = 1600; private val h = 1200

    private fun frame(seed: Int, ox: Int, oy: Int, gain: Float, scene: (Int, Int) -> Float): ArgbImage {
        val rnd = java.util.Random(seed.toLong())
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val v = ((scene(i % w + ox, i / w + oy) * gain) * 255 + rnd.nextGaussian() * 5).toInt().coerceIn(0, 255)
            Px.pack(255, v, v, v)
        })
    }
    private val sunset = { x: Int, y: Int ->
        if (hypot(x - 640f, y - 720f) < 22) 3f else if (y > 840 + 14 * kotlin.math.sin(x / 130f) + 9 * kotlin.math.sin(x / 41f)) 0.12f else 0.75f - 0.4f * hypot(x - 640f, y - 720f) / 1300f }
    private val moon = { x: Int, y: Int -> if (hypot(x - 830f, y - 430f) < 40) 3f else 0.08f }

    @Test fun rightWithinAPixelAtAnyExposure() {
        val wrong = mutableListOf<String>()
        for ((name, scene) in listOf("sunset" to sunset, "moon" to moon)) for ((dx, dy) in listOf(0 to 0, 6 to -4, -25 to 17, 60 to 30)) for (gain in listOf(1f, 0.7f, 0.5f)) {
            val o = Alignment.estimate(frame(1, 0, 0, 1f, scene), frame(2, -dx, -dy, gain, scene))
            if (hypot((o.dx - dx).toFloat(), (o.dy - dy).toFloat()) > 1.5f) wrong += "$name moved ($dx,$dy), exposure x$gain: got (${o.dx},${o.dy})"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun pureNoiseIsNotMovement() {
        val o = Alignment.estimate(frame(1, 0, 0, 1f) { _, _ -> 0.06f }, frame(2, 0, 0, 1f) { _, _ -> 0.06f })
        assertTrue("$o", o == Alignment.Offset(0, 0))
    }
}
