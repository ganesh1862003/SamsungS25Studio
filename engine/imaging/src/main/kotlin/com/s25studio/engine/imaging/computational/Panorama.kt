package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

/**
 * Horizontal panorama stitcher. Frames are captured while panning; the gyroscope supplies each
 * frame's yaw, which gives an initial placement on a cylinder. Placement is refined by an SAD
 * search in the overlap, then frames are feather-blended.
 *
 * Limitations (documented): single row, horizontal sweeps only, no exposure-compensation between
 * frames beyond gain matching, parallax from close objects can cause seams.
 */
object Panorama {
    data class Frame(val image: ArgbImage, val yawRad: Float)

    fun stitch(frames: List<Frame>, horizontalFovRad: Float): ArgbImage {
        require(frames.isNotEmpty())
        val sorted = frames.sortedBy { it.yawRad }
        val w = sorted[0].image.width; val h = sorted[0].image.height
        val f = w / (2f * tan(horizontalFovRad / 2f))
        val cyl = sorted.map { toCylinder(it.image, f) }
        // Initial x positions from yaw, refined by local search.
        val xs = IntArray(sorted.size); val ys = IntArray(sorted.size)
        for (i in 1 until sorted.size) {
            val guess = xs[i - 1] + ((sorted[i].yawRad - sorted[i - 1].yawRad) * f).toInt()
            val (rx, ry) = refine(cyl[i - 1], cyl[i], guess - xs[i - 1], searchX = maxOf(16, w / 12), searchY = maxOf(8, h / 30))
            xs[i] = xs[i - 1] + rx; ys[i] = ys[i - 1] + ry
        }
        val minY = ys.min(); val maxY = ys.max()
        val outW = xs.last() + w
        val outH = h - (maxY - minY)
        require(outH > 0 && outW > 0) { "Panorama frames do not overlap vertically" }
        val accR = FloatArray(outW * outH); val accG = FloatArray(outW * outH); val accB = FloatArray(outW * outH); val accW = FloatArray(outW * outH)
        // Gain matching: scale each frame so its overlap brightness matches the previous frame.
        val gains = FloatArray(sorted.size) { 1f }
        for (i in 1 until sorted.size) {
            val ov = w - (xs[i] - xs[i - 1])
            if (ov > 8) {
                var a = 0.0; var b = 0.0
                for (y in h / 4 until 3 * h / 4 step 4) for (x in 0 until ov step 4) {
                    a += Px.luma(cyl[i - 1].pixels[y * w + (w - ov + x)]); b += Px.luma(cyl[i].pixels[y * w + x])
                }
                gains[i] = (gains[i - 1] * (a / b.coerceAtLeast(1e-3))).toFloat().coerceIn(0.7f, 1.4f)
            }
        }
        for (k in sorted.indices) {
            val img = cyl[k]
            val oy = ys[k] - minY
            for (y in 0 until outH) {
                val sy = y + (maxY - minY) - oy
                if (sy !in 0 until h) continue
                for (x in 0 until w) {
                    val p = img.pixels[sy * w + x]
                    if (Px.a(p) == 0) continue
                    val ox = xs[k] + x
                    // Feather weight: distance to frame's left/right edge.
                    val fw = minOf(x, w - 1 - x).toFloat() / (w / 2f) + 1e-3f
                    val i = y * outW + ox
                    accR[i] += Px.r(p) * gains[k] * fw; accG[i] += Px.g(p) * gains[k] * fw; accB[i] += Px.b(p) * gains[k] * fw; accW[i] += fw
                }
            }
        }
        val out = ArgbImage(outW, outH)
        for (i in out.pixels.indices) {
            val wt = accW[i]
            out.pixels[i] = if (wt <= 0f) 0xFF000000.toInt() else Px.pack(255, (accR[i] / wt).toInt(), (accG[i] / wt).toInt(), (accB[i] / wt).toInt())
        }
        return out
    }

    /** Cylindrical projection with focal length [f] in pixels. Pixels outside the source get alpha 0. */
    fun toCylinder(img: ArgbImage, f: Float): ArgbImage {
        val w = img.width; val h = img.height
        val cx = w / 2f; val cy = h / 2f
        val out = ArgbImage(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val theta = (x - cx) / f
            val hh = (y - cy) / f
            val sx = f * tan(theta) + cx
            val sy = hh * f / kotlin.math.cos(theta) + cy
            out.pixels[y * w + x] = if (sx < 0 || sy < 0 || sx > w - 1 || sy > h - 1) 0 else Px.sampleBilinear(img, sx, sy)
        }
        return out
    }

    private fun refine(a: ArgbImage, b: ArgbImage, guessDx: Int, searchX: Int, searchY: Int): Pair<Int, Int> {
        val w = a.width; val h = a.height
        val step = maxOf(2, w / 200)
        var best = Double.MAX_VALUE; var bx = guessDx; var by = 0
        for (dy in -searchY..searchY step maxOf(1, searchY / 8)) for (dx in (guessDx - searchX)..(guessDx + searchX) step maxOf(1, step / 2)) {
            if (dx <= 0 || dx >= w) continue
            var sad = 0.0; var n = 0
            for (y in maxOf(0, dy) + h / 8 until minOf(h, h + dy) - h / 8 step step) {
                for (x in dx until w step step) {
                    val pa = a.pixels[y * w + x]; val pb = b.pixels[(y - dy) * w + (x - dx)]
                    if (Px.a(pa) == 0 || Px.a(pb) == 0) continue
                    sad += abs(Px.luma(pa) - Px.luma(pb)); n++
                }
            }
            if (n > 50) { val s = sad / n; if (s < best) { best = s; bx = dx; by = dy } }
        }
        return bx to by
    }

    fun horizontalFov(focalMm: Float, sensorWidthMm: Float): Float = 2f * atan(sensorWidthMm / (2f * focalMm))
}
