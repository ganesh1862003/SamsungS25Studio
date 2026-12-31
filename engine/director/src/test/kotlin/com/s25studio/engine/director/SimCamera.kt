package com.s25studio.engine.director

import com.s25studio.core.model.LensInfo
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import java.util.Random
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A simulated S25 for tests: a scene in absolute light goes in, the 8-bit frames the phone would
 * hand the app come out (exposure, clipping, sensor noise, lens glare, hand shake), so a whole
 * capture plan can be judged on its final picture without the phone.
 *
 * Scene values are linear light per channel, in units where 1.0 is a mid-grey surface that EV100 = 0
 * exposes correctly. So a surface that needs EV 14 has the value 2^14.
 */
class SimScene(val w: Int, val h: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray) {
    companion object {
        fun of(w: Int, h: Int, at: (Float, Float, FloatArray) -> Unit): SimScene {
            val r = FloatArray(w * h); val g = FloatArray(w * h); val b = FloatArray(w * h); val o = FloatArray(3)
            for (y in 0 until h) for (x in 0 until w) { at((x + 0.5f) / w, (y + 0.5f) / h, o); val i = y * w + x; r[i] = o[0]; g[i] = o[1]; b[i] = o[2] }
            return SimScene(w, h, r, g, b)
        }
        fun ev(e: Double): Float = 2.0.pow(e).toFloat()
    }

    /** Light spread by the lens and cover glass: a small share of every bright point, falling off with distance. */
    fun withGlare(share: Float = 0.004f): SimScene {
        val out = SimScene(w, h, r.copyOf(), g.copyOf(), b.copyOf())
        for ((src, dst) in listOf(r to out.r, g to out.g, b to out.b)) for ((sigma, k) in listOf(0.006f to 0.7f, 0.03f to 0.25f, 0.12f to 0.05f)) {
            val p = com.s25studio.engine.imaging.Blur.gaussianApprox(com.s25studio.engine.imaging.FloatPlane(w, h, src.copyOf()), maxOf(1f, sigma * w))
            for (i in dst.indices) dst[i] += p.data[i] * share * k
        }
        return out
    }
}

class SimCamera(private val lens: LensInfo, seed: Long = 7) {
    private val rnd = Random(seed)
    val aperture: Double get() = (lens.apertures.firstOrNull() ?: 1.8f).toDouble()

    fun evOf(iso: Int, tNs: Long): Double = log2(aperture * aperture / (tNs / 1e9) * 100.0 / iso)

    /** One JPEG-like frame; [dx], [dy] is the hand's movement in pixels. */
    fun shoot(s: SimScene, iso: Int, tNs: Long, dx: Int = 0, dy: Int = 0): ArgbImage {
        val k = 0.18f / 2.0.pow(evOf(iso, tNs)).toFloat()
        // Electrons at white: a small sensor's full well at ISO 50, less at higher ISO. The phone's own
        // noise reduction takes out about two thirds of the noise before the JPEG.
        val well = 9000f * 50f / iso
        val out = ArgbImage(s.w, s.h)
        for (y in 0 until s.h) for (x in 0 until s.w) {
            val i = (y + dy).coerceIn(0, s.h - 1) * s.w + (x + dx).coerceIn(0, s.w - 1)
            fun ch(v: Float): Float {
                val e = (v * k).coerceAtMost(1.2f)
                val n = sqrt(e * well + 6f) / well * 0.35f
                return srgb((e + n * rnd.nextGaussian().toFloat()).coerceIn(0f, 1f))
            }
            out.pixels[y * s.w + x] = Px.packF(255, ch(s.r[i]), ch(s.g[i]), ch(s.b[i]))
        }
        return out
    }

    /**
     * The phone's auto exposure: the average brightness of the view brought to a middle tone, slowest
     * shutter 1/33 s until ISO 3200 runs out. Returns ISO and shutter.
     */
    fun auto(s: SimScene, target: Float = 0.42f, evBias: Double = 0.0): Pair<Int, Long> {
        var lo = -6.0; var hi = 22.0
        repeat(24) {
            val m = (lo + hi) / 2; val k = 0.18f / 2.0.pow(m).toFloat()
            var sum = 0.0; var n = 0; var i = 0
            while (i < s.r.size) { sum += 0.2126 * srgb((s.r[i] * k).coerceAtMost(1f)) + 0.7152 * srgb((s.g[i] * k).coerceAtMost(1f)) + 0.0722 * srgb((s.b[i] * k).coerceAtMost(1f)); n++; i += 13 }
            if (sum / n > target) lo = m else hi = m
        }
        val light = aperture * aperture * 100.0 / 2.0.pow(lo + -evBias) // ISO-seconds
        val isoLow = lens.isoRange!!.lower.toDouble()
        var t = light / isoLow
        if (t > 1.0 / 100) t = 1.0 / 100
        if (light / t > 400) t = (light / 400).coerceAtMost(1.0 / 33)
        val iso = (light / t).coerceIn(isoLow, 3200.0)
        t = t.coerceAtLeast(lens.exposureTimeRangeNs!!.lower / 1e9)
        return iso.toInt() to (t * 1e9).toLong()
    }

    companion object {
        fun srgb(l: Float): Float = if (l <= 0.0031308f) 12.92f * l else 1.055f * l.pow(1 / 2.4f) - 0.055f
    }
}

/** Scenes for the photos the user takes most. */
object SimScenes {
    /**
     * A street food stall at night (S25, 28 Dec): food under plastic in dim light, a dark sky, and lit shops on both sides that are
     * [shopEv] bright, with shelves of goods in them.
     */
    fun nightStall(shopEv: Double, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val shop = y in 0.33f..0.6f && (x < 0.16f || x > 0.84f); val pile = hypot((x - 0.48f) / 0.4f, (y - 0.5f) / 0.36f) < 1f && y < 0.58f
        val l = when {
            shop -> SimScene.ev(shopEv) * (if ((y * 40).toInt() % 3 == 0) 0.45f else 0.75f + 0.5f * noise(x * 60f, y * 45f, 9))
            pile -> SimScene.ev(4.2) * (0.35f + 1.1f * fbm(x * 22f, y * 28f, 3))
            y > 0.58f -> SimScene.ev(4.0) * (0.6f + 0.6f * fbm(x * 40f, y * 50f, 4))
            y < 0.3f && x < 0.2f -> SimScene.ev(0.5)
            else -> SimScene.ev(2.6) * (0.5f + fbm(x * 9f, y * 14f, 5))
        }
        o[0] = l * (if (pile) 1.4f else 1f); o[1] = l; o[2] = l * (if (pile) 0.5f else 0.95f)
    }.withGlare()

    /** Snacks in a steel plate and a black mug on a grey tiled floor in a nearly dark room (S25, 29 Dec): [ev] is the light on the floor. */
    fun darkPlate(ev: Double, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = hypot((x - 0.4f) / 0.25f, (y - 0.5f) / 0.16f); val mug = hypot((x - 0.8f) / 0.12f, (y - 0.45f) / 0.1f) < 1f
        val l = SimScene.ev(ev) * (0.75f + 0.5f * (1 - y))
        when {
            d < 0.88f -> { val s = l * (0.25f + 1.1f * fbm(x * 40f, y * 50f, 3)); o[0] = s * 1.3f; o[1] = s * 0.7f; o[2] = s * 0.25f }
            d < 1f -> { o[0] = l * 0.5f; o[1] = l * 0.5f; o[2] = l * 0.5f }
            mug -> { val s = l * 0.05f * (0.6f + fbm(x * 30f, y * 30f, 5)); o[0] = s; o[1] = s; o[2] = s }
            else -> { val s = l * (if (kotlin.math.abs(y - 0.3f) < 0.002f) 0.3f else 0.95f + 0.1f * noise(x * 90f, y * 90f, 8)); o[0] = s; o[1] = s * 0.97f; o[2] = s * 0.92f }
        }
    }

    private fun hash(x: Int, y: Int, s: Int): Float { var h = x * 374761393 + y * 668265263 + s * 1274126177; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xFFFF) / 65535f }
    fun noise(x: Float, y: Float, s: Int): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
        val u = fx * fx * (3 - 2 * fx); val v = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, s) * (1 - u) + hash(xi + 1, yi, s) * u; val b = hash(xi, yi + 1, s) * (1 - u) + hash(xi + 1, yi + 1, s) * u
        return a * (1 - v) + b * v
    }
    fun fbm(x: Float, y: Float, s: Int, oct: Int = 5): Float { var a = 0.5f; var f = 1f; var t = 0f; repeat(oct) { t += a * noise(x * f, y * f, s + it); a *= 0.5f; f *= 2f }; return t / (1f - 0.5f.pow(oct)) }

    /** Albedo pattern of the moon, -1..1 across the disc: dark seas, bright highlands and small craters. */
    fun moonFace(u: Float, v: Float): Float {
        val seas = fbm(u * 2.2f + 5f, v * 2.2f + 3f, 11, 3); val fine = fbm(u * 9f + 40f, v * 9f + 9f, 23, 3)
        val a = 1f - 0.55f * smooth(0.45f, 0.62f, seas)
        return a * (0.8f + 0.4f * fine)
    }
    fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** Diameter of the moon as a share of the frame's width at [zoom] (0.52 degrees, 22.5 mm at 1x). */
    fun moonWidth(zoom: Float) = 22.5f * zoom * 0.00907f / 34.6f

    /** A nearly full moon in a night sky at [zoom], over dark roofs with lit windows when [town]. */
    fun moon(zoom: Float, town: Boolean, skyEv: Double = -1.0, moonEv: Double = 14.0, crescent: Boolean = false, w: Int = 1000, h: Int = 750): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = moonWidth(zoom) / 2; val u = (x - 0.52f) / d; val v = (y - 0.36f) * h / w / d; val rr = hypot(u, v)
        var l = SimScene.ev(skyEv); var red = 0.8f; var blue = 1.3f
        if (town && y > 0.72f + 0.08f * noise(x * 7f, 1f, 3)) {
            val win = ((x * 40).toInt() + (y * 30).toInt() * 7) % 11 == 0
            l = if (win) SimScene.ev(5.0) else SimScene.ev(-0.5); red = 1.3f; blue = 0.6f
        }
        val dark = if (crescent) smooth(1f - 1.5f / (d * w), 1f + 1.5f / (d * w), hypot(u + 0.6f, v)) else 1f
        val edge = smooth(1f + 1.5f / (d * w), 1f - 1.5f / (d * w), rr) * dark
        val m = SimScene.ev(moonEv) * moonFace(u, v)
        o[0] = l * red * (1 - edge) + m * 1.04f * edge; o[1] = l * (1 - edge) + m * edge; o[2] = l * blue * (1 - edge) + m * 0.92f * edge
    }.withGlare()

    /**
     * The user's own moon (S25, 27 Dec, measured from the photos): low, orange, three quarters lit, 9 stops dimmer
     * than a high one, in a sky glowing with the city. [street]: lit walls, lamps, a headlight and trees below it.
     */
    fun lowMoon(zoom: Float, street: Boolean, moonEv: Double = 4.6, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = moonWidth(zoom) * h / w / 2; val u = (x - 0.49f) / d; val v = (y - 0.49f) * h / w / d; val rr = hypot(u, v)
        var l = SimScene.ev(if (street) 1.4 + 1.2 * y else 0.8); var red = 0.9f; var blue = 1.1f
        if (street) {
            if (x < 0.38f && y > 0.4f) { l = SimScene.ev(3.2) * (if ((x * 30).toInt() % 3 == 0 && (y * 40).toInt() % 4 < 2) 0.35f else 1f); red = 1.1f; blue = 0.8f }
            if (x > 0.75f && y > 0.35f + 0.05f * noise(x * 20f, y * 20f, 4)) { l = SimScene.ev(1.5) * (0.4f + fbm(x * 40f, y * 40f, 9)); red = 0.7f; blue = 0.4f }
            if (y > 0.85f) { l = SimScene.ev(3.5); red = 1f; blue = 0.9f }
            for ((lx, ly, r) in listOf(Triple(0.37f, 0.66f, 0.012f), Triple(0.5f, 0.75f, 0.006f), Triple(0.25f, 0.82f, 0.015f), Triple(0.43f, 0.89f, 0.045f), Triple(0.9f, 0.85f, 0.03f)))
                if (hypot(x - lx, (y - ly) * h / w) < r) { l = SimScene.ev(12.0); red = 1f; blue = 0.9f }
        }
        val soft = 1.5f / (d * w)
        // The shadow's edge runs across the top, as in the photo.
        val lit = smooth(-0.5f - 2 * soft, -0.5f + 2 * soft, v - 0.12f * u * u)
        val edge = smooth(1f + soft, 1f - soft, rr) * lit
        val m = SimScene.ev(moonEv) * moonFace(u, v)
        o[0] = l * red + m * 2.2f * edge; o[1] = l + m * 0.75f * edge; o[2] = l * blue + m * 0.35f * edge
    }.withGlare()

    /** Colour of light that has come through the air: white high up, yellow, orange, then red near the horizon or in an eclipse. */
    enum class Tint(val r: Float, val g: Float, val b: Float) { WHITE(1.04f, 1f, 0.92f), YELLOW(1.35f, 1f, 0.55f), ORANGE(2.2f, 0.75f, 0.35f), RED(2.9f, 0.45f, 0.18f) }

    /**
     * The moon in any phase: [phase] is the lit share of the disc (0.04 a thin crescent, 1 full), [tilt] the way it leans in degrees.
     * [skyEv] and [blue]: black at night, blue at dusk and by day, when the sky's light also lies over the moon.
     */
    fun moonPhase(zoom: Float, phase: Float, tilt: Float, tint: Tint, moonEv: Double, skyEv: Double = 0.0, blue: Boolean = false, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = moonWidth(zoom) * h / w / 2; val u = (x - 0.49f) / d; val v = (y - 0.45f) * h / w / d; val rr = hypot(u, v)
        val a = Math.toRadians(tilt.toDouble()); val p = (u * kotlin.math.cos(a) + v * kotlin.math.sin(a)).toFloat(); val q = (-u * kotlin.math.sin(a) + v * kotlin.math.cos(a)).toFloat()
        val soft = 1.5f / (d * w)
        // The shadow's edge is half an ellipse from pole to pole.
        val t = (1f - 2f * phase) * sqrt(maxOf(0f, 1f - q * q))
        val lit = if (phase >= 0.999f) 1f else smooth(t - soft - 0.03f, t + soft + 0.03f, p)
        val edge = smooth(1f + soft, 1f - soft, rr) * lit
        val sky = SimScene.ev(skyEv) * (0.9f + 0.2f * y); val m = SimScene.ev(moonEv) * moonFace(u, v) * edge; val hide = if (blue) 0f else edge
        o[0] = sky * (if (blue) 0.55f else 0.9f) * (1 - hide) + m * tint.r; o[1] = sky * (if (blue) 0.95f else 1f) * (1 - hide) + m * tint.g; o[2] = sky * (if (blue) 1.9f else 1.1f) * (1 - hide) + m * tint.b
    }.withGlare()

    /** The sun's disc over dark land: [sunEv] 21 and white when high, down to 9 and deep red in haze at the horizon; [skyEv] the sky, brighter and warmer near the sun. */
    fun sunDisc(zoom: Float, tint: Tint, sunEv: Double, skyEv: Double, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = moonWidth(zoom) * h / w / 2; val rr = hypot(x - 0.45f, (y - 0.42f) * h / w) / d; val land = y > 0.8f + 0.03f * noise(x * 9f, 2f, 5)
        val dist = hypot(x - 0.45f, (y - 0.42f) * h / w)
        if (land) { val l = SimScene.ev(skyEv - 4) * (0.5f + fbm(x * 30f, y * 30f, 77)); o[0] = l * 1.05f; o[1] = l; o[2] = l * 0.7f }
        else {
            val glow = exp(-dist * 4f); val l = SimScene.ev(skyEv + 1.3 * glow) * (0.85f + 0.3f * smooth(0.45f, 0.65f, fbm(x * 3f, y * 14f, 31)))
            val k = glow * (if (tint == Tint.WHITE) 0f else 0.6f)
            val e = smooth(1f + 1.5f / (d * w), 1f - 1.5f / (d * w), rr); val s = SimScene.ev(sunEv) * e
            fun mix(c: Float, warm: Float) = c * (1 - k) + warm * k
            o[0] = l * mix(if (tint == Tint.WHITE) 0.6f else 1.1f, tint.r) * (1 - e) + s * tint.r; o[1] = l * mix(0.95f, tint.g) * (1 - e) + s * tint.g; o[2] = l * mix(if (tint == Tint.WHITE) 1.8f else 0.8f, tint.b) * (1 - e) + s * tint.b
        }
    }.withGlare(0.002f)

    /** A sunset: the sun low over dark land, warm sky and lit cloud streaks. */
    fun sunset(sun: Boolean = true, w: Int = 1000, h: Int = 750): SimScene = SimScene.of(w, h) { x, y, o ->
        val horizon = 0.7f + 0.02f * noise(x * 9f, 2f, 5)
        val dist = hypot(x - 0.4f, (y - 0.6f) * h / w)
        if (y < horizon) {
            val glow = exp(-dist * 4.5f)
            val cloud = smooth(0.48f, 0.68f, fbm(x * 3f, y * 12f, 31))
            val base = SimScene.ev(10.8 + 2.6 * glow)
            val up = (horizon - y) / horizon
            o[0] = base * (1.35f - 0.75f * up + 0.7f * cloud); o[1] = base * (0.85f - 0.15f * up + 0.2f * cloud); o[2] = base * (0.45f + 0.65f * up - 0.05f * cloud)
            if (sun && dist < 0.014f) { val s = SimScene.ev(21.0); o[0] = s; o[1] = s * 0.8f; o[2] = s * 0.5f }
        } else { val t = fbm(x * 30f, y * 30f, 77); val l = SimScene.ev(7.0) * (0.5f + t); o[0] = l * 1.05f; o[1] = l; o[2] = l * 0.7f }
    }.withGlare(if (sun) 0.002f else 0.004f)

    /** The midday sun behind thin clouds, over a shaded building (left) and trees: 5 stops between the sky and the wall. */
    fun cloudySun(w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        val dist = hypot(x - 0.47f, (y - 0.45f) * h / w)
        val roof = x < 0.24f && y > 0.33f + 0.6f * x; val trees = y > 0.8f + 0.12f * noise(x * 14f, 3f, 8) && x < 0.6f
        if (roof || trees) {
            val tex = if (roof) (if (((x * 60).toInt() + (y * 40).toInt()) % 5 == 0) 0.4f else 1f) else 0.3f + fbm(x * 40f, y * 40f, 61)
            val l = SimScene.ev(if (roof) 11.3 else 10.8) * tex; o[0] = l * 1.02f; o[1] = l * (if (roof) 1f else 1.15f); o[2] = l * (if (roof) 0.95f else 0.6f)
        } else {
            val cloud = fbm(x * 5f, y * 6f, 47); val c = smooth(0.35f, 0.7f, cloud)
            val l = SimScene.ev(15.2 + 1.3 * c + 4.2 * exp(-dist * 9f) * (0.55 + 0.9 * cloud))
            o[0] = l * (0.8f + 0.25f * c); o[1] = l * (0.95f + 0.05f * c); o[2] = l * (1.3f - 0.3f * c)
        }
    }.withGlare(0.003f)

    /** A path under trees at night, hung with strings of bulbs, some of them exactly as wide as the moon would be. No sky anywhere. */
    fun stringLights(zoom: Float, w: Int = 750, h: Int = 1000): SimScene = SimScene.of(w, h) { x, y, o ->
        var l = SimScene.ev(1.5) * (0.6f + 0.6f * fbm(x * 12f, y * 12f, 21)); var red = 0.9f; var blue = 0.6f
        if (y > 0.7f) { l = SimScene.ev(2.8); red = 1f; blue = 0.8f }
        for (row in 0..3) for (i in 0..4) {
            val bx = 0.1f + 0.2f * i + 0.05f * (row % 2); val by = 0.08f + 0.13f * row + 0.02f * (i % 3)
            if (hypot(x - bx, (y - by) * h / w) < moonWidth(zoom) * h / w / 2 * (0.6f + 0.2f * ((i + row) % 3))) { l = SimScene.ev(9.0); red = 1.2f; blue = 0.6f }
        }
        o[0] = l * red; o[1] = l; o[2] = l * blue
    }.withGlare()

    /** A street lamp (or, much bigger, a lit window) in a dark sky: [size] times as wide as the moon would be. */
    fun lamp(zoom: Float, size: Float, ev: Double, w: Int = 1000, h: Int = 750): SimScene = SimScene.of(w, h) { x, y, o ->
        val d = moonWidth(zoom) / 2 * size
        val l = if (hypot((x - 0.5f) / d, (y - 0.4f) * h / w / d) < 1f) SimScene.ev(ev) else SimScene.ev(-1.0)
        o[0] = l; o[1] = l * 0.8f; o[2] = l * 0.5f
    }.withGlare()
}
