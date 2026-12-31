package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.Parallel
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Blur
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.Px

/**
 * Night shots with one small, very bright thing in them (the moon, a lamp): the night exposure
 * that brings out the dark scene burns that thing into a white disc. One extra frame a few stops
 * shorter still holds its detail. Where the merged night photo is blown out, its detail is taken
 * from the short frame, brightened just enough that it stays the brightest thing in the picture.
 */
object HighlightRecovery {
    /** Share of pixels at or above [CLIP] that counts as "something small is blown out". */
    const val CLIP = 0.97f
    const val MIN_SHARE = 0.00002f
    const val MAX_SHARE = 0.03f
    /** Lamps close to a wall, a bright shop front: up to this share, a [Kind.WIDE_AREA]. Above it the exposure itself is too bright, or it is a sky, which HDR handles. */
    const val WIDE_SHARE = 0.25f
    /** Brightest blown-out detail in the short frame must reach at least this (0..1), or it is noise. */
    const val MIN_SIGNAL = 0.15f
    /** Darkest a recovered pixel may get, so recovered areas stay bright. */
    const val FLOOR = 0.62f
    /** Most a recovered pixel may darken compared with the merged photo, outside the fully blown core. */
    const val MAX_DARKEN = 0.4f

    /** Below this share the blown area is a small disc like the moon; above it, a screen, window or lamp. */
    const val TINY_SHARE = 0.004f

    /** Widest a single small disc under [TINY_SHARE] can be, as a share of the short side (a full circle: 0.08). */
    const val MOON_MAX_WIDTH = 0.1f

    /** How short the extra frame should be: a moon needs the "Looney 11" exposure, a TV or lamp only a few stops. */
    enum class Kind { MOON_LIKE, BRIGHT_AREA, /** Lit walls and the like, too large to be redrawn on their own: see [compress]. */ WIDE_AREA }

    /** What kind of blown-out area this frame has, or null when there is nothing small enough to recover. */
    fun kind(frame: ArgbImage): Kind? {
        val share = clippedShare(frame)
        return when {
            share < MIN_SHARE || share > WIDE_SHARE -> null
            share > MAX_SHARE -> Kind.WIDE_AREA
            // A tiny blown spot in a lit scene is a glint (a steel bowl, a glossy mug), not the moon: an
            // 11-stop "moon" frame was taken for food on a tiled floor (S25, preview.41). Glints need no frame.
            share < TINY_SHARE && meanLuma(frame) > MOON_SCENE_MAX_MEAN -> null
            // The moon is one small disc. Blinds or shirt buttons in a film on a TV, or lamps along a street, are
            // blown spots spread over a wide area: ten stops shorter they are black (S25, preview.48).
            share < TINY_SHARE && oneSpot(frame) -> Kind.MOON_LIKE
            else -> Kind.BRIGHT_AREA
        }
    }

    /** Stops shorter than the night frame for a [Kind.BRIGHT_AREA] (screens, lamps): enough to hold their detail without drowning it in noise. */
    const val BRIGHT_AREA_STOPS = 3f

    fun worthIt(frame: ArgbImage): Boolean = kind(frame) != null

    /** A moon shot is mostly dark sky: above this mean brightness (0..1) the scene is lit. */
    const val MOON_SCENE_MAX_MEAN = 0.25f

    private fun meanLuma(frame: ArgbImage): Float {
        val step = maxOf(1, frame.width / 256)
        var s = 0f; var n = 0
        var y = 0
        while (y < frame.height) { var x = 0; while (x < frame.width) { s += Px.luma(frame.pixels[y * frame.width + x]); n++; x += step }; y += step }
        return s / n.coerceAtLeast(1)
    }

    /** Whether nearly all blown pixels lie in one patch no wider than [MOON_MAX_WIDTH] of the short side. */
    private fun oneSpot(frame: ArgbImage): Boolean {
        val step = maxOf(1, frame.width / 512)
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        for (y in 0 until frame.height step step) for (x in 0 until frame.width step step)
            if (Px.luma(frame.pixels[y * frame.width + x]) >= CLIP) { xs += x; ys += y }
        if (xs.isEmpty()) return false
        xs.sort(); ys.sort()
        // A tenth on either side may be stray lights.
        val a = xs.size / 10; val b = xs.size - 1 - a
        return maxOf(xs[b] - xs[a], ys[b] - ys[a]) <= minOf(frame.width, frame.height) * MOON_MAX_WIDTH
    }

    private fun clippedShare(frame: ArgbImage): Float {
        val step = maxOf(1, frame.width / 512)
        var clipped = 0; var n = 0
        var y = 0
        while (y < frame.height) {
            var x = 0
            while (x < frame.width) { if (Px.luma(frame.pixels[y * frame.width + x]) >= CLIP) clipped++; n++; x += step }
            y += step
        }
        return clipped.toFloat() / n.coerceAtLeast(1)
    }

    /**
     * Blends [short] (the same scene [stopsShorter] darker, already aligned or nearly so) into the
     * blown-out parts of [merged], in place.
     */
    fun blend(merged: ArgbImage, short: ArgbImage, stopsShorter: Float) {
        require(merged.width == short.width && merged.height == short.height)
        val w = merged.width; val h = merged.height
        // Line the short frame up with the merged one (hand movement between them).
        val o = Alignment.estimate(merged, short)
        val m = FloatPlane(w, h)
        for (i in m.data.indices) m.data[i] = ColorMath.smoothstep(0.88f, 0.98f, Px.luma(merged.pixels[i]))
        val mask = Blur.gaussianApprox(m, maxOf(2f, minOf(w, h) * 0.002f))
        // The short frame's level across the blown area (99th percentile, so one hot pixel can't set it).
        val vals = ArrayList<Float>()
        for (y in 0 until h step 2) for (x in 0 until w step 2) if (mask.data[y * w + x] > 0.5f) {
            val sx = (x + o.dx).coerceIn(0, w - 1); val sy = (y + o.dy).coerceIn(0, h - 1)
            vals += Px.luma(short.pixels[sy * w + sx])
        }
        if (vals.size < 4) return
        vals.sort()
        val peak = vals[(vals.size * 0.99f).toInt().coerceAtMost(vals.size - 1)]
        // Too little signal (seen on the S25: a TV taken 11 stops short was black noise, and blending it
        // turned the screen black with coloured speckle). Plain white is far better than that.
        if (peak < MIN_SIGNAL) return
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; val k = mask.data[i]
            if (k <= 0.001f) continue
            val sx = (x + o.dx).coerceIn(0, w - 1); val sy = (y + o.dy).coerceIn(0, h - 1)
            val sp = short.pixels[sy * w + sx]; val mp = merged.pixels[i]
            // Detail is shown as brightness variation between FLOOR and 0.97 of white: what was blown out
            // stays the brightest part of the photo and never turns dark, whatever the short frame holds.
            fun tone(c: Int) = FLOOR + (0.97f - FLOOR) * (c * Px.INV255 / peak).coerceIn(0f, 1f)
            // Never more than a little darker than the merged pixel: no dark outlines where the
            // blown area meets the rest of the picture.
            fun ch(a: Int, b: Int) = maxOf(a * Px.INV255 + (tone(b) - a * Px.INV255) * k, a * Px.INV255 - MAX_DARKEN)
            merged.pixels[i] = Px.packF(255, ch(Px.r(mp), Px.r(sp)).coerceIn(0f, 1f), ch(Px.g(mp), Px.g(sp)).coerceIn(0f, 1f), ch(Px.b(mp), Px.b(sp)).coerceIn(0f, 1f))
        }
    }

    /** Linear brightness from which [compress] bends the tones (sRGB 203 of 255): faces and mid-tones below it stay as they are. */
    private const val KNEE = 0.6f

    /**
     * For [Kind.WIDE_AREA]: puts the real brightness of the blown-out parts back from [short] and fits the wider range
     * under white with one smooth curve. Darker stays darker and brighter stays brighter everywhere, so a lit wall
     * fades from its lamp outwards instead of turning into a flat grey patch. In place; false when there was nothing to gain.
     */
    fun compress(merged: ArgbImage, short: ArgbImage, stopsShorter: Float): Boolean {
        require(merged.width == short.width && merged.height == short.height)
        val w = merged.width; val h = merged.height
        val o = Alignment.estimate(merged, short)
        val up = Math.pow(2.0, stopsShorter.toDouble()).toFloat()
        val lin = FloatArray(256) { ColorMath.srgbToLinear(it * Px.INV255) }
        fun top(p: Int) = maxOf(Px.r(p), Px.g(p), Px.b(p))
        /** How much of a pixel comes from the short frame: from the first clipped channel on. */
        val share = FloatArray(256) { ColorMath.smoothstep(0.88f, 0.98f, it * Px.INV255) }
        fun shortAt(x: Int, y: Int) = short.pixels[(y + o.dy).coerceIn(0, h - 1) * w + (x + o.dx).coerceIn(0, w - 1)]
        val hist = IntArray(1024); var n = 0
        val most = up
        for (y in 0 until h step 3) for (x in 0 until w step 3) if (share[top(merged.pixels[y * w + x])] > 0.5f) {
            hist[(lin[top(shortAt(x, y))] * up / most * 1023).toInt().coerceIn(0, 1023)]++; n++
        }
        if (n < 16) return false
        var left = n / 100; var peakAt = 1023
        while (peakAt > 0 && left >= hist[peakAt]) left -= hist[peakAt--]
        val peak = (peakAt + 1) / 1023f * most
        // Hardly brighter than white: the photo already shows it. (Also when the short frame is black noise.)
        if (peak < 1.15f) return false
        // Slope 1 at the knee, white at the peak: a from (1 - KNEE) * a = ln(1 + a * (peak - KNEE)).
        var lo = 1e-3f; var hi = 200f
        repeat(40) { val a = (lo + hi) / 2; if ((1 - KNEE) * a < kotlin.math.ln(1 + a * (peak - KNEE))) lo = a else hi = a }
        val a = (lo + hi) / 2
        val steps = 4096
        val curve = FloatArray(steps + 1) { i ->
            val x = i / steps.toFloat() * peak
            if (x <= KNEE) 1f else ((KNEE + (1 - KNEE) * kotlin.math.ln(1 + a * (x - KNEE)) / kotlin.math.ln(1 + a * (peak - KNEE))) / x)
        }
        Parallel.forRanges(h, minChunk = 32) { from, to -> for (y in from until to) for (x in 0 until w) {
            val i = y * w + x; val p = merged.pixels[i]; val t = top(p)
            if (lin[t] <= KNEE) continue
            var r = lin[Px.r(p)]; var g = lin[Px.g(p)]; var b = lin[Px.b(p)]
            val k = share[t]
            if (k > 0f) {
                // Never darker than the photo already is there: something that moved can't leave a dark outline.
                val s = shortAt(x, y)
                r = maxOf(r, r + (lin[Px.r(s)] * up - r) * k); g = maxOf(g, g + (lin[Px.g(s)] * up - g) * k); b = maxOf(b, b + (lin[Px.b(s)] * up - b) * k)
            }
            // Half with the pixel's own colour kept, half channel by channel, which lets the brightest parts pale towards
            // white as film does. The first alone turns a strongly lit face salmon, the second alone yellow.
            fun gain(v: Float) = curve[(v / peak * steps).toInt().coerceIn(0, steps)]
            val c = gain(maxOf(r, g, b))
            fun out(v: Float) = ColorMath.linearToSrgb((v.coerceAtMost(peak) * (c + gain(v)) / 2).coerceIn(0f, 1f))
            merged.pixels[i] = Px.packF(255, out(r), out(g), out(b))
        } }
        return true
    }
}
