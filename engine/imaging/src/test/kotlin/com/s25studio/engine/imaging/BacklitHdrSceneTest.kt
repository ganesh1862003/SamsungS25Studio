package com.s25studio.engine.imaging

import com.s25studio.engine.imaging.computational.FaceLift
import com.s25studio.engine.imaging.computational.HdrFusion
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * A simulated room with a person in front of a bright window, rendered the way the camera would
 * capture Auto HDR's three frames (normal, -1 EV, -2 EV; same ISO, shorter shutters): sRGB, 8-bit,
 * clipped at white. Checks the merge recovers the window, keeps the face as bright as the normal
 * frame, and doesn't paint a ghost where something moved between frames.
 */
class BacklitHdrSceneTest {
    private val w = 160; private val h = 120
    /** Scene radiance (linear, mid-grey 0.18 = a well-exposed face). The window is 4 stops brighter than the face. */
    private fun radiance(x: Int, y: Int, carX: Int): Float = when {
        x < 60 && y < 70 -> if (x in carX..carX + 12 && y in 40..55) 0.4f else 2.9f + 0.6f * ((x / 6 + y / 6) % 2) // window, with a car passing
        x in 75..105 && y in 30..60 -> 0.18f // face
        else -> 0.06f // room
    }
    private fun srgb(l: Float) = (if (l <= 0.0031308f) 12.92f * l else 1.055f * l.pow(1 / 2.4f) - 0.055f).coerceIn(0f, 1f)
    private fun frame(ev: Float, carX: Int) = ArgbImage(w, h).also { im ->
        val k = 2f.pow(ev)
        for (y in 0 until h) for (x in 0 until w) {
            val v = (srgb(radiance(x, y, carX) * k) * 255 + 0.5f).toInt()
            im.pixels[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
    private fun mean(im: ArgbImage, x0: Int, x1: Int, y0: Int, y1: Int): Double {
        var s = 0.0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { s += im.pixels[y * w + x] and 255; n++ }
        return s / n
    }
    private val face = listOf(FaceLift.Box(75f / 160, 30f / 120, 105f / 160, 60f / 120))

    @Test fun windowRecoveredAndFaceKeptBright() {
        val frames = listOf(frame(-2f, 20), frame(-1f, 20), frame(0f, 20))
        val normal = frames[2]
        val fused = HdrFusion.fuse(frames, HdrFusion.Params(align = false))
        FaceLift.apply(fused, normal, face)
        val faceNormal = mean(normal, 78, 102, 33, 57); val faceOut = mean(fused, 78, 102, 33, 57)
        // The window's checker pattern: lost (flat white) in the normal frame, visible after the merge.
        val a = mean(fused, 0, 6, 0, 6); val b = mean(fused, 6, 12, 0, 6)
        assertTrue("normal frame window should be white", mean(normal, 0, 12, 0, 6) > 250)
        assertTrue("window detail after merge: $a vs $b", kotlin.math.abs(a - b) > 6 && maxOf(a, b) < 252)
        assertTrue("face $faceOut vs normal $faceNormal", faceOut >= faceNormal - 4)
    }

    @Test fun somethingMovingInTheWindowLeavesNoGhost() {
        // A car crosses the window between frames: it must appear once, not as three faint copies.
        val frames = listOf(frame(-2f, 4), frame(-1f, 20), frame(0f, 36))
        val fused = HdrFusion.fuse(frames, HdrFusion.Params(align = false))
        val ghostAt4 = mean(fused, 6, 14, 44, 52); val ghostAt36 = mean(fused, 38, 46, 44, 52); val bg = mean(fused, 0, 3, 0, 30)
        // The reference (middle) frame's car is at x=20; elsewhere the window should look like window.
        assertTrue("ghost at x=4: $ghostAt4 vs window $bg", ghostAt4 > bg * 0.75)
        assertTrue("ghost at x=36: $ghostAt36 vs window $bg", ghostAt36 > bg * 0.75)
    }
}
