package com.s25studio.engine.imaging.computational

import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditRenderer
import com.s25studio.engine.imaging.Px
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pre-publish checks for faults a merge can draw into a photo, after a food photo on the S25
 * (preview.41, ISO 2000, 4-frame low-light merge) had a straight seam 100 px from the left edge, with a
 * cooler, noisier strip beside it, and an 11-stop "moon" frame taken for a glint on a steel bowl.
 *
 *  - Seams: frames shifted by a hand (up to 5% of the width, every direction) and with their colour and
 *    brightness drifted (as auto white balance and exposure do between frames) must merge with no step
 *    in colour or brightness where a frame's coverage ends.
 *  - False texture: a smooth, dark, noisy surface (a glossy black mug at high ISO) merged and finished
 *    with every look must not gain more fine detail than the single frame had.
 *  - Glints: a tiny blown spot in a lit scene must not trigger the moon frame.
 */
class MergeArtifactSweepTest {
    private val w = 400; private val h = 300

    /** A lit, smooth floor with fine noise; [seed] varies the noise, [ox]/[oy] shift, [cast] tints. */
    private fun floor(seed: Int, ox: Int = 0, oy: Int = 0, cast: FloatArray = floatArrayOf(1f, 1f, 1f), level: Int = 140, noise: Int = 6) =
        ArgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w + ox; val y = i / w + oy
            // Gentle large-scale shading plus irregular blocks so alignment has something to lock on.
            val blocks = (((x / 16) * 73856093 xor (y / 16) * 19349663) and 0xFF) / 16
            val n = (((i + seed * 7919) * 1103515245 + 12345) ushr 16 and 0xFF) % (2 * noise + 1) - noise
            val v = level + blocks + n
            Px.pack(255, (v * cast[0]).toInt().coerceIn(0, 255), ((v - 12) * cast[1]).toInt().coerceIn(0, 255), ((v - 20) * cast[2]).toInt().coerceIn(0, 255))
        })

    private fun columnMeans(img: ArgbImage, y0: Int, y1: Int): Array<FloatArray> = Array(img.width) { x ->
        var r = 0f; var g = 0f; var b = 0f
        for (y in y0 until y1) { val p = img[x, y]; r += Px.r(p); g += Px.g(p); b += Px.b(p) }
        val n = (y1 - y0).toFloat(); floatArrayOf(r / n, g / n, b / n)
    }

    @Test fun noSeamWhereAShiftedFrameEnds() {
        val problems = mutableListOf<String>()
        val shifts = listOf(20 to 0, -20 to 0, 0 to 15, 0 to -15, 14 to 10, -14 to -10)
        val casts = listOf(floatArrayOf(1f, 1f, 1f), floatArrayOf(1.06f, 1f, 0.92f), floatArrayOf(0.95f, 1f, 1.08f), floatArrayOf(1.08f, 1.08f, 1.08f))
        for ((dx, dy) in shifts) for (cast in casts) {
            val st = Stacker(Stacker.Mode.DENOISE, align = true, noiseSigma = 0.03f, maxFrames = 4)
            st.add(floor(0)); st.add(floor(1, dx, dy, cast)); st.add(floor(2, dx, dy, cast)); st.add(floor(3, dx, dy, cast))
            val out = st.result()
            // Steps between neighbouring columns (and rows) of the merged photo, against the reference's own.
            val ref = floor(0)
            fun maxStep(img: ArgbImage): Float {
                val c = columnMeans(img, 0, h); var m = 0f
                for (x in 1 until w) for (k in 0..2) m = maxOf(m, abs(c[x][k] - c[x - 1][k]))
                for (y in 1 until h) for (k in 0..2) {
                    var a = 0f; var b = 0f
                    for (x in 0 until w) { a += chan(img[x, y], k); b += chan(img[x, y - 1], k) }
                    m = maxOf(m, abs(a - b) / w)
                }
                return m
            }
            val step = maxStep(out); val own = maxStep(ref)
            if (step > own + 1.5f) problems += "shift ($dx,$dy), cast ${cast.joinToString("/")}: a step of %.1f levels (the scene's own is %.1f)".format(step, own)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun chan(p: Int, k: Int) = when (k) { 0 -> Px.r(p).toFloat(); 1 -> Px.g(p).toFloat(); else -> Px.b(p).toFloat() }

    /** Fine detail: mean absolute difference between neighbouring pixels, on luma. */
    private fun fineDetail(img: ArgbImage, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var s = 0.0; var n = 0
        for (y in y0 until y1) for (x in x0 + 1 until x1) { s += abs(Px.luma(img[x, y]) - Px.luma(img[x - 1, y])); n++ }
        return s / n
    }

    @Test fun darkSmoothSurfacesGainNoFalseTexture() {
        val problems = mutableListOf<String>()
        // A dark, smooth surface at high ISO: level 25, heavy noise.
        val frames = (0 until 4).map { floor(10 + it, level = 25, noise = 10) }
        val st = Stacker(Stacker.Mode.DENOISE, align = false, noiseSigma = 0.03f, maxFrames = 4)
        frames.forEach(st::add)
        val merged = st.result()
        val single = fineDetail(frames[0], 50, 50, 350, 250)
        val afterMerge = fineDetail(merged, 50, 50, 350, 250)
        if (afterMerge > single) problems += "merge: fine detail %.4f > single frame %.4f".format(afterMerge, single)
        val renderer = EditRenderer()
        for (look in LookId.entries) {
            val out = renderer.render(EditRenderer.Inputs(merged), EditRecipe(look = look, lookIntensity = 0.7f))
            val d = fineDetail(out, 50, 50, 350, 250)
            // A look may add contrast, but must not make a smooth dark surface busier than the noisy single frame.
            if (d > single * 1.1) problems += "${look.title}: fine detail %.4f on a smooth dark surface (single frame %.4f, merged %.4f)".format(d, single, afterMerge)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun aGlintInALitSceneIsNotTheMoon() {
        val img = floor(0)
        // A few blown pixels, like a highlight on a steel bowl.
        for (y in 100 until 104) for (x in 200 until 206) img[x, y] = Px.pack(255, 255, 255, 255)
        assertNull(HighlightRecovery.kind(img))
    }

    @Test fun theMoonInADarkSkyStillIs() {
        val sky = floor(0, level = 12, noise = 3)
        for (y in 100 until 106) for (x in 200 until 206) sky[x, y] = Px.pack(255, 255, 255, 255)
        assertEquals(HighlightRecovery.Kind.MOON_LIKE, HighlightRecovery.kind(sky))
    }
}
