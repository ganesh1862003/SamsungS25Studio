package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Blur
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.Px
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Exposure fusion for HDR mode: two-scale variant of Mertens et al. (2007).
 *
 * Each bracketed frame gets a quality weight (well-exposedness x local contrast x saturation).
 * Weights and the low-frequency "base" layers are computed on proxies; the base layer is blended
 * with heavily smoothed weights (no halos), the detail layer with lightly smoothed weights (keeps
 * texture from the best-exposed frame). Works directly on display-referred JPEG/YUV frames and needs
 * no camera response calibration.
 */
object HdrFusion {
    data class Params(
        val wellExposedSigma: Float = 0.2f,
        val contrastWeight: Float = 1f,
        val saturationWeight: Float = 1f,
        val proxyMaxDim: Int = 512,
        val align: Boolean = true,
    )

    fun fuse(input: List<ArgbImage>, p: Params = Params()): ArgbImage {
        require(input.isNotEmpty())
        if (input.size == 1) return input[0]
        val w = input[0].width; val h = input[0].height
        val ref = input[input.size / 2]
        val frames = if (p.align) input.map { if (it === ref) it else Alignment.shift(it, Alignment.estimate(ref, it)) } else input

        val scale = p.proxyMaxDim.toFloat() / maxOf(w, h)
        val pw = maxOf(8, (w * scale).toInt()); val ph = maxOf(8, (h * scale).toInt())
        val proxies = frames.map { Px.resize(it, pw, ph) }

        // Quality weights on proxies.
        val weights = proxies.map { pr ->
            val l = Px.lumaPlane(pr)
            val wt = FloatPlane(pw, ph)
            for (y in 0 until ph) for (x in 0 until pw) {
                val i = y * pw + x
                val c = l.data[i]
                val lap = if (x in 1 until pw - 1 && y in 1 until ph - 1)
                    abs(4 * c - l.data[i - 1] - l.data[i + 1] - l.data[i - pw] - l.data[i + pw]) else 0f
                val px = pr.pixels[i]
                val r = Px.r(px) * Px.INV255; val g = Px.g(px) * Px.INV255; val b = Px.b(px) * Px.INV255
                val mu = (r + g + b) / 3f
                val sat = sqrt(((r - mu) * (r - mu) + (g - mu) * (g - mu) + (b - mu) * (b - mu)) / 3f)
                fun we(v: Float) = exp(-((v - 0.5f) * (v - 0.5f)) / (2 * p.wellExposedSigma * p.wellExposedSigma))
                val wellExposed = we(r) * we(g) * we(b)
                wt.data[i] = 1e-6f + wellExposed * (1f + p.contrastWeight * lap * 8f) * (1f + p.saturationWeight * sat * 2f)
            }
            wt
        }
        val baseSigma = maxOf(pw, ph) * 0.04f
        val detailSigma = 1.5f
        val wBase = normalise(weights.map { Blur.gaussianApprox(it, baseSigma) })
        val wDetail = normalise(weights.map { Blur.gaussianApprox(it, detailSigma) })
        // Base layers (low-pass) per channel on proxies.
        val bases = proxies.map { pr ->
            Array(3) { ch ->
                val plane = FloatPlane(pw, ph, FloatArray(pw * ph) { ((pr.pixels[it] shr (16 - 8 * ch)) and 0xFF) * Px.INV255 })
                Blur.gaussianApprox(plane, baseSigma)
            }
        }

        val out = ArgbImage(w, h)
        val n = frames.size
        for (y in 0 until h) {
            val py = (y + 0.5f) * ph / h - 0.5f
            for (x in 0 until w) {
                val px = (x + 0.5f) * pw / w - 0.5f
                var r = 0f; var g = 0f; var b = 0f
                for (k in 0 until n) {
                    val wb = wBase[k].sample(px, py)
                    val wd = wDetail[k].sample(px, py)
                    val pix = frames[k].pixels[y * w + x]
                    val br = bases[k][0].sample(px, py); val bg = bases[k][1].sample(px, py); val bb = bases[k][2].sample(px, py)
                    r += wb * br + wd * (Px.r(pix) * Px.INV255 - br)
                    g += wb * bg + wd * (Px.g(pix) * Px.INV255 - bg)
                    b += wb * bb + wd * (Px.b(pix) * Px.INV255 - bb)
                }
                out.pixels[y * w + x] = Px.packF(255, r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            }
        }
        return out
    }

    private fun normalise(ws: List<FloatPlane>): List<FloatPlane> {
        val n = ws[0].data.size
        val out = ws.map { FloatPlane(it.width, it.height) }
        for (i in 0 until n) {
            var s = 0f
            for (w in ws) s += w.data[i]
            val inv = if (s > 0f) 1f / s else 1f / ws.size
            for (k in ws.indices) out[k].data[i] = if (s > 0f) ws[k].data[i] * inv else inv
        }
        return out
    }
}
