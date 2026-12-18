package com.s25studio.engine.imaging

import com.s25studio.engine.color.GlobalGrade
import kotlin.math.ln
import kotlin.math.max

/**
 * One-tap starting points for the Light and Colour tools, measured from the photo. They only set
 * the sliders the user can see (and undo), never anything hidden.
 */
object AutoAdjust {
    private fun sample(img: ArgbImage, maxSamples: Int = 40_000): IntArray {
        val step = max(1, kotlin.math.sqrt(img.pixels.size.toDouble() / maxSamples).toInt())
        val out = ArrayList<Int>()
        for (y in 0 until img.height step step) for (x in 0 until img.width step step) out += img.pixels[y * img.width + x]
        return out.toIntArray()
    }

    /** Exposure, contrast, highlights and shadows that bring the photo to a balanced tonal range. */
    fun light(img: ArgbImage, base: GlobalGrade): GlobalGrade {
        val px = sample(img)
        if (px.isEmpty()) return base
        val lum = FloatArray(px.size) { Px.linearLuminance(px[it]) }.also { it.sort() }
        fun pct(p: Float) = lum[((lum.size - 1) * p).toInt()]
        val median = pct(0.5f).coerceAtLeast(1e-4f)
        // Mid-grey in linear light is about 0.18; move the median most of the way there.
        val ev = (ln(0.18f / median) / ln(2f) * 0.8f).coerceIn(-1.5f, 1.5f)
        val clipped = lum.count { it > 0.96f }.toFloat() / lum.size
        val crushed = lum.count { it < 0.004f }.toFloat() / lum.size
        val spread = pct(0.95f) - pct(0.05f)
        return base.copy(
            exposureEv = ev,
            highlights = if (clipped > 0.01f || ev > 0.3f) -(0.25f + clipped * 4f).coerceAtMost(0.7f) else 0f,
            shadows = if (crushed > 0.02f || pct(0.1f) < 0.01f) (0.2f + crushed * 3f).coerceAtMost(0.5f) else 0f,
            contrast = if (spread < 0.35f) 0.15f else if (spread > 0.85f) -0.1f else 0f,
        )
    }

    /** Temperature and tint that neutralise a colour cast (grey-world on the midtones). */
    fun colour(img: ArgbImage, base: GlobalGrade): GlobalGrade {
        var r = 0.0; var g = 0.0; var b = 0.0; var n = 0
        for (p in sample(img)) {
            val l = Px.luma(p)
            if (l < 0.15f || l > 0.9f) continue // skip near-black and clipped pixels
            r += Px.SRGB_TO_LINEAR[Px.r(p)]; g += Px.SRGB_TO_LINEAR[Px.g(p)]; b += Px.SRGB_TO_LINEAR[Px.b(p)]; n++
        }
        if (n < 50 || r <= 0 || b <= 0 || g <= 0) return base
        // A blue cast (b > r) needs warming (+temperature); a green cast needs magenta (+tint).
        val temperature = (ln(b / r) * 55.0).toFloat().coerceIn(-40f, 40f)
        val tint = (ln(g / ((r + b) / 2.0)) * 70.0).toFloat().coerceIn(-30f, 30f)
        return base.copy(temperature = temperature, tint = tint)
    }
}
