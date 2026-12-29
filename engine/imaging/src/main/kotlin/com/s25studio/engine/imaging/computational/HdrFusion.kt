package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.Parallel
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
        /** Leaves out a frame where it disagrees with the reference by more than this many stops (moving things). */
        val ghostStops: Float = 0.6f,
    )

    /**
     * [normal] is the index of the frame at the normal exposure, or -1 if that isn't known. The merge then
     * never comes out darker than it, apart from the brightest parts it is there to bring back.
     */
    fun fuse(input: List<ArgbImage>, p: Params = Params(), normal: Int = -1): ArgbImage {
        require(input.isNotEmpty())
        if (input.size == 1) return input[0]
        val w = input[0].width; val h = input[0].height
        // What moved comes from the normal frame when it is known: a dark one would have to be lifted, noise and all.
        val ref = input[if (normal in input.indices) normal else input.size / 2]
        val frames = if (p.align) perFrame(input) { if (it === ref) it else Alignment.shift(it, Alignment.estimate(ref, it)) } else input

        val scale = p.proxyMaxDim.toFloat() / maxOf(w, h)
        val pw = maxOf(8, (w * scale).toInt()); val ph = maxOf(8, (h * scale).toInt())
        val proxies = perFrame(frames) { Px.resize(it, pw, ph) }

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
        val refIndex = frames.indexOf(ref)
        val motion = motionMasks(proxies, refIndex, p.ghostStops)
        // Smoothed widely, but not across strong edges: a plain blur carried the dark frames' weight from a
        // bright sky over the horizon, and the land under a low sun went black (simulated sunset, FavouritePhotosTest).
        val guide = Px.lumaPlane(proxies[refIndex])
        val norm = normalise(weights)
        val wBase = deghost(normalise(norm.map { wt -> Blur.guided(guide, wt, Blur.boxRadiusForSigma(baseSigma), EDGE_EPS).also { g -> for (i in g.data.indices) g.data[i] = g.data[i].coerceIn(0f, 1f) } }), motion, refIndex)
        val wDetail = deghost(normalise(weights.map { Blur.gaussianApprox(it, detailSigma) }), motion, refIndex)
        // Base layers (low-pass) per channel on proxies.
        val bases = proxies.map { pr ->
            Array(3) { ch ->
                val plane = FloatPlane(pw, ph, FloatArray(pw * ph) { ((pr.pixels[it] shr (16 - 8 * ch)) and 0xFF) * Px.INV255 })
                Blur.gaussianApprox(plane, baseSigma)
            }
        }

        val lift = if (normal in frames.indices) liftMap(proxies, bases, wBase, normal) else null
        val out = ArgbImage(w, h)
        val n = frames.size
        // The wide layers don't depend on the pixel, so they are summed once per proxy pixel instead of per pixel of the photo.
        val wide = Array(3) { c -> FloatPlane(pw, ph, FloatArray(pw * ph) { i -> var s = 0f; for (k in 0 until n) s += (wBase[k].data[i] - wDetail[k].data[i]) * bases[k][c].data[i]; s }) }
        Parallel.forRanges(h, minChunk = 32) { y0, y1 -> for (y in y0 until y1) {
            val py = (y + 0.5f) * ph / h - 0.5f
            for (x in 0 until w) {
                val px = (x + 0.5f) * pw / w - 0.5f
                var r = wide[0].sample(px, py); var g = wide[1].sample(px, py); var b = wide[2].sample(px, py)
                for (k in 0 until n) {
                    val wd = wDetail[k].sample(px, py) * Px.INV255
                    val pix = frames[k].pixels[y * w + x]
                    r += wd * Px.r(pix); g += wd * Px.g(pix); b += wd * Px.b(pix)
                }
                if (lift != null) {
                    val k = lift.sample(px, py)
                    // Never past white: a pixel near it moves only part of the way, so its detail stays.
                    val top = maxOf(r, g, b)
                    val kk = if (top * k > 0.98f) maxOf(1f, 0.98f / top.coerceAtLeast(0.01f)) else k
                    r *= kk; g *= kk; b *= kk
                }
                out.pixels[y * w + x] = Px.packF(255, r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            }
        } }
        return out
    }

    /** The share of [img] washed out to white, from a sparse grid. */
    fun washedOut(img: ArgbImage): Float {
        val step = maxOf(1, img.pixels.size / 40_000); var n = 0; var white = 0
        for (i in img.pixels.indices step step) { n++; if (Px.luma(img.pixels[i]) > 0.97f) white++ }
        return white.toFloat() / maxOf(1, n)
    }

    /** One frame per core: lining up and shrinking full-size frames takes about as long as the merge itself. */
    private fun perFrame(frames: List<ArgbImage>, f: (ArgbImage) -> ArgbImage): List<ArgbImage> {
        val out = arrayOfNulls<ArgbImage>(frames.size)
        Parallel.forEach(frames.size) { out[it] = f(frames[it]) }
        return out.map { it!! }
    }

    /** Brightness differences well above sqrt of this (about 0.06 of white) count as edges the weights stop at. */
    private const val EDGE_EPS = 0.004f

    /**
     * How much to brighten the merge, per proxy pixel, so that it is as bright as the normal frame in the
     * shadows and middle tones and only gives way in the brightest parts. Without it the wide, soft weights
     * of a bright sky reached over the horizon: the land under a low sun went black and the glow around the
     * sun turned grey (simulated sunset, FavouritePhotosTest).
     */
    private fun liftMap(proxies: List<ArgbImage>, bases: List<Array<FloatPlane>>, wBase: List<FloatPlane>, normal: Int): FloatPlane {
        val nl = Px.lumaPlane(proxies[normal])
        val pw = nl.width; val ph = nl.height
        val need = FloatPlane(pw, ph)
        for (i in need.data.indices) {
            var f = 0f
            for (k in proxies.indices) {
                val b = bases[k]
                val base = 0.2126f * b[0].data[i] + 0.7152f * b[1].data[i] + 0.0722f * b[2].data[i]
                f += wBase[k].data[i] * base + wBase[k].data[i] * (Px.luma(proxies[k].pixels[i]) - base)
            }
            val v = nl.data[i]
            // Shadows and middle tones: as bright as the normal frame. White: down to 84%, room for the sky's detail.
            val t = ((v - 0.55f) / 0.45f).coerceIn(0f, 1f)
            val want = v - 0.16f * t * t * (3 - 2 * t)
            need.data[i] = (want / maxOf(f, 0.02f)).coerceIn(1f, 3f)
        }
        // Smooth within areas, but not across the horizon: guided by the normal frame.
        return Blur.guided(nl, need, maxOf(4, pw / 40), 0.002f).also { m -> for (i in m.data.indices) m.data[i] = m.data[i].coerceIn(1f, 3f) }
    }

    /**
     * Per frame, where it shows something different from the reference frame (moving people, a TV
     * picture): 1 = moving, 0 = still. Frames are compared after matching their brightness, and only
     * where both are neither clipped nor near black. The reference frame's mask is all zero.
     */
    fun motionMasks(proxies: List<ArgbImage>, refIndex: Int, stops: Float): List<FloatPlane> {
        val ref = linLuma(proxies[refIndex])
        val pw = proxies[0].width; val ph = proxies[0].height; val rp = proxies[refIndex].pixels
        return proxies.mapIndexed { k, pr ->
            val m = FloatPlane(pw, ph)
            if (k == refIndex) return@mapIndexed m
            val f = linLuma(pr)
            // Exposure ratio from pixels both frames saw well: the middle one, which moving things hardly shift.
            val ratios = FloatArray(m.data.size); var seen = 0
            for (i in m.data.indices) if (valid(ref.data[i]) && valid(f.data[i])) ratios[seen++] = ref.data[i] / f.data[i]
            ratios.sort(0, seen)
            val gain = if (seen > 0) ratios[seen / 2] else 1f
            val thr = Math.pow(2.0, stops.toDouble()).toFloat()
            for (i in m.data.indices) {
                val a = ref.data[i]; val b = f.data[i] * gain
                if (!valid(f.data[i])) {
                    // Black where the reference is lit well enough for this frame to have seen it, or white where the
                    // reference is dark: another picture (a film on a screen), not a frame at its limit.
                    if (f.data[i] <= 0.003f && a < 0.9f && a > (0.003f + BLACK_MARGIN) * gain * thr) m.data[i] = 1f
                    if (f.data[i] >= 0.9f && a < 0.9f && 0.9f * gain > a * thr * 1.2f) m.data[i] = 1f
                    continue
                }
                // Where the reference is blown out (a bright window), a frame that shows something clearly
                // darker there saw something that moved (a car passing outside), not window detail: found by
                // the simulated backlit-room test, where it left a ghost of the car.
                // The same where only one colour is full (a red sun, a coloured sign): its true brightness is unknown.
                val full = maxOf(Px.r(rp[i]), Px.g(rp[i]), Px.b(rp[i])) >= 250
                if (full && a < 0.9f) { if (b < a / thr) m.data[i] = 1f; continue }
                if (a >= 0.9f) { if (b < 0.9f / thr) m.data[i] = 1f; continue }
                if (a <= 0.003f) { if (b > 0.003f * thr * 4f) m.data[i] = 1f; continue }
                val ratio = (maxOf(a, b) + 0.004f) / (minOf(a, b) + 0.004f)
                m.data[i] = ((ratio - 1f) / (thr - 1f) - 0.5f).coerceIn(0f, 1f) * 2f
            }
            // Most of what is lit disagrees: this frame shows another picture (a film on a screen). Its brightness and
            // its position can't be matched to the reference then, so none of it is used.
            var lit = 0; var off = 0
            for (i in m.data.indices) if (ref.data[i] > 0.01f) { lit++; if (m.data[i] > 0.5f) off++ }
            if (lit > 0 && off > lit * ANOTHER_PICTURE) { m.data.fill(1f); return@mapIndexed m }
            // Grow and soften so the edges of moving things are covered too.
            val grown = Blur.gaussianApprox(m, 2.5f)
            for (i in grown.data.indices) grown.data[i] = (grown.data[i] * 3f).coerceIn(0f, 1f)
            grown
        }
    }

    /** Share of the lit view that must disagree for a frame to be left out altogether. */
    private const val ANOTHER_PICTURE = 0.4f

    /** Linear light above black (0..1) that a frame surely shows. */
    private const val BLACK_MARGIN = 0.002f

    private fun valid(v: Float) = v > 0.003f && v < 0.9f

    private fun linLuma(img: ArgbImage) = FloatPlane(img.width, img.height, FloatArray(img.width * img.height) { i ->
        val p = img.pixels[i]
        0.2126f * Px.SRGB_TO_LINEAR[Px.r(p)] + 0.7152f * Px.SRGB_TO_LINEAR[Px.g(p)] + 0.0722f * Px.SRGB_TO_LINEAR[Px.b(p)]
    })

    /** Removes moving areas from the non-reference frames' weights; the reference fills them in. */
    private fun deghost(ws: List<FloatPlane>, motion: List<FloatPlane>, refIndex: Int): List<FloatPlane> {
        if (motion.all { mm -> mm.data.all { it == 0f } }) return ws
        val n = ws[0].data.size
        for (i in 0 until n) {
            var removed = 0f
            for (k in ws.indices) if (k != refIndex) {
                val cut = ws[k].data[i] * motion[k].data[i]
                ws[k].data[i] -= cut; removed += cut
            }
            ws[refIndex].data[i] += removed
        }
        return ws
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
