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

    private fun pyramid(img: ArgbImage, levels: Int, maxDim: Int = 1600): Pair<List<Level>, Int> {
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
        val out = mutableListOf(base.first)
        repeat(levels - 1) {
            val p = out.last()
            val w = p.w / 2; val h = p.h / 2
            if (w < 16 || h < 16) return out to base.second
            val l = ByteArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val s = (p.luma[(2 * y) * p.w + 2 * x].toInt() and 0xFF) + (p.luma[(2 * y) * p.w + 2 * x + 1].toInt() and 0xFF) +
                    (p.luma[(2 * y + 1) * p.w + 2 * x].toInt() and 0xFF) + (p.luma[(2 * y + 1) * p.w + 2 * x + 1].toInt() and 0xFF)
                l[y * w + x] = (s / 4).toByte()
            }
            out += Level(w, h, l)
        }
        return out to base.second
    }

    private fun bitmaps(l: Level): Pair<BooleanArray, BooleanArray> {
        val hist = IntArray(256)
        for (b in l.luma) hist[b.toInt() and 0xFF]++
        var acc = 0; var median = 0
        while (median < 255 && acc + hist[median] < l.luma.size / 2) { acc += hist[median]; median++ }
        val thr = BooleanArray(l.luma.size) { (l.luma[it].toInt() and 0xFF) > median }
        val excl = BooleanArray(l.luma.size) { kotlin.math.abs((l.luma[it].toInt() and 0xFF) - median) > 4 }
        return thr to excl
    }

    /**
     * The translation that maps [moving] onto [reference] (pixels at full resolution).
     *
     * The bitmap search alone is not safe: in a smooth sky or a dark night its bitmaps hold only noise, and
     * it returned shifts of tens of pixels for frames that had not moved at all, which drew the sun twice in
     * a merged sunset (simulated S25 frames, FavouritePhotosTest). So its answer is only a candidate. It is
     * compared with "not moved" by how well the edges of the two frames line up, and must win clearly.
     * The winner is then refined on the sharpest patches at full resolution, because the search works on a
     * reduced picture and can only answer in steps of 2 to 4 pixels for a 12 MP photo.
     */
    fun estimate(reference: ArgbImage, moving: ArgbImage, levels: Int = 6): Offset {
        val rough = bitmapEstimate(reference, moving, levels)
        val patches = sharpPatches(reference)
        if (patches.isEmpty()) return Offset(0, 0)
        val still = edgeMatch(reference, moving, patches, 0, 0)
        var best = Offset(0, 0); var bestScore = still + MIN_BETTER
        val step = maxOf(1, maxOf(reference.width, reference.height) / 1600)
        for (start in listOf(Offset(0, 0), rough, edgeSearch(reference, moving)).distinct()) {
            var o = start; var sc = edgeMatch(reference, moving, patches, o.dx, o.dy)
            var st = step * 2
            while (st >= 1) {
                var moved = true; var guard = 0
                while (moved && guard++ < 6) {
                    moved = false
                    val c = o
                    for (oy in -1..1) for (ox in -1..1) if (ox != 0 || oy != 0) {
                        val v = edgeMatch(reference, moving, patches, c.dx + ox * st, c.dy + oy * st)
                        if (v > sc) { sc = v; o = Offset(c.dx + ox * st, c.dy + oy * st); moved = true }
                    }
                }
                st /= 2
            }
            if (sc > bestScore) { bestScore = sc; best = o }
        }
        return best
    }

    /**
     * A second candidate, for frames whose only detail is a horizon or a cloud: the edges themselves, matched
     * at every shift of up to 7% on a small, averaged copy (which takes the noise out), then on a larger one.
     */
    private fun edgeSearch(reference: ArgbImage, moving: ArgbImage): Offset {
        val long = maxOf(reference.width, reference.height)
        val f1 = maxOf(1, long / 256); val f2 = maxOf(1, long / 1024)
        val r1 = shrink(reference, f1); val m1 = shrink(moving, f1)
        val p1 = sharpPatches(r1)
        if (p1.isEmpty()) return Offset(0, 0)
        val reach = maxOf(r1.width, r1.height) * 7 / 100
        var at = bestOf(r1, m1, p1, Offset(0, 0), reach)
        if (f2 < f1) {
            val r2 = shrink(reference, f2); val m2 = shrink(moving, f2)
            at = bestOf(r2, m2, sharpPatches(r2), Offset(at.dx * f1 / f2, at.dy * f1 / f2), 4)
            return Offset(at.dx * f2, at.dy * f2)
        }
        return Offset(at.dx * f1, at.dy * f1)
    }

    private fun bestOf(r: ArgbImage, m: ArgbImage, patches: IntArray, c: Offset, reach: Int): Offset {
        var best = c; var score = Double.NEGATIVE_INFINITY
        for (oy in -reach..reach) for (ox in -reach..reach) {
            val v = edgeMatch(r, m, patches, c.dx + ox, c.dy + oy)
            if (v > score) { score = v; best = Offset(c.dx + ox, c.dy + oy) }
        }
        return best
    }

    private fun shrink(img: ArgbImage, f: Int): ArgbImage {
        if (f <= 1) return img
        val w = img.width / f; val h = img.height / f; val n = f * f
        val out = ArgbImage(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for (yy in y * f until (y + 1) * f) for (xx in x * f until (x + 1) * f) { val p = img.pixels[yy * img.width + xx]; r += Px.r(p); g += Px.g(p); b += Px.b(p) }
            out.pixels[y * w + x] = Px.pack(255, r / n, g / n, b / n)
        }
        return out
    }

    /** How much better than "not moved" a shift must line the edges up before it is believed. */
    private const val MIN_BETTER = 0.02
    private const val PATCH = 48

    /** Up to 60 patches with the strongest edges, spread over the frame (at most one per grid cell). */
    private fun sharpPatches(img: ArgbImage): IntArray {
        val w = img.width; val h = img.height; val p = minOf(PATCH, w / 8, h / 8).coerceAtLeast(8)
        val cols = (w / p).coerceAtMost(40); val rows = (h / p).coerceAtMost(30)
        val found = ArrayList<Pair<Double, Int>>()
        for (cy in 0 until rows) for (cx in 0 until cols) {
            val x0 = (cx * (w - p).toLong() / maxOf(1, cols - 1)).toInt(); val y0 = (cy * (h - p).toLong() / maxOf(1, rows - 1)).toInt()
            var e = 0.0; var n = 0
            var y = y0 + 2
            while (y < y0 + p - 2) { var x = x0 + 2
                while (x < x0 + p - 2) {
                    // Differences of 2-pixel sums, so that sensor noise counts less than real edges.
                    val gx = pair(img, x + 1, y) - pair(img, x - 2, y); val gy = pair(img, x, y + 1) - pair(img, x, y - 2)
                    e += (gx * gx + gy * gy).toDouble(); n++; x += 3 }
                y += 3 }
            if (n > 0) found += (e / n) to (y0 * w + x0)
        }
        found.sortByDescending { it.first }
        return found.take(60).filter { it.first > 0.0 }.map { it.second }.toIntArray()
    }

    private fun pair(img: ArgbImage, x: Int, y: Int): Int {
        val i = y * img.width + x; val a = img.pixels[i]; val b = img.pixels[i + 1]
        return Px.r(a) + 2 * Px.g(a) + Px.b(a) + Px.r(b) + 2 * Px.g(b) + Px.b(b)
    }

    /**
     * How well the edges line up at this shift: normalised correlation (-1..1) of the brightness slopes in
     * [patches]. A different exposure only scales the slopes, which the normalisation takes out.
     */
    private fun edgeMatch(r: ArgbImage, m: ArgbImage, patches: IntArray, dx: Int, dy: Int): Double {
        val w = r.width; val h = r.height; val p = minOf(PATCH, w / 8, h / 8).coerceAtLeast(8)
        var rm = 0.0; var rr = 0.0; var mm = 0.0
        for (at in patches) {
            val x0 = at % w; val y0 = at / w
            var y = y0 + 2
            while (y < y0 + p - 2) {
                val sy = y + dy
                if (sy in 2 until h - 2) { var x = x0 + 2
                    while (x < x0 + p - 2) {
                        val sx = x + dx
                        if (sx in 2 until w - 3) {
                            val ax = pair(r, x + 1, y) - pair(r, x - 2, y); val ay = pair(r, x, y + 1) - pair(r, x, y - 2)
                            val bx = pair(m, sx + 1, sy) - pair(m, sx - 2, sy); val by = pair(m, sx, sy + 1) - pair(m, sx, sy - 2)
                            rm += (ax * bx + ay * by).toDouble(); rr += (ax * ax + ay * ay).toDouble(); mm += (bx * bx + by * by).toDouble()
                        }
                        x += 2 } }
                y += 2 }
        }
        return if (rr <= 0.0 || mm <= 0.0) 0.0 else rm / kotlin.math.sqrt(rr * mm)
    }

    private fun bitmapEstimate(reference: ArgbImage, moving: ArgbImage, levels: Int): Offset {
        val (pr, factor) = pyramid(reference, levels)
        val (pm, _) = pyramid(moving, levels)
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
