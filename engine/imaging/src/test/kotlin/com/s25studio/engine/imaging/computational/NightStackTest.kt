package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import org.junit.Assert.*
import org.junit.Test

class NightStackTest {
    /** Dark textured night scene with a bright "moon" disc at (mx, my); [ox],[oy] shift the whole frame. */
    private fun night(ox: Int = 0, oy: Int = 0, moonLevel: Int = 255, mx: Int = 150, my: Int = 60): ArgbImage {
        val w = 300; val h = 200
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w + ox; val y = i / w + oy
            val dx = x - mx; val dy = y - my
            if (dx * dx + dy * dy < 100) {
                val crater = if ((x / 3 + y / 3) % 2 == 0) moonLevel else (moonLevel * 0.7f).toInt()
                Px.pack(255, crater, crater, crater)
            } else {
                // Irregular blocks (not a repeating pattern, which alignment could match at the wrong offset).
                val hsh = ((x / 8) * 73856093 xor (y / 8) * 19349663) and 0xFFFF
                val v = 20 + (hsh % 40) + (if (y > 140) 30 else 0)
                Px.pack(255, v, v + 5, v + 10)
            }
        })
    }

    @Test fun shiftedFramesDontStreakTheEdges() {
        val st = Stacker(Stacker.Mode.DENOISE, align = true, noiseSigma = 0.03f, maxFrames = 4)
        st.add(night()); st.add(night(ox = 12, oy = 9)); st.add(night(ox = -10, oy = -8)); st.add(night(ox = 6, oy = -12))
        val out = st.result(); val ref = night()
        // Border pixels must come from the reference, not from a repeated edge row of a shifted frame.
        for (x in 0 until 300 step 7) {
            assertEquals("top edge x=$x", Px.luma(ref[x, 0]), Px.luma(out[x, 0]), 0.03f)
            assertEquals("bottom edge x=$x", Px.luma(ref[x, 199]), Px.luma(out[x, 199]), 0.03f)
        }
        for (y in 0 until 200 step 7) assertEquals("left edge y=$y", Px.luma(ref[0, y]), Px.luma(out[0, y]), 0.03f)
    }

    @Test fun aWildlyShakenFrameIsLeftOut() {
        val st = Stacker(Stacker.Mode.DENOISE, align = true, noiseSigma = 0.03f, maxFrames = 3)
        // The third frame shows something else entirely (the phone swung away).
        st.add(night()); st.add(night(ox = 3)); st.add(ArgbImage(300, 200, IntArray(300 * 200) { i -> val v = 120 + (i % 300) / 4; Px.pack(255, v, v, v) }))
        assertEquals(1, st.rejected)
    }

    @Test fun blownMoonGetsItsDetailBack() {
        val merged = night(moonLevel = 255)
        // Short frame: dark scene, moon well exposed with visible craters.
        val short = night(moonLevel = 160).also { img -> for (i in img.pixels.indices) if (Px.luma(img.pixels[i]) < 0.4f) img.pixels[i] = Px.pack(255, 2, 2, 2) }
        assertTrue(HighlightRecovery.worthIt(merged))
        HighlightRecovery.blend(merged, short, 6f)
        // Craters: two neighbouring moon pixels now differ instead of both being 255.
        val a = Px.luma(merged[150, 60]); val b = Px.luma(merged[153, 60])
        assertTrue("moon detail: $a vs $b", kotlin.math.abs(a - b) > 0.1f)
        // The dark scene is untouched.
        assertEquals(night()[20, 180], merged[20, 180])
    }

    @Test fun brightScenesDontTriggerRecovery() {
        assertFalse(HighlightRecovery.worthIt(ArgbImage.filled(200, 200, Px.pack(255, 255, 255, 255))))
        assertFalse(HighlightRecovery.worthIt(ArgbImage.filled(200, 200, Px.pack(255, 40, 40, 40))))
    }

    /** A room with a large bright TV screen (text and thumbnails) blown out in the merged photo. */
    private fun room(screenLevel: (Int, Int) -> Int): ArgbImage {
        val w = 300; val h = 200
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            if (x in 120 until 180 && y in 30 until 50) { val v = screenLevel(x, y); Px.pack(255, v, v, v) }
            else { val v = 70 + ((x / 9 * 31 + y / 9 * 17) % 30); Px.pack(255, v, v - 5, v - 10) }
        })
    }

    @Test fun aNoiseOnlyShortFrameNeverTurnsTheScreenBlack() {
        // S25, preview.29: TV in a dim room, the short frame was 11 stops under (pure noise) and the
        // screen came out black with coloured speckle.
        val merged = room { _, _ -> 255 }
        val rnd = java.util.Random(3)
        val short = room { _, _ -> rnd.nextInt(6) }.also { img -> for (i in img.pixels.indices) if (Px.luma(img.pixels[i]) > 0.1f) img.pixels[i] = Px.pack(255, rnd.nextInt(4), rnd.nextInt(4), rnd.nextInt(4)) }
        assertEquals(HighlightRecovery.Kind.BRIGHT_AREA, HighlightRecovery.kind(merged))
        HighlightRecovery.blend(merged, short, 11f)
        for (y in 32 until 48 step 3) for (x in 122 until 178 step 5) assertTrue("screen pixel $x,$y went dark", Px.luma(merged[x, y]) > 0.9f)
    }

    @Test fun aGoodShortFrameAddsScreenDetailButStaysBright() {
        val merged = room { _, _ -> 255 }
        val short = room { x, _ -> if ((x / 6) % 2 == 0) 120 else 40 } // text stripes, well exposed
        HighlightRecovery.blend(merged, short, 3f)
        val a = Px.luma(merged[150, 40]); val b = Px.luma(merged[156, 40])
        assertTrue("detail shows: $a vs $b", kotlin.math.abs(a - b) > 0.1f)
        for (x in 122 until 178 step 3) assertTrue("never dark: ${Px.luma(merged[x, 40])}", Px.luma(merged[x, 40]) >= HighlightRecovery.FLOOR - 0.02f)
    }

    @Test fun moonIsTinyAndTvIsNot() {
        assertEquals(HighlightRecovery.Kind.MOON_LIKE, HighlightRecovery.kind(night(moonLevel = 255)))
    }
}
