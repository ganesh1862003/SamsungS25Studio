package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.Parallel
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lens and light effects: lens blur, motion blur, bloom, halation and glow.
 *
 * All of them are wide, smooth operations, so they are computed on a downscaled linear-light
 * proxy (at most [PROXY_DIM] on the long edge) and blended back at full resolution. A 50 MP export
 * costs about the same as a 12 MP one, and the editor preview stays interactive.
 */
object OpticalEffects {
    const val PROXY_DIM = 1024

    fun needed(lens: LensBlur, motion: MotionBlur, e: Effects) =
        lens.active || motion.active || e.halation > 0.001f || e.bloom > 0.001f || e.glow > 0.001f

    /**
     * Applies the effects in place. [subject] is the person mask in output coordinates (or null);
     * focus areas that need it fall back to a centred ellipse when it is missing.
     */
    fun apply(img: ArgbImage, lens: LensBlur, motion: MotionBlur, e: Effects, subject: FloatPlane?, depth: FloatPlane? = null, heads: FloatPlane? = null) {
        if (!needed(lens, motion, e)) return
        val w = img.width; val h = img.height
        val down = max(1, (max(w, h) + PROXY_DIM - 1) / PROXY_DIM)
        val pw = max(1, w / down); val ph = max(1, h / down)
        val small = if (down == 1) img else Px.resize(img, pw, ph)
        val lin = LinearRgb.from(small)
        val long = max(pw, ph).toFloat()

        // Sharpness map (1 = keep sharp) shared by lens blur and subject-targeted motion blur.
        // A portrait has its own path: people from the mask, blur that grows with distance behind them.
        val portrait = lens.active && lens.focus == FocusArea.SUBJECT && subject != null
        val focusMap: FloatPlane? = if (lens.active || (motion.active && motion.target != BlurTarget.WHOLE)) {
            if (lens.focus == FocusArea.DEPTH && depth != null && lens.active) DepthSky.depthFocus(pw, ph, depth, lens.cx, lens.cy, lens.size, lens.transition)
            else focusWeights(pw, ph, lens, subject, motion.active && !lens.active)
        } else null

        var blurred: LinearRgb? = null
        var blurWeight: FloatPlane? = null
        if (lens.active) {
            val sigma = (0.004f + 0.022f * lens.amount) * long
            val fm = focusMap!!
            val sharp = if (portrait && depth != null) PortraitFocus.keepSharp(fm, depth, heads) else null
            if (sharp != null) {
                blurred = PortraitFocus.blur(lin, sharp.person, sharp.distance, sigma, lens.bokeh)
                blurWeight = FloatPlane(pw, ph, FloatArray(pw * ph) { (1f - sharp.person.data[it]) * ColorMath.smoothstep(0f, 0.12f, sharp.distance.data[it]) })
            } else {
                val bg = FloatPlane(pw, ph, FloatArray(pw * ph) { 1f - fm.data[it] })
                blurred = lensBlur(lin, bg, sigma, lens.bokeh)
                blurWeight = bg
            }
        }
        if (motion.active) {
            val src = blurred ?: lin
            val streak = directional(src, motion.amount * 0.06f * long, motion.angleDeg)
            val wgt = when (motion.target) {
                BlurTarget.WHOLE -> null
                BlurTarget.BACKGROUND -> { val fm = focusMap!!; FloatPlane(pw, ph, FloatArray(pw * ph) { 1f - fm.data[it] }) }
                BlurTarget.SUBJECT -> focusMap
            }
            blurred = if (wgt == null) streak else LinearRgb.mix(src, streak, wgt)
            val prev = blurWeight
            blurWeight = if (prev == null) wgt ?: FloatPlane(pw, ph, FloatArray(pw * ph) { 1f })
                else FloatPlane(pw, ph, FloatArray(pw * ph) { max(prev.data[it], wgt?.data?.get(it) ?: 1f) })
        }

        // Light effects are added on top of whatever the blur produced (on the proxy).
        val base = blurred ?: lin
        val light: LinearRgb? = if (e.bloom > 0.001f || e.halation > 0.001f || e.glow > 0.001f) lightEffects(base, e, long) else null

        val bl = blurred; val bw = blurWeight
        // ---- Blend back at full resolution ----
        Parallel.forRanges(h, minChunk = 16) { ya, yb ->
            for (y in ya until yb) {
                val fy = ((y + 0.5f) / down - 0.5f).coerceIn(0f, ph - 1f)
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) / down - 0.5f).coerceIn(0f, pw - 1f)
                    val i = y * w + x
                    val p = img.pixels[i]
                    val k = if (bl != null) bw?.sample(fx, fy)?.coerceIn(0f, 1f) ?: 1f else 0f
                    if (light == null && k <= 0.002f) continue // untouched pixel: keep it bit-exact
                    var r = Px.SRGB_TO_LINEAR[Px.r(p)]; var g = Px.SRGB_TO_LINEAR[Px.g(p)]; var b = Px.SRGB_TO_LINEAR[Px.b(p)]
                    if (bl != null) {
                        if (k > 0.002f) {
                            r += (bl.r.sample(fx, fy) - r) * k
                            g += (bl.g.sample(fx, fy) - g) * k
                            b += (bl.b.sample(fx, fy) - b) * k
                        }
                    }
                    if (light != null) {
                        r += light.r.sample(fx, fy); g += light.g.sample(fx, fy); b += light.b.sample(fx, fy)
                    }
                    img.pixels[i] = Px.pack(Px.a(p), Px.linearToSrgb8(softClip(r)), Px.linearToSrgb8(softClip(g)), Px.linearToSrgb8(softClip(b)))
                }
            }
        }
    }

    /** Rolls values above 1 smoothly toward white instead of hard clipping added light. */
    private fun softClip(v: Float): Float = if (v <= 0.9f) max(v, 0f) else 0.9f + 0.1f * (1f - 1f / (1f + (v - 0.9f) * 10f))

    /** Weight 1 where the picture stays sharp, 0 where it is fully blurred. */
    internal fun focusWeights(w: Int, h: Int, lens: LensBlur, subject: FloatPlane?, subjectOnly: Boolean): FloatPlane {
        val out = FloatPlane(w, h)
        val focus = if (subjectOnly) FocusArea.SUBJECT else lens.focus
        val useSubject = focus == FocusArea.SUBJECT && subject != null
        val size = lens.size.coerceIn(0.05f, 0.8f)
        val feather = (0.05f + 0.6f * lens.transition).coerceIn(0.02f, 0.9f)
        for (y in 0 until h) for (x in 0 until w) {
            val xn = (x + 0.5f) / w; val yn = (y + 0.5f) / h
            out.data[y * w + x] = when {
                useSubject -> subject!!.sample(xn * subject.width - 0.5f, yn * subject.height - 0.5f).coerceIn(0f, 1f)
                focus == FocusArea.LINEAR -> {
                    val d = abs(yn - lens.cy) / size
                    1f - ColorMath.smoothstep(1f, 1f + feather * 2f, d)
                }
                else -> { // ELLIPSE, or SUBJECT without a mask: centred ellipse
                    val aspect = w.toFloat() / h
                    val dx = (xn - lens.cx) * aspect; val dy = yn - lens.cy
                    val d = sqrt(dx * dx + dy * dy) / size
                    1f - ColorMath.smoothstep(1f, 1f + feather * 2f, d)
                }
            }
        }
        // Soften the edge of a hard segmentation mask so the transition slider has an effect there too.
        if (useSubject && lens.transition > 0.01f) {
            val s = Blur.gaussianApprox(out, (0.002f + 0.02f * lens.transition) * max(w, h))
            for (i in out.data.indices) out.data[i] = max(out.data[i] * 0.5f, s.data[i]).coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Background blur that does not smear the sharp subject into its surroundings: the image is
     * blurred weighted by the background mask and normalised (blur(I*w) / blur(w)).
     */
    private fun lensBlur(src: LinearRgb, bg: FloatPlane, sigma: Float, bokeh: Float): LinearRgb {
        val n = src.r.data.size
        val boost = 1f + bokeh * 6f
        fun prep(c: FloatPlane) = FloatPlane(c.width, c.height, FloatArray(n) { i ->
            val v = c.data[i]
            // Bokeh boost: bright spots get much brighter before blurring, so they spread into discs.
            val vv = if (bokeh > 0f) v * (1f + (boost - 1f) * ColorMath.smoothstep(0.55f, 0.95f, v)) else v
            vv * (0.05f + 0.95f * bg.data[i])
        })
        val wb = Blur.gaussianApprox(FloatPlane(bg.width, bg.height, FloatArray(n) { 0.05f + 0.95f * bg.data[it] }), sigma)
        fun ch(c: FloatPlane): FloatPlane {
            val b = Blur.gaussianApprox(prep(c), sigma)
            for (i in 0 until n) b.data[i] = b.data[i] / wb.data[i].coerceAtLeast(1e-4f)
            return b
        }
        return LinearRgb(ch(src.r), ch(src.g), ch(src.b))
    }

    /** Averages [samples] points along a line through each pixel (a camera or subject moving). */
    private fun directional(src: LinearRgb, length: Float, angleDeg: Float): LinearRgb {
        if (length < 1f) return src
        val w = src.r.width; val h = src.r.height
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat(); val dy = sin(rad).toFloat()
        val samples = (length.toInt() + 1).coerceIn(4, 48)
        val step = length / (samples - 1)
        val out = LinearRgb(FloatPlane(w, h), FloatPlane(w, h), FloatPlane(w, h))
        Parallel.forRanges(h, minChunk = 8) { ya, yb ->
            for (y in ya until yb) for (x in 0 until w) {
                var r = 0f; var g = 0f; var b = 0f
                for (k in 0 until samples) {
                    val t = -length / 2f + k * step
                    val sx = (x + dx * t).coerceIn(0f, w - 1f); val sy = (y + dy * t).coerceIn(0f, h - 1f)
                    r += src.r.sample(sx, sy); g += src.g.sample(sx, sy); b += src.b.sample(sx, sy)
                }
                val i = y * w + x
                out.r.data[i] = r / samples; out.g.data[i] = g / samples; out.b.data[i] = b / samples
            }
        }
        return out
    }

    /** Returns the light to ADD to the image (linear). */
    private fun lightEffects(src: LinearRgb, e: Effects, long: Float): LinearRgb {
        val w = src.r.width; val h = src.r.height; val n = w * h
        val add = LinearRgb(FloatPlane(w, h), FloatPlane(w, h), FloatPlane(w, h))
        val lum = FloatArray(n) { 0.2126f * src.r.data[it] + 0.7152f * src.g.data[it] + 0.0722f * src.b.data[it] }
        if (e.bloom > 0.001f) {
            // Highlights above a threshold spread widely in their own colour.
            fun pass(c: FloatPlane) = Blur.gaussianApprox(FloatPlane(w, h, FloatArray(n) { i -> c.data[i] * ColorMath.smoothstep(0.45f, 0.95f, lum[i]) }), 0.035f * long)
            val br = pass(src.r); val bgp = pass(src.g); val bb = pass(src.b)
            val k = e.bloom * 0.9f
            for (i in 0 until n) { add.r.data[i] += br.data[i] * k; add.g.data[i] += bgp.data[i] * k; add.b.data[i] += bb.data[i] * k }
        }
        if (e.halation > 0.001f) {
            // Film halation: light reflected back through the emulsion glows red-orange around bright areas.
            val hot = Blur.gaussianApprox(FloatPlane(w, h, FloatArray(n) { i -> ColorMath.smoothstep(0.6f, 1f, lum[i]) }), 0.012f * long)
            val k = e.halation * 0.55f
            for (i in 0 until n) {
                // Only the glow outside the bright area itself, so highlights don't just turn red.
                val v = (hot.data[i] - ColorMath.smoothstep(0.6f, 1f, lum[i]) * 0.7f).coerceAtLeast(0f) * k
                add.r.data[i] += v; add.g.data[i] += v * 0.32f; add.b.data[i] += v * 0.12f
            }
        }
        if (e.glow > 0.001f) {
            // Soft "glamour" glow: a screen blend of a blurred copy, strongest in the midtones and highlights.
            fun soft(c: FloatPlane) = Blur.gaussianApprox(c, 0.012f * long)
            val sr = soft(src.r); val sg = soft(src.g); val sb = soft(src.b)
            val k = e.glow * 0.6f
            for (i in 0 until n) {
                fun screen(a: Float, s: Float) = (1f - (1f - a.coerceIn(0f, 1f)) * (1f - s.coerceIn(0f, 1f))) - a
                add.r.data[i] += screen(src.r.data[i], sr.data[i]) * k
                add.g.data[i] += screen(src.g.data[i], sg.data[i]) * k
                add.b.data[i] += screen(src.b.data[i], sb.data[i]) * k
            }
        }
        return add
    }
}

/** Three linear-light float planes. */
internal class LinearRgb(val r: FloatPlane, val g: FloatPlane, val b: FloatPlane) {
    companion object {
        fun from(img: ArgbImage): LinearRgb {
            val n = img.pixels.size
            val r = FloatArray(n); val g = FloatArray(n); val b = FloatArray(n)
            for (i in 0 until n) { val p = img.pixels[i]; r[i] = Px.SRGB_TO_LINEAR[Px.r(p)]; g[i] = Px.SRGB_TO_LINEAR[Px.g(p)]; b[i] = Px.SRGB_TO_LINEAR[Px.b(p)] }
            return LinearRgb(FloatPlane(img.width, img.height, r), FloatPlane(img.width, img.height, g), FloatPlane(img.width, img.height, b))
        }

        fun mix(a: LinearRgb, b: LinearRgb, w: FloatPlane): LinearRgb {
            val n = w.data.size
            fun m(x: FloatPlane, y: FloatPlane) = FloatPlane(x.width, x.height, FloatArray(n) { x.data[it] + (y.data[it] - x.data[it]) * w.data[it] })
            return LinearRgb(m(a.r, b.r), m(a.g, b.g), m(a.b, b.b))
        }
    }
}
