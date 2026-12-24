package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Blur
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.Px

/**
 * Night shots with one small, very bright thing in them (the moon, a lamp): the night exposure
 * that brings out the dark scene burns that thing into a white disc. One extra frame a few stops
 * shorter still holds its detail. Where the merged night photo is blown out, its detail is taken
 * from the short frame, brightened just enough that it stays the brightest thing in the picture.
 */
object HighlightRecovery {
    /** Share of pixels at or above [CLIP] that counts as "something small is blown out". */
    const val CLIP = 0.97f
    const val MIN_SHARE = 0.00002f
    const val MAX_SHARE = 0.03f

    /** True when a frame has a small blown-out area worth recovering (not a bright sky or a lit room). */
    fun worthIt(frame: ArgbImage): Boolean {
        val step = maxOf(1, frame.width / 512)
        var clipped = 0; var n = 0
        var y = 0
        while (y < frame.height) {
            var x = 0
            while (x < frame.width) { if (Px.luma(frame.pixels[y * frame.width + x]) >= CLIP) clipped++; n++; x += step }
            y += step
        }
        val share = clipped.toFloat() / n.coerceAtLeast(1)
        return share in MIN_SHARE..MAX_SHARE
    }

    /**
     * Blends [short] (the same scene [stopsShorter] darker, already aligned or nearly so) into the
     * blown-out parts of [merged], in place.
     */
    fun blend(merged: ArgbImage, short: ArgbImage, stopsShorter: Float) {
        require(merged.width == short.width && merged.height == short.height)
        val w = merged.width; val h = merged.height
        // Line the short frame up with the merged one (hand movement between them).
        val o = Alignment.estimate(merged, short)
        val m = FloatPlane(w, h)
        for (i in m.data.indices) m.data[i] = ColorMath.smoothstep(0.88f, 0.98f, Px.luma(merged.pixels[i]))
        val mask = Blur.gaussianApprox(m, maxOf(2f, minOf(w, h) * 0.002f))
        // Brighten the short frame so its brightest part lands just under white: detail without a hard edge.
        var peak = 0f
        for (y in 0 until h) for (x in 0 until w) if (mask.data[y * w + x] > 0.5f) {
            val sx = (x + o.dx).coerceIn(0, w - 1); val sy = (y + o.dy).coerceIn(0, h - 1)
            peak = maxOf(peak, Px.luma(short.pixels[sy * w + sx]))
        }
        if (peak <= 0.02f) return
        val gain = minOf(0.96f / peak, Math.pow(2.0, stopsShorter.toDouble()).toFloat())
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; val k = mask.data[i]
            if (k <= 0.001f) continue
            val sx = (x + o.dx).coerceIn(0, w - 1); val sy = (y + o.dy).coerceIn(0, h - 1)
            val sp = short.pixels[sy * w + sx]; val mp = merged.pixels[i]
            fun ch(a: Int, b: Int) = (a * Px.INV255 + ((b * Px.INV255 * gain).coerceAtMost(1f) - a * Px.INV255) * k)
            merged.pixels[i] = Px.packF(255, ch(Px.r(mp), Px.r(sp)).coerceIn(0f, 1f), ch(Px.g(mp), Px.g(sp)).coerceIn(0f, 1f), ch(Px.b(mp), Px.b(sp)).coerceIn(0f, 1f))
        }
    }
}
