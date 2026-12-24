package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import org.junit.Assert.*
import org.junit.Test

/**
 * Fireworks and traffic trails built from frames (the S25 allows 1/4 s per frame). Pros expose
 * about 5 s (PhotoWorkout, 922 fireworks photos) and the light adds up into a bright line.
 */
class TrailsStackTest {
    private val w = 64; private val h = 32

    /** A dark street with a lit window, and a headlight at x = 3 * i in frame i. */
    private fun frame(i: Int, seed: Int): ArgbImage {
        val img = ArgbImage(w, h)
        var r = seed
        for (y in 0 until h) for (x in 0 until w) {
            r = r * 1103515245 + 12345
            val noise = ((r ushr 16) and 7) - 3
            val base = if (x in 40..50 && y in 4..10) 150 else 20
            img.pixels[y * w + x] = Px.pack(255, (base + noise).coerceIn(0, 255), (base + noise).coerceIn(0, 255), (base + noise).coerceIn(0, 255))
        }
        val hx = 3 * i
        for (y in 18..20) for (x in hx until minOf(w, hx + 3)) img.pixels[y * w + x] = Px.pack(255, 255, 250, 230)
        return img
    }

    private fun stack(mode: Stacker.Mode): ArgbImage {
        val st = Stacker(mode, align = false, maxFrames = 20)
        for (i in 0 until 20) st.add(frame(i, i + 1))
        return st.result()
    }

    @Test fun headlightDrawsABrightLineInsteadOfAFaintOne() {
        val avg = stack(Stacker.Mode.LONG_EXPOSURE)
        val trails = stack(Stacker.Mode.TRAILS)
        val mid = 19 * w + 30
        // Averaging keeps about 1/20 of the light: a faint smudge.
        assertTrue("average ${Px.r(avg.pixels[mid])}", Px.r(avg.pixels[mid]) < 60)
        // Adding up keeps the trail bright along its whole length.
        for (x in 3 until 57) assertTrue("trail at x=$x ${Px.r(trails.pixels[19 * w + x])}", Px.r(trails.pixels[19 * w + x]) > 220)
    }

    @Test fun staticSceneStaysCleanAndUnchanged() {
        val trails = stack(Stacker.Mode.TRAILS)
        val avg = stack(Stacker.Mode.LONG_EXPOSURE)
        // The dark street and lit window keep the low-noise average, not the noisy maximum.
        for (p in listOf(5 * w + 5, 7 * w + 45, 28 * w + 60)) assertEquals(Px.r(avg.pixels[p]).toFloat(), Px.r(trails.pixels[p]).toFloat(), 2f)
    }
}
