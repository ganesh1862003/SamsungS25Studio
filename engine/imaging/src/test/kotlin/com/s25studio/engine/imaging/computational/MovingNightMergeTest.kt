package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/**
 * Night merges with something in them that changes between the frames. On the S25 (preview.48) a film on a
 * screen in a dark room showed faint outlines of the other frames: door frames across a dark head, and red
 * bands above the screen. Dark parts differ by little in absolute terms, so a limit made for bright parts let
 * them through. Every case here compares the merge with what the first frame alone would show without noise.
 */
class MovingNightMergeTest {
    private val w = 768; private val h = 1024

    /** One frame of [scene] (levels 0..255 per channel at x, y), seen [ox], [oy] pixels off, with sensor noise. */
    private fun frame(seed: Int, ox: Int = 0, oy: Int = 0, noise: Double = 5.0, scene: (Int, Int) -> IntArray): ArgbImage {
        val r = Random(seed.toLong())
        return ArgbImage(w, h, IntArray(w * h) { i ->
            val c = scene(i % w + ox, i / w + oy)
            // Black stays nearly clean in a phone's JPEG; noise grows with the light.
            fun ch(v: Int) = (v + r.nextGaussian() * noise * minOf(1.0, 0.2 + v / 60.0)).toInt().coerceIn(0, 255)
            Px.pack(255, ch(c[0]), ch(c[1]), ch(c[2]))
        })
    }

    private fun hash(a: Int, b: Int, s: Int) = ((a * 73856093) xor (b * 19349663) xor (s * 83492791)).let { (it xor (it ushr 13)) and 0xFF }

    /** A dark room with a lit screen showing picture number [shot]: dim panels, bright blinds, a dark figure. */
    private fun screen(shot: Int): (Int, Int) -> IntArray = { x, y ->
        if (x !in 120 until 500 || y !in 200 until 390) intArrayOf(1, 1, 2)
        else {
            val u = x - 120; val v = y - 200
            val dx = u - (80 + shot * 90 % 230); val dy = v - 120
            if (dx * dx + dy * dy < 55 * 55) intArrayOf(16, 11, 10)
            else when (hash(u / 47, v / 63, shot) % 4) {
                0 -> if ((v / 5) % 2 == 0) intArrayOf(210, 205, 180) else intArrayOf(60, 55, 45)
                1 -> intArrayOf(85, 38, 20)
                2 -> intArrayOf(48, 22, 14)
                else -> intArrayOf(120, 90, 60)
            }
        }
    }

    /** Largest difference (levels) between blocks of [out] and the noise-free first frame, and where. */
    private fun worst(out: ArgbImage, scene: (Int, Int) -> IntArray, b: Int = 12): Pair<Double, String> {
        var m = 0.0; var at = ""
        for (by in 0 until h / b) for (bx in 0 until w / b) {
            val d = DoubleArray(3)
            for (y in by * b until by * b + b) for (x in bx * b until bx * b + b) {
                val c = scene(x, y); val p = out[x, y]
                d[0] += Px.r(p) - c[0].toDouble(); d[1] += Px.g(p) - c[1].toDouble(); d[2] += Px.b(p) - c[2].toDouble()
            }
            val e = d.maxOf { abs(it) } / (b * b)
            if (e > m) { m = e; at = "${bx * b},${by * b}" }
        }
        return m to at
    }

    private val hand = listOf(0 to 0, 6 to -9, -14 to 11, 20 to 24, -25 to -18, 8 to 30)

    private fun merge(frames: List<ArgbImage>) = Stacker(Stacker.Mode.DENOISE, noiseSigma = 0.03f, maxFrames = frames.size).also { st -> frames.forEach(st::add) }

    @Test fun aFilmOnAScreenShowsOnlyTheFirstFramesPicture() {
        val st = merge(hand.mapIndexed { i, (ox, oy) -> frame(i, ox, oy, scene = screen(if (i < 2) 0 else i)) })
        val (d, at) = worst(st.result(), screen(0))
        assertFalse("one still frame among them", st.sceneKeepsChanging)
        assertTrue("another frame's picture shows through: %.1f levels at %s".format(d, at), d < 4.0)
    }

    /** A dim room (texture on the wall) with a figure in dark clothes that walks across it. */
    private fun walker(i: Int, cloth: Int): (Int, Int) -> IntArray = { x, y ->
        if (x in 150 + i * 60 until 270 + i * 60 && y in 300 until 900) intArrayOf(cloth, cloth, cloth + 3)
        else { val v = 34 + hash(x / 24, y / 24, 7) % 22; intArrayOf(v + 6, v, v - 6) }
    }

    @Test fun someoneWalkingThroughADimRoomLeavesNoTrace() {
        val bad = mutableListOf<String>()
        for (cloth in listOf(8, 25, 60, 80)) {
            val st = merge(hand.mapIndexed { i, (ox, oy) -> frame(i, ox, oy, scene = walker(i, cloth)) })
            val (d, at) = worst(st.result(), walker(0, cloth))
            // A wall and clothes that are nearly the same brightness may mix by a few levels, which can't be seen.
            if (d >= 5.0) bad += "clothes at $cloth: %.1f levels at %s".format(d, at)
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    private fun noiseOf(img: ArgbImage, scene: (Int, Int) -> IntArray, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        var s = 0.0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) { val e = Px.g(img[x, y]) - scene(x, y)[1].toDouble(); s += e * e; n++ }
        return kotlin.math.sqrt(s / n)
    }

    @Test fun aStillDimRoomStillLosesItsNoise() {
        val scene: (Int, Int) -> IntArray = { x, y -> walker(0, 60)(x, y) }
        for (noise in listOf(4.0, 8.0, 14.0)) {
            val frames = hand.mapIndexed { i, (ox, oy) -> frame(i, ox, oy, noise, scene) }
            val one = noiseOf(frames[0], scene, 80, 80, 680, 940)
            val all = noiseOf(merge(frames).result(), scene, 80, 80, 680, 940)
            assertTrue("noise %.1f fell only to %.1f with 6 frames".format(one, all), all < one * 0.62)
        }
    }

    @Test fun aFilmStopsTheMergeEarlyAndAStillRoomDoesNot() {
        val film = merge((0 until 3).map { frame(it, hand[it].first, hand[it].second, scene = screen(it * 2)) })
        assertTrue("changed: ${film.changed}", film.sceneKeepsChanging)
        val still = merge((0 until 3).map { frame(it, hand[it].first, hand[it].second, scene = screen(0)) })
        assertFalse("changed: ${still.changed}", still.sceneKeepsChanging)
        assertFalse(merge((0 until 3).map { frame(it, hand[it].first, hand[it].second, scene = walker(it, 8)) }).sceneKeepsChanging)
    }

    @Test fun whiteSpotsAllOverAScreenAreNotTheMoon() {
        val tv = frame(1, scene = { x, y ->
            val spot = listOf(180 to 230, 300 to 260, 420 to 330, 460 to 220).any { (a, b) -> abs(x - a) < 6 && abs(y - b) < 6 }
            if (spot) intArrayOf(255, 255, 255) else if (x in 120 until 500 && y in 200 until 390) intArrayOf(90, 60, 40) else intArrayOf(1, 1, 2)
        }).also { img -> for (i in img.pixels.indices) if (Px.g(img.pixels[i]) > 200) img.pixels[i] = Px.pack(255, 255, 255, 255) }
        assertEquals(HighlightRecovery.Kind.BRIGHT_AREA, HighlightRecovery.kind(tv))
    }

    /** HDR merges of the same scenes: darker frames that show something else than the normal one. */
    @Test fun hdrFramesOfAMovingSceneLeaveNoTrace() {
        val bad = mutableListOf<String>()
        fun darker(seed: Int, ev: Double, scene: (Int, Int) -> IntArray) = frame(seed) { x, y ->
            val c = scene(x, y)
            IntArray(3) { k -> (255 * Math.pow(Math.pow(c[k] / 255.0, 2.2) * Math.pow(2.0, ev), 1 / 2.2)).toInt() }
        }
        fun check(name: String, at: (Int) -> ((Int, Int) -> IntArray)) {
            fun fuse(moving: Boolean) = HdrFusion.fuse(listOf(darker(11, -2.0, at(if (moving) 2 else 0)), frame(12, scene = at(0)), darker(13, -1.0, at(if (moving) 3 else 0))), normal = 1)
            val still = fuse(false); val moved = fuse(true)
            // The merge changes the tones by itself, so a moving scene is compared with the same scene standing still. Of a
            // film nothing but the normal frame can be used, so it is compared with that.
            val (d, where) = if (name == "film") worst(moved, at(0)) else worst(moved, { x, y -> still[x, y].let { intArrayOf(Px.r(it), Px.g(it), Px.b(it)) } })
            if (d >= 5.0) bad += "$name: %.1f levels at %s".format(d, where)
        }
        check("film") { screen(it) }
        check("walker 8") { walker(it, 8) }
        check("walker 80") { walker(it, 80) }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
