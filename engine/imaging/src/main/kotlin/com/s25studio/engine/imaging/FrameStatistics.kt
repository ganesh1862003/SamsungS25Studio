package com.s25studio.engine.imaging

import com.s25studio.core.model.FrameStats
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

        val mean = (sum / n).toFloat()
        return FrameStats(
            meanLuma = mean, histogram = hist.toList(),
            highlightClipFraction = hiClip.toFloat() / n, shadowClipFraction = loClip.toFloat() / n,
            p05 = pct(0.05f), p50 = pct(0.5f), p95 = pct(0.95f),
            sharpness = sharpness, noiseSigma = noiseSigma,
            meanR = rgbMean?.get(0) ?: mean, meanG = rgbMean?.get(1) ?: mean, meanB = rgbMean?.get(2) ?: mean,
            surroundToCenterRatio = surround / center, topToBottomRatio = top / bottom,
            frameDifference = diff,
        )
    }

    fun reset() { previous = null }
}
