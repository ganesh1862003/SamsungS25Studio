package com.s25studio.engine.imaging

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Geometry: quarter turns, flip, straighten + keystone (single inverse-mapped resample), crop. */
object GeometryOps {

    fun apply(src: ArgbImage, g: Geometry): ArgbImage {
        var img = rotateQuarter(src, g.quarterTurns)
        if (g.flipHorizontal) img = flipH(img)
        if (g.straightenDeg != 0f || g.perspectiveVertical != 0f || g.perspectiveHorizontal != 0f) {
            img = warp(img, g.straightenDeg, g.perspectiveVertical, g.perspectiveHorizontal)
        }
        if (!g.crop.isFull) img = crop(img, g.crop)
        return img
    }

    fun rotateQuarter(src: ArgbImage, turns: Int): ArgbImage {
        val t = ((turns % 4) + 4) % 4
        if (t == 0) return src
        val w = src.width; val h = src.height
        return when (t) {
            1 -> ArgbImage(h, w).also { o -> for (y in 0 until h) for (x in 0 until w) o.pixels[x * h + (h - 1 - y)] = src.pixels[y * w + x] }
            2 -> ArgbImage(w, h, IntArray(w * h) { src.pixels[w * h - 1 - it] })
            else -> ArgbImage(h, w).also { o -> for (y in 0 until h) for (x in 0 until w) o.pixels[(w - 1 - x) * h + y] = src.pixels[y * w + x] }
        }
    }

    fun flipH(src: ArgbImage): ArgbImage {
        val w = src.width
        return ArgbImage(w, src.height, IntArray(w * src.height) { i -> val y = i / w; val x = i % w; src.pixels[y * w + (w - 1 - x)] })
    }

    fun crop(src: ArgbImage, r: NormRect): ArgbImage {
        val x0 = (r.left.coerceIn(0f, 1f) * src.width).toInt()
        val y0 = (r.top.coerceIn(0f, 1f) * src.height).toInt()
        val x1 = (r.right.coerceIn(0f, 1f) * src.width).toInt().coerceAtLeast(x0 + 1)
        val y1 = (r.bottom.coerceIn(0f, 1f) * src.height).toInt().coerceAtLeast(y0 + 1)
        val w = x1 - x0; val h = y1 - y0
        val out = ArgbImage(w, h)
        for (y in 0 until h) System.arraycopy(src.pixels, (y + y0) * src.width + x0, out.pixels, y * w, w)
        return out
    }

    /**
     * Maps an output point (normalised -1..1, aspect-corrected) to the source point.
     * Rotation by -angle followed by a projective keystone; [zoom] > 1 crops in to hide edges.
     */
    class InverseMap(val angleDeg: Float, val pv: Float, val ph: Float, val aspect: Float, var zoom: Float = 1f) {
        private val c = cos(Math.toRadians(-angleDeg.toDouble())).toFloat()
        private val s = sin(Math.toRadians(-angleDeg.toDouble())).toFloat()
        private val a = pv * 0.3f
        private val b = ph * 0.3f
        fun map(xn: Float, yn: Float, out: FloatArray) {
            // to aspect-correct space
            val x = xn * aspect / zoom; val y = yn / zoom
            val rx = c * x - s * y
            val ry = s * x + c * y
            val d = 1f + a * ry + b * rx
            out[0] = (rx / d) / aspect
            out[1] = ry / d
        }
    }

    /** Smallest zoom such that every output corner and edge midpoint maps inside the source. */
    fun autoZoom(m: InverseMap): Float {
        val pts = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f, 0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)
        val o = FloatArray(2)
        fun fits(z: Float): Boolean { m.zoom = z; return pts.all { (x, y) -> m.map(x, y, o); abs(o[0]) <= 1.0001f && abs(o[1]) <= 1.0001f } }
        var lo = 1f; var hi = 4f
        if (fits(1f)) return 1f
        repeat(24) { val mid = (lo + hi) / 2; if (fits(mid)) hi = mid else lo = mid }
        m.zoom = hi
        return hi
    }

    fun warp(src: ArgbImage, angleDeg: Float, pv: Float, ph: Float): ArgbImage {
        val w = src.width; val h = src.height
        val m = InverseMap(angleDeg, pv, ph, w.toFloat() / h)
        autoZoom(m)
        val out = ArgbImage(w, h)
        val o = FloatArray(2)
        for (y in 0 until h) {
            val yn = (y + 0.5f) / h * 2f - 1f
            for (x in 0 until w) {
                val xn = (x + 0.5f) / w * 2f - 1f
                m.map(xn, yn, o)
                out.pixels[y * w + x] = Px.sampleBilinear(src, (o[0] + 1f) / 2f * w - 0.5f, (o[1] + 1f) / 2f * h - 0.5f)
            }
        }
        return out
    }

    /**
     * Automatic straighten suggestion: dominant near-horizontal/vertical edge angle from gradient
     * orientation histogram (Hough-lite). Returns degrees to rotate, or 0 if no clear horizon.
     */
    fun estimateTilt(img: ArgbImage): Float {
        val small = if (img.width > 640) Pxs.fit(img, 640) else img
        val l = Px.lumaPlane(small)
        val bins = FloatArray(181) // -45..45 in 0.5° steps
        val w = l.width; val h = l.height
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val gx = l[x + 1, y] - l[x - 1, y]
            val gy = l[x, y + 1] - l[x, y - 1]
            val mag = sqrt(gx * gx + gy * gy)
            if (mag < 0.08f) continue
            // Edge direction is perpendicular to gradient.
            var ang = Math.toDegrees(kotlin.math.atan2(gy.toDouble(), gx.toDouble())).toFloat() + 90f
            ang = ((ang % 90f) + 90f) % 90f
            if (ang > 45f) ang -= 90f
            bins[((ang + 45f) * 2f).toInt().coerceIn(0, 180)] += mag
        }
        // Smooth and find peak excluding exactly-0 bias.
        val sm = FloatArray(181) { i -> (-2..2).sumOf { d -> bins[(i + d).coerceIn(0, 180)].toDouble() }.toFloat() }
        val peak = sm.indices.maxBy { sm[it] }
        val total = sm.sum().coerceAtLeast(1e-6f)
        if (sm[peak] / total < 0.03f) return 0f
        val angle = peak / 2f - 45f
        return if (abs(angle) > 10f) 0f else -angle
    }
}

internal object Pxs {
    fun fit(img: ArgbImage, maxDim: Int): ArgbImage {
        val s = maxDim.toFloat() / maxOf(img.width, img.height)
        return Px.resize(img, (img.width * s).toInt().coerceAtLeast(1), (img.height * s).toInt().coerceAtLeast(1))
    }
}

/** Spot healing with automatic source selection and colour matching. */
object Healing {
    fun apply(img: ArgbImage, spots: List<HealSpot>) {
        for (s in spots) heal(img, s)
    }

    private fun heal(img: ArgbImage, s: HealSpot) {
        val w = img.width; val h = img.height
        val cx = s.x * w; val cy = s.y * h
        val r = (s.radius * maxOf(w, h)).coerceAtLeast(2f)
        val (sx, sy) = if (s.sourceX != null && s.sourceY != null) s.sourceX * w to s.sourceY * h else autoSource(img, cx, cy, r)
        val dx = sx - cx; val dy = sy - cy
        // Colour match: mean difference on the ring just outside the spot.
        val tMean = ringMean(img, cx, cy, r * 1.15f, r * 1.4f)
        val sMean = ringMean(img, sx, sy, r * 1.15f, r * 1.4f)
        val off = FloatArray(3) { tMean[it] - sMean[it] }
        val x0 = (cx - r).toInt().coerceAtLeast(0); val x1 = (cx + r).toInt().coerceAtMost(w - 1)
        val y0 = (cy - r).toInt().coerceAtLeast(0); val y1 = (cy + r).toInt().coerceAtMost(h - 1)
        for (y in y0..y1) for (x in x0..x1) {
            val d = sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy)) / r
            if (d > 1f) continue
            val a = 1f - com.s25studio.engine.color.ColorMath.smoothstep(0.6f, 1f, d)
            val srcX = (x + dx).toInt().coerceIn(0, w - 1); val srcY = (y + dy).toInt().coerceIn(0, h - 1)
            val sp = img.pixels[srcY * w + srcX]; val tp = img.pixels[y * w + x]
            fun ch(sv: Int, tv: Int, o: Float) = (tv + (sv + o - tv) * a).toInt()
            img.pixels[y * w + x] = Px.pack(255, ch(Px.r(sp), Px.r(tp), off[0]), ch(Px.g(sp), Px.g(tp), off[1]), ch(Px.b(sp), Px.b(tp), off[2]))
        }
    }

    private fun ringMean(img: ArgbImage, cx: Float, cy: Float, r0: Float, r1: Float): FloatArray {
        var n = 0; val acc = FloatArray(3)
        val steps = 48
        for (i in 0 until steps) {
            val t = (i * 2.0 * Math.PI / steps)
            for (rr in listOf(r0, (r0 + r1) / 2, r1)) {
                val x = (cx + rr * cos(t)).toInt(); val y = (cy + rr * sin(t)).toInt()
                if (x !in 0 until img.width || y !in 0 until img.height) continue
                val p = img.pixels[y * img.width + x]
                acc[0] += Px.r(p).toFloat(); acc[1] += Px.g(p).toFloat(); acc[2] += Px.b(p).toFloat(); n++
            }
        }
        if (n == 0) return acc
        return FloatArray(3) { acc[it] / n }
    }

    /** Choose the neighbouring patch whose surroundings best match the spot's surroundings. */
    private fun autoSource(img: ArgbImage, cx: Float, cy: Float, r: Float): Pair<Float, Float> {
        val target = ringMean(img, cx, cy, r * 1.15f, r * 1.4f)
        var best = cx + 2.2f * r to cy
        var bestScore = Float.MAX_VALUE
        for (k in 0 until 12) {
            val t = k * Math.PI / 6
            for (dist in listOf(2.2f, 3f)) {
                val sx = (cx + dist * r * cos(t)).toFloat(); val sy = (cy + dist * r * sin(t)).toFloat()
                if (sx - r < 0 || sy - r < 0 || sx + r >= img.width || sy + r >= img.height) continue
                val m = ringMean(img, sx, sy, 0f, r)
                val score = abs(m[0] - target[0]) + abs(m[1] - target[1]) + abs(m[2] - target[2])
                if (score < bestScore) { bestScore = score; best = sx to sy }
            }
        }
        return best
    }
}
