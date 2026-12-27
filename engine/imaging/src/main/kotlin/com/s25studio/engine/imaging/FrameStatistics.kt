package com.s25studio.engine.imaging

import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.LightSpot
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Measures real pixel statistics from camera frames for the histogram, exposure warnings and
 * Smart Director. Works on a subsampled luma grid so it costs well under 1 ms per frame.
 *
 * Stateful: keeps the previous frame's grid to measure scene motion. Not thread safe.
 */
class FrameStatistics(private val gridWidth: Int = 160) {
    private var previous: FloatArray? = null
    private var prevW = 0
    private var prevH = 0

    /**
     * Analyse a luma plane (e.g. the Y plane of YUV_420_888).
     * @param rgbMean optional mean colour (0..1 sRGB) when chroma has been sampled.
     */
    fun analyzeLuma(
        y: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int = 1,
        rgbMean: FloatArray? = null, rotationDegrees: Int = 0,
    ): FrameStats {
        val step = maxOf(1, width / gridWidth)
        val gw = width / step
        val gh = height / step
        val grid = FloatArray(gw * gh)
        for (gy in 0 until gh) {
            val row = gy * step * rowStride
            for (gx in 0 until gw) {
                grid[gy * gw + gx] = (y[row + gx * step * pixelStride].toInt() and 0xFF) / 255f
            }
        }
        val (rw, rh, rotated) = rotate(grid, gw, gh, rotationDegrees)
        return analyzeGrid(rotated, rw, rh, rgbMean)
    }

    fun analyzeArgb(img: ArgbImage): FrameStats {
        val step = maxOf(1, img.width / gridWidth)
        val gw = img.width / step; val gh = img.height / step
        val grid = FloatArray(gw * gh)
        var sr = 0.0; var sg = 0.0; var sb = 0.0
        for (gy in 0 until gh) for (gx in 0 until gw) {
            val p = img.pixels[gy * step * img.width + gx * step]
            grid[gy * gw + gx] = Px.luma(p)
            sr += Px.r(p); sg += Px.g(p); sb += Px.b(p)
        }
        val n = (gw * gh * 255.0)
        return analyzeGrid(grid, gw, gh, floatArrayOf((sr / n).toFloat(), (sg / n).toFloat(), (sb / n).toFloat()))
    }

    private fun rotate(g: FloatArray, w: Int, h: Int, deg: Int): Triple<Int, Int, FloatArray> = when ((deg % 360 + 360) % 360) {
        90 -> Triple(h, w, FloatArray(w * h) { i -> val x = i % h; val y = i / h; g[(h - 1 - x) * w + y] })
        180 -> Triple(w, h, FloatArray(w * h) { i -> g[w * h - 1 - i] })
        270 -> Triple(h, w, FloatArray(w * h) { i -> val x = i % h; val y = i / h; g[x * w + (w - 1 - y)] })
        else -> Triple(w, h, g)
    }

    fun analyzeGrid(grid: FloatArray, w: Int, h: Int, rgbMean: FloatArray?): FrameStats {
        val n = grid.size
        val hist = FloatArray(64)
        var sum = 0.0
        var hiClip = 0; var loClip = 0
        for (v in grid) {
            sum += v
            hist[(v * 63.999f).toInt().coerceIn(0, 63)] += 1f
            if (v >= 0.98f) hiClip++
            if (v <= 0.02f) loClip++
        }
        for (i in hist.indices) hist[i] /= n
        val sorted = grid.copyOf().also { it.sort() }
        fun pct(p: Float) = sorted[((n - 1) * p).toInt()]

        // Sharpness: mean gradient magnitude (Tenengrad-style) normalised by contrast.
        var grad = 0.0
        // Noise: Immerkaer's fast noise variance estimator.
        var lap = 0.0
        for (yy in 1 until h - 1) for (xx in 1 until w - 1) {
            val i = yy * w + xx
            val gx = grid[i + 1] - grid[i - 1]
            val gy = grid[i + w] - grid[i - w]
            grad += sqrt((gx * gx + gy * gy).toDouble())
            val l = grid[i - w - 1] - 2 * grid[i - w] + grid[i - w + 1] - 2 * grid[i - 1] + 4 * grid[i] -
                2 * grid[i + 1] + grid[i + w - 1] - 2 * grid[i + w] + grid[i + w + 1]
            lap += abs(l)
        }
        val inner = ((w - 2) * (h - 2)).coerceAtLeast(1)
        val contrast = (pct(0.95f) - pct(0.05f)).coerceAtLeast(0.05f)
        val sharpness = ((grad / inner) / contrast * 4.0).toFloat().coerceIn(0f, 1f)
        val noiseSigma = (sqrt(Math.PI / 2) * lap / (6.0 * inner)).toFloat()

        // Centre vs surround (backlight), top vs bottom (sky).
        var cSum = 0.0; var cN = 0; var sSum = 0.0; var sN = 0; var tSum = 0.0; var tN = 0; var bSum = 0.0; var bN = 0
        for (yy in 0 until h) for (xx in 0 until w) {
            val v = grid[yy * w + xx]
            val cx = xx.toFloat() / w - 0.5f; val cy = yy.toFloat() / h - 0.5f
            if (abs(cx) < 0.2f && abs(cy) < 0.2f) { cSum += v; cN++ } else { sSum += v; sN++ }
            if (yy < h / 3) { tSum += v; tN++ } else if (yy >= 2 * h / 3) { bSum += v; bN++ }
        }
        val center = (cSum / cN.coerceAtLeast(1)).toFloat().coerceAtLeast(0.01f)
        val surround = (sSum / sN.coerceAtLeast(1)).toFloat()
        val top = (tSum / tN.coerceAtLeast(1)).toFloat()
        val bottom = (bSum / bN.coerceAtLeast(1)).toFloat().coerceAtLeast(0.01f)

        // Motion: mean absolute difference vs previous grid (same geometry only).
        val prev = previous
        val diff = if (prev != null && prevW == w && prevH == h) {
            var d = 0.0
            for (i in 0 until n) d += abs(grid[i] - prev[i])
            (d / n).toFloat()
        } else 0f
        previous = grid.copyOf(); prevW = w; prevH = h

        // Bright spot: where the blown-out pixels are, how big, and how much glow surrounds them.
        var bx0 = w; var by0 = h; var bx1 = -1; var by1 = -1; var sxSum = 0.0; var sySum = 0.0; var cnt = 0
        for (yy in 0 until h) for (xx in 0 until w) if (grid[yy * w + xx] >= 0.98f) {
            cnt++; sxSum += xx; sySum += yy
            if (xx < bx0) bx0 = xx; if (xx > bx1) bx1 = xx; if (yy < by0) by0 = yy; if (yy > by1) by1 = yy
        }
        var spotX = -1f; var spotY = -1f; var spotBox = 0f; var glow = 0f
        val median = pct(0.5f)
        if (cnt > 0) {
            val cx = (sxSum / cnt).toFloat(); val cy = (sySum / cnt).toFloat()
            spotX = (cx + 0.5f) / w; spotY = (cy + 0.5f) / h
            spotBox = ((bx1 - bx0 + 1) * (by1 - by0 + 1)).toFloat() / n
            val r = maxOf(1f, maxOf(bx1 - bx0 + 1, by1 - by0 + 1) / 2f)
            var lit = 0; var ring = 0
            val thr = minOf(0.95f, median + 0.18f)
            for (yy in maxOf(0, (cy - 4 * r).toInt()) until minOf(h, (cy + 4 * r).toInt() + 1))
                for (xx in maxOf(0, (cx - 4 * r).toInt()) until minOf(w, (cx + 4 * r).toInt() + 1)) {
                    val d = kotlin.math.hypot((xx - cx).toDouble(), (yy - cy).toDouble())
                    if (d < 1.5 * r || d > 4 * r) continue
                    ring++; if (grid[yy * w + xx] > thr) lit++
                }
            glow = if (ring > 0) lit.toFloat() / ring else 0f
        }
        // Edge glare: near-white pixels crowding one border.
        val band = maxOf(1, (minOf(w, h) * 0.08f).toInt())
        fun share(x0: Int, x1: Int, y0: Int, y1: Int): Float {
            var c = 0; var t = 0
            for (yy in y0 until y1) for (xx in x0 until x1) { t++; if (grid[yy * w + xx] >= 0.92f) c++ }
            return if (t == 0) 0f else c.toFloat() / t
        }
        val sides = listOf("left" to share(0, band, 0, h), "right" to share(w - band, w, 0, h), "top" to share(0, w, 0, band), "bottom" to share(0, w, h - band, h))
        val worst = sides.maxBy { it.second }

        val mean = (sum / n).toFloat()
        return FrameStats(
            meanLuma = mean, histogram = hist.toList(),
            highlightClipFraction = hiClip.toFloat() / n, shadowClipFraction = loClip.toFloat() / n,
            p05 = pct(0.05f), p50 = pct(0.5f), p95 = pct(0.95f),
            sharpness = sharpness, noiseSigma = noiseSigma,
            meanR = rgbMean?.get(0) ?: mean, meanG = rgbMean?.get(1) ?: mean, meanB = rgbMean?.get(2) ?: mean,
            surroundToCenterRatio = surround / center, topToBottomRatio = top / bottom,
            frameDifference = diff,
            brightSpotX = spotX, brightSpotY = spotY, brightSpotBox = spotBox, glow = glow,
            edgeGlare = worst.second, glareSide = if (worst.second > 0f) worst.first else "",
            spots = if (median < 0.62f) spots(grid, w, h, median) else emptyList(),
        )
    }

    /**
     * Compact lights alone in the dark. A low moon in haze is orange and no brighter than a lit wall (S25, 27 Dec:
     * 9 stops under a high one), so looking for blown-out pixels missed it. Each brightness step above the
     * view's median is searched for shapes with a dark ring around them; the step nearest half way between
     * light and surround gives the size.
     */
    private fun spots(grid: FloatArray, w: Int, h: Int, median: Float): List<LightSpot> {
        val long = maxOf(w, h); val maxSide = (long * 0.3f).toInt()
        val found = ArrayList<Pair<LightSpot, Float>>()
        val stack = IntArray(w * h)
        // The last step is for a sun or moon washed out in a glow that is itself bright.
        for (thr in SPOT_STEPS.map { median + it }.filter { it < 0.9f } + 0.93f) {
            val seen = BooleanArray(w * h)
            for (i0 in grid.indices) if (!seen[i0] && grid[i0] >= thr) {
                var sp = 0; stack[sp++] = i0; seen[i0] = true
                var n = 0; var x0 = w; var x1 = -1; var y0 = h; var y1 = -1; var sx = 0f; var sy = 0f; var peak = 0f; var sum = 0f
                while (sp > 0) {
                    val i = stack[--sp]; val x = i % w; val y = i / w; val v = grid[i]
                    n++; sx += x; sy += y; sum += v; if (v > peak) peak = v
                    if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                    // Reaching over one cell: a thin crescent breaks up on this grid.
                    for (oy in -2..2) for (ox in -2..2) { val nx = x + ox; val ny = y + oy
                        if (nx in 0 until w && ny in 0 until h) { val j = ny * w + nx; if (!seen[j] && grid[j] >= thr) { seen[j] = true; stack[sp++] = j } } }
                }
                val bw = x1 - x0 + 1; val bh = y1 - y0 + 1; val side = maxOf(bw, bh)
                if (n < 3 || side > maxSide || side > minOf(bw, bh) * 5 || n < bw * bh * 0.1f) continue
                if (x0 == 0 || y0 == 0 || x1 == w - 1 || y1 == h - 1) continue
                // The ring starts one cell out, past the blurred edge.
                val reach = side + 1; var ring = 0; var lit = 0; var ringSum = 0f; var ringSq = 0f
                for (y in maxOf(0, y0 - reach)..minOf(h - 1, y1 + reach)) for (x in maxOf(0, x0 - reach)..minOf(w - 1, x1 + reach)) {
                    if (x in x0 - 1..x1 + 1 && y in y0 - 1..y1 + 1) continue
                    ring++; ringSum += grid[y * w + x]; ringSq += grid[y * w + x] * grid[y * w + x]; if (grid[y * w + x] >= thr) lit++
                }
                val around = ringSum / maxOf(1, ring); val level = sum / n
                val clutter = sqrt(maxOf(0f, ringSq / maxOf(1, ring) - around * around)); val step = level - around
                // By day the moon is only a little paler than the sky, so the sky has to be that much smoother.
                if (lit > ring * 0.05f || !(step >= 0.15f || (step >= 0.04f && clutter < step * 0.4f))) continue
                val spot = LightSpot((sx / n + 0.5f) / w, (sy / n + 0.5f) / h, side.toFloat() / long, level, peak, around, clutter)
                val off = abs(thr - (around + peak) / 2)
                val same = found.indexOfFirst { abs(it.first.x - spot.x) * w < side && abs(it.first.y - spot.y) * h < side }
                if (same < 0) found += spot to off else if (off < found[same].second) found[same] = spot to off
            }
        }
        return found.map { it.first }.sortedBy { it.clutter }.take(MAX_SPOTS)
    }

    private companion object {
        val SPOT_STEPS = floatArrayOf(0.03f, 0.06f, 0.12f, 0.2f, 0.3f, 0.42f, 0.55f, 0.7f)
        const val MAX_SPOTS = 24
    }

    fun reset() { previous = null }
}
