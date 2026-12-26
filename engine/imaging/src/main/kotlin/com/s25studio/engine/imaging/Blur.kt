package com.s25studio.engine.imaging

/** Fast separable blurs on float planes (running-sum box filter, O(1) per pixel regardless of radius). */
object Blur {
    fun box(src: FloatPlane, radius: Int, out: FloatPlane = FloatPlane(src.width, src.height)): FloatPlane {
        if (radius <= 0) { src.data.copyInto(out.data); return out }
        val tmp = FloatArray(src.data.size)
        horizontal(src.data, tmp, src.width, src.height, radius)
        vertical(tmp, out.data, src.width, src.height, radius)
        return out
    }

    /** Three box passes approximate a Gaussian with sigma ~= radius * 0.9 (central limit). */
    fun gaussianApprox(src: FloatPlane, sigma: Float): FloatPlane {
        if (sigma < 0.5f) return src.copy()
        val r = boxRadiusForSigma(sigma)
        var a = box(src, r)
        a = box(a, r)
        return box(a, r)
    }

    fun boxRadiusForSigma(sigma: Float): Int {
        // For n=3 passes of width w: sigma^2 = n (w^2 - 1) / 12
        val w = kotlin.math.sqrt(12f * sigma * sigma / 3f + 1f)
        return ((w - 1f) / 2f).toInt().coerceAtLeast(1)
    }

    /** Pixels of support needed on each side for [gaussianApprox] with [sigma]. */
    fun reach(sigma: Float): Int = if (sigma < 0.5f) 0 else boxRadiusForSigma(sigma) * 3 + 1

    private fun horizontal(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val inv = 1f / (2 * r + 1)
        for (y in 0 until h) {
            val row = y * w
            var acc = 0f
            for (i in -r..r) acc += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = acc * inv
                val add = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val sub = src[row + (x - r).coerceAtLeast(0)]
                acc += add - sub
            }
        }
    }

    private fun vertical(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val inv = 1f / (2 * r + 1)
        val acc = FloatArray(w)
        for (i in -r..r) { val row = i.coerceIn(0, h - 1) * w; for (x in 0 until w) acc[x] += src[row + x] }
        for (y in 0 until h) {
            val row = y * w
            val addRow = (y + r + 1).coerceAtMost(h - 1) * w
            val subRow = (y - r).coerceAtLeast(0) * w
            for (x in 0 until w) {
                dst[row + x] = acc[x] * inv
                acc[x] += src[addRow + x] - src[subRow + x]
            }
        }
    }

    /** Maximum filter (grows bright areas by [r] pixels); only run on proxies. */
    fun maxFilter(src: FloatPlane, r: Int): FloatPlane {
        val neg = minFilter(FloatPlane(src.width, src.height, FloatArray(src.data.size) { -src.data[it] }), r)
        for (i in neg.data.indices) neg.data[i] = -neg.data[i]
        return neg
    }

    /** Minimum filter (used by the dark-channel dehaze). Separable, O(r) per pixel; only run on proxies. */
    fun minFilter(src: FloatPlane, r: Int): FloatPlane {
        val w = src.width; val h = src.height
        val tmp = FloatArray(w * h); val out = FloatPlane(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            var m = Float.MAX_VALUE
            for (i in -r..r) m = minOf(m, src.data[y * w + (x + i).coerceIn(0, w - 1)])
            tmp[y * w + x] = m
        }
        for (y in 0 until h) for (x in 0 until w) {
            var m = Float.MAX_VALUE
            for (i in -r..r) m = minOf(m, tmp[(y + i).coerceIn(0, h - 1) * w + x])
            out.data[y * w + x] = m
        }
        return out
    }

    /**
     * Guided filter (He et al.) with the image as its own guide: edge-preserving smoothing used for
     * luminance noise reduction and the dehaze transmission refinement.
     */
    fun guidedSelf(p: FloatPlane, r: Int, eps: Float): FloatPlane {
        val w = p.width; val h = p.height
        val meanI = box(p, r)
        val sq = FloatPlane(w, h, FloatArray(w * h) { p.data[it] * p.data[it] })
        val meanII = box(sq, r)
        val a = FloatPlane(w, h); val b = FloatPlane(w, h)
        for (i in 0 until w * h) {
            val varI = meanII.data[i] - meanI.data[i] * meanI.data[i]
            val ai = varI / (varI + eps)
            a.data[i] = ai
            b.data[i] = meanI.data[i] - ai * meanI.data[i]
        }
        val ma = box(a, r); val mb = box(b, r)
        return FloatPlane(w, h, FloatArray(w * h) { ma.data[it] * p.data[it] + mb.data[it] })
    }

    /** Guided filter: smooths [p] but keeps its edges where [guide] has them. */
    fun guided(guide: FloatPlane, p: FloatPlane, r: Int, eps: Float): FloatPlane {
        val w = p.width; val h = p.height
        val mi = box(guide, r); val mp = box(p, r)
        val mii = box(FloatPlane(w, h, FloatArray(w * h) { guide.data[it] * guide.data[it] }), r)
        val mip = box(FloatPlane(w, h, FloatArray(w * h) { guide.data[it] * p.data[it] }), r)
        val a = FloatPlane(w, h); val b = FloatPlane(w, h)
        for (i in 0 until w * h) {
            a.data[i] = (mip.data[i] - mi.data[i] * mp.data[i]) / (mii.data[i] - mi.data[i] * mi.data[i] + eps)
            b.data[i] = mp.data[i] - a.data[i] * mi.data[i]
        }
        val ma = box(a, r); val mb = box(b, r)
        return FloatPlane(w, h, FloatArray(w * h) { ma.data[it] * guide.data[it] + mb.data[it] })
    }
}
