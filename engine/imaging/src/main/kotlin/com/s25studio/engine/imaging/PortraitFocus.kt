package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.Parallel
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Background blur for portraits, as a wide-aperture lens would draw it: the people stay sharp, what
 * they hold or lean on stays sharp, the ground at their feet stays nearly sharp, and the background
 * blurs more the farther it is behind them. Out-of-focus lights become discs.
 *
 * The person mask alone gets groups and held things wrong, and depth alone cuts through hair; each
 * covers for the other.
 */
internal object PortraitFocus {
    /** [person]: 1 = keep sharp. [distance]: 0 = at the people's distance .. 1 = far behind them. */
    class Maps(val person: FloatPlane, val distance: FloatPlane)

    /**
     * [mask] is the person mask at the working size, [depth] is 0 (far) .. 1 (near) at any size,
     * [heads] a soft mask over the faces found. Null when the mask holds no person.
     */
    fun keepSharp(mask: FloatPlane, depth: FloatPlane, heads: FloatPlane?): Maps? {
        val w = mask.width; val h = mask.height; val n = w * h
        val d = FloatArray(n) { i -> depth.sample((i % w + 0.5f) / w * depth.width - 0.5f, (i / w + 0.5f) / h * depth.height - 0.5f) }
        fun head(i: Int): Float = heads?.sample((i % w + 0.5f) / w * heads.width - 0.5f, (i / w + 0.5f) / h * heads.height - 0.5f) ?: 0f
        // The people's distance: the farther part of the masked faces (or of the whole mask), so everyone in a group counts.
        val anchor = ArrayList<Float>()
        if (heads != null) for (i in 0 until n step 7) if (mask.data[i] > 0.9f && head(i) > 0.75f) anchor += d[i]
        if (anchor.size < 40) { anchor.clear(); for (i in 0 until n step 7) if (mask.data[i] > 0.9f) anchor += d[i] }
        if (anchor.size < 40) return null
        anchor.sort()
        val ref = anchor[(anchor.size * 0.15f).toInt()]
        // How far behind the people the scene goes; a flat scene (a wall right behind) gets less blur.
        val far = d.copyOf().also { it.sort() }[(n * 0.05f).toInt()]
        val room = max(ref - far, 0.12f)
        val rim = max(2, max(w, h) / 130)
        // Down to the chin of the lowest face, what the mask takes for a person and yet stands clearly behind the faces is a
        // thing: a statue behind the head stayed sharp and looked like part of the hair (S25, 30 Dec). Below the chin it may
        // be a leg or an arm. Hair is as far away as its face; the depth next to it is soft, so a rim there is left alone.
        var chin = -1
        if (heads != null) for (i in 0 until n step 7) if (mask.data[i] > 0.9f && head(i) > 0.75f) chin = max(chin, i / w)
        val nearest = if (chin >= 0) Blur.maxFilter(FloatPlane(w, h, d), rim) else null
        val person = FloatPlane(w, h); val dist = FloatPlane(w, h)
        for (i in 0 until n) {
            val behind = (ref - d[i]) / room
            // Mask pixels far behind the people are mistakes (a car pillar, a picture on the wall) unless on a head.
            val wrong = ColorMath.smoothstep(0.75f, 0.95f, behind) * ColorMath.smoothstep(0.25f, 0.4f, ref - d[i]) * (1f - head(i))
            // Something the mask missed at the people's distance and close to a face: another person's head.
            val missed = ColorMath.smoothstep(0.55f, 0.85f, head(i)) * (1f - ColorMath.smoothstep(0.1f, 0.35f, behind))
            val thing = if (nearest == null) 0f else ColorMath.smoothstep(0.2f, 0.4f, (ref - nearest.data[i]) / room) *
                (1f - ColorMath.smoothstep(0f, 0.08f, (i / w - chin).toFloat() / h))
            person.data[i] = max(mask.data[i] * (1f - max(wrong, thing)), missed)
            dist.data[i] = ColorMath.smoothstep(0.08f, 0.85f, behind)
        }
        // The depth map is soft around the people: a thin rim of background next to them reads as near and
        // would stay sharp like a halo. Take the distance from the background just outside it instead.
        val out = Blur.maxFilter(dist, rim)
        val near = Blur.maxFilter(person, rim)
        for (i in 0 until n) out.data[i] = ColorMath.lerp(dist.data[i], out.data[i], near.data[i])
        return Maps(person, Blur.gaussianApprox(out, rim / 2f))
    }

    /**
     * Blur that varies with [distance], ignoring the people so their colours don't leak into the
     * background. Steps between a few blur sizes, each a real disc like a lens's own.
     */
    fun blur(src: LinearRgb, person: FloatPlane, distance: FloatPlane, sigma: Float, bokeh: Float): LinearRgb {
        val w = person.width; val h = person.height; val n = w * h
        // People, and things nearer than the area being blurred, must not spill into it.
        // Lights count for more than the dark around them, so they open into discs. It is a weight, not a gain:
        // an evenly bright wall keeps its brightness instead of washing out to white.
        val boost = bokeh * 12f
        val weight = FloatPlane(w, h, FloatArray(n) { i ->
            val l = 0.2126f * src.r.data[i] + 0.7152f * src.g.data[i] + 0.0722f * src.b.data[i]
            val back = 1f - person.data[i]
            (0.002f + back * back * back * (0.08f + 0.92f * distance.data[i])) * (1f + boost * ColorMath.smoothstep(0.6f, 0.98f, l))
        })
        fun lit(c: FloatPlane) = FloatPlane(w, h, FloatArray(n) { i -> c.data[i] * weight.data[i] })
        val r = lit(src.r); val g = lit(src.g); val b = lit(src.b)
        // A disc of radius R spreads light as far as a Gaussian of sigma R / 2.
        val levels = STEPS.map { k ->
            val radius = 2f * sigma * k
            val ww = disc(weight, radius)
            fun ch(c: FloatPlane) = disc(c, radius).also { o -> for (i in 0 until n) o.data[i] = o.data[i] / ww.data[i] }
            LinearRgb(ch(r), ch(g), ch(b))
        }
        fun pick(sel: (LinearRgb) -> FloatPlane) = FloatPlane(w, h).also { o ->
            for (i in 0 until n) {
                val t = distance.data[i].coerceIn(0f, 1f)
                var k = 0
                while (k < STEPS.size - 2 && t > STEPS[k + 1]) k++
                val f = ((t - STEPS[k]) / (STEPS[k + 1] - STEPS[k])).coerceIn(0f, 1f)
                o.data[i] = ColorMath.lerp(sel(levels[k]).data[i], sel(levels[k + 1]).data[i], f)
            }
        }
        return LinearRgb(pick { it.r }, pick { it.g }, pick { it.b })
    }

    private val STEPS = floatArrayOf(0.15f, 0.4f, 0.7f, 1f)

    /** Average over a disc, with running sums along the rows: work grows with the radius, not its square. */
    fun disc(src: FloatPlane, radius: Float): FloatPlane {
        val w = src.width; val h = src.height
        val out = FloatPlane(w, h)
        if (radius < 0.6f) { src.data.copyInto(out.data); return out }
        val r = radius.toInt()
        val half = IntArray(2 * r + 1) { val dy = it - r; sqrt(max(0f, radius * radius - dy * dy)).toInt() }
        val sums = DoubleArray((w + 1) * h)
        for (y in 0 until h) { var a = 0.0; for (x in 0 until w) { a += src.data[y * w + x]; sums[y * (w + 1) + x + 1] = a } }
        Parallel.forRanges(h, minChunk = 8) { ya, yb ->
            for (y in ya until yb) {
                val acc = DoubleArray(w); val cnt = IntArray(w)
                for (k in half.indices) {
                    val yy = y + k - r
                    if (yy < 0 || yy >= h) continue
                    val e = half[k]; val row = yy * (w + 1)
                    for (x in 0 until w) {
                        val a = if (x - e < 0) 0 else x - e; val b = if (x + e + 1 > w) w else x + e + 1
                        acc[x] += sums[row + b] - sums[row + a]; cnt[x] += b - a
                    }
                }
                for (x in 0 until w) out.data[y * w + x] = (acc[x] / cnt[x]).toFloat()
            }
        }
        return out
    }
}
