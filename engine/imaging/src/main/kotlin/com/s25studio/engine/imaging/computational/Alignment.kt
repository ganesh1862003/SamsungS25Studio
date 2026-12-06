package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px

/**
 * Global translation alignment using Median Threshold Bitmaps on an image pyramid (Ward, 2003).
 * MTB is exposure-invariant, so it aligns bracketed frames as well as same-exposure bursts.
 * Handles hand-shake translation; rotation is assumed small (OIS + short bursts).
 */
object Alignment {
    data class Offset(val dx: Int, val dy: Int)

    private class Level(val w: Int, val h: Int, val luma: ByteArray)

    private fun pyramid(img: ArgbImage, levels: Int, maxDim: Int = 1600): List<Level> {
        // Start from a proxy no larger than maxDim to bound cost; offsets are scaled back up.
        val base = run {
            var w = img.width; var h = img.height; var f = 1
            while (maxOf(w, h) > maxDim) { w /= 2; h /= 2; f *= 2 }
            val l = ByteArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                l[y * w + x] = (Px.luma(img.pixels[(y * f) * img.width + x * f]) * 255).toInt().toByte()
            }
            Level(w, h, l) to f
        }
        baseFactor = base.second
        val out = mutableListOf(base.first)
        repeat(levels - 1) {
            val p = out.last()
            val w = p.w / 2; val h = p.h / 2
            if (w < 16 || h < 16) return out
            val l = ByteArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val s = (p.luma[(2 * y) * p.w + 2 * x].toInt() and 0xFF) + (p.luma[(2 * y) * p.w + 2 * x + 1].toInt() and 0xFF) +
                    (p.luma[(2 * y + 1) * p.w + 2 * x].toInt() and 0xFF) + (p.luma[(2 * y + 1) * p.w + 2 * x + 1].toInt() and 0xFF)
                l[y * w + x] = (s / 4).toByte()
            }
            out += Level(w, h, l)
        }
        return out
    }

    private var baseFactor = 1

    private fun bitmaps(l: Level): Pair<BooleanArray, BooleanArray> {
        val hist = IntArray(256)
        for (b in l.luma) hist[b.toInt() and 0xFF]++
        var acc = 0; var median = 0
        while (median < 255 && acc + hist[median] < l.luma.size / 2) { acc += hist[median]; median++ }
        val thr = BooleanArray(l.luma.size) { (l.luma[it].toInt() and 0xFF) > median }
        val excl = BooleanArray(l.luma.size) { kotlin.math.abs((l.luma[it].toInt() and 0xFF) - median) > 4 }
        return thr to excl
    }

    /** Estimate the translation that maps [moving] onto [reference] (pixels at full resolution). */
    fun estimate(reference: ArgbImage, moving: ArgbImage, levels: Int = 6): Offset {
        val pr = pyramid(reference, levels)
        val factor = baseFactor
        val pm = pyramid(moving, levels)
        var dx = 0; var dy = 0
        for (lv in minOf(pr.size, pm.size) - 1 downTo 0) {
            dx *= 2; dy *= 2
            val (rt, re) = bitmaps(pr[lv]); val (mt, me) = bitmaps(pm[lv])
            val w = pr[lv].w; val h = pr[lv].h
            var best = Int.MAX_VALUE; var bx = dx; var by = dy
            for (oy in -1..1) for (ox in -1..1) {
                val cx = dx + ox; val cy = dy + oy
                var err = 0
                for (y in maxOf(0, -cy) until minOf(h, h - cy) step 2) {
                    val row = y * w; val mrow = (y + cy) * w
                    for (x in maxOf(0, -cx) until minOf(w, w - cx) step 2) {
                        val i = row + x; val j = mrow + x + cx
                        if (re[i] && me[j] && rt[i] != mt[j]) err++
                    }
                }
                if (err < best) { best = err; bx = cx; by = cy }
            }
            dx = bx; dy = by
        }
        return Offset(dx * factor, dy * factor)
    }

    /** Shift an image by an integer offset; uncovered pixels are copied from the nearest edge. */
    fun shift(img: ArgbImage, o: Offset): ArgbImage {
        if (o.dx == 0 && o.dy == 0) return img
        val w = img.width; val h = img.height
        val out = ArgbImage(w, h)
        for (y in 0 until h) {
            val sy = (y + o.dy).coerceIn(0, h - 1)
            for (x in 0 until w) out.pixels[y * w + x] = img.pixels[sy * w + (x + o.dx).coerceIn(0, w - 1)]
        }
        return out
    }

    /** Sharpness score (mean gradient energy on a proxy) used to pick the reference frame. */
    fun sharpness(img: ArgbImage): Double {
        val step = maxOf(1, img.width / 400)
        var s = 0.0; var n = 0
        for (y in step until img.height - step step step) for (x in step until img.width - step step step) {
            val c = Px.luma(img.pixels[y * img.width + x])
            val dx = Px.luma(img.pixels[y * img.width + x + step]) - c
            val dy = Px.luma(img.pixels[(y + step) * img.width + x]) - c
            s += dx * dx + dy * dy; n++
        }
        return if (n == 0) 0.0 else s / n
    }
}
