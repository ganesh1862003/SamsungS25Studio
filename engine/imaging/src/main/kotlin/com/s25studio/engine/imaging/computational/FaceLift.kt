package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import kotlin.math.ln
import kotlin.math.pow

/**
 * After an exposure merge, faces can come out darker than in the normal frame: the fusion favours
 * well-exposed pixels everywhere, and pulls mid-tones down next to a bright window (S25, restaurant by a
 * window: the HDR merge kept the view outside but the person looked dark). This brings the faces back to
 * their brightness in the normal frame with a power curve, which leaves black and white where they are,
 * so the window the merge recovered stays recovered.
 */
object FaceLift {
    /** A face in normalised 0..1 coordinates of the upright image. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** Mean sRGB luma (0..1) inside [boxes]; null if they cover no pixels. */
    fun faceLuma(img: ArgbImage, boxes: List<Box>): Double? {
        var sum = 0.0; var n = 0
        for (b in boxes) {
            val x0 = (b.left.coerceIn(0f, 1f) * img.width).toInt(); val x1 = (b.right.coerceIn(0f, 1f) * img.width).toInt()
            val y0 = (b.top.coerceIn(0f, 1f) * img.height).toInt(); val y1 = (b.bottom.coerceIn(0f, 1f) * img.height).toInt()
            val step = maxOf(1, (x1 - x0) / 64)
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val p = img.pixels[y * img.width + x]
                    sum += (0.2126 * ((p shr 16) and 255) + 0.7152 * ((p shr 8) and 255) + 0.0722 * (p and 255)) / 255.0; n++
                    x += step
                }
                y += step
            }
        }
        return if (n == 0) null else sum / n
    }

    /**
     * Lifts [fused] in place so its faces are as bright as in [normal]; at most [maxGainEv] stops at the
     * face. Returns the curve exponent used (1.0 when nothing was needed).
     */
    fun apply(fused: ArgbImage, normal: ArgbImage, boxes: List<Box>, maxGainEv: Double = 1.0): Double {
        if (boxes.isEmpty()) return 1.0
        val f = faceLuma(fused, boxes) ?: return 1.0
        val t = faceLuma(normal, boxes) ?: return 1.0
        if (f <= 0.02 || f >= 0.95 || t <= f * 1.01) return 1.0
        val target = minOf(t, f * 2.0.pow(maxGainEv), 0.9)
        // The curve is fitted on the face's own pixels: a curve chosen from the mean alone lifts a face with
        // dark and light parts too little (real photos: faces still 4-11 levels short after the merge).
        val sample = facePixels(fused, boxes)
        fun meanAfter(g: Double): Double { val lut = lutFor(g); return sample.sumOf { lumaOf(it, lut) } / sample.size }
        var lo = 0.3; var hi = 1.0
        repeat(24) { val mid = (lo + hi) / 2; if (meanAfter(mid) < target) hi = mid else lo = mid }
        val g = (lo + hi) / 2
        val lut = lutFor(g)
        val px = fused.pixels
        for (i in px.indices) {
            val p = px[i]
            px[i] = (p and -0x1000000) or (lut[(p shr 16) and 255] shl 16) or (lut[(p shr 8) and 255] shl 8) or lut[p and 255]
        }
        return g
    }

    private fun lutFor(g: Double) = IntArray(256) { (255.0 * (it / 255.0).pow(g) + 0.5).toInt().coerceIn(0, 255) }
    private fun lumaOf(p: Int, lut: IntArray) = (0.2126 * lut[(p shr 16) and 255] + 0.7152 * lut[(p shr 8) and 255] + 0.0722 * lut[p and 255]) / 255.0

    private fun facePixels(img: ArgbImage, boxes: List<Box>): IntArray {
        val out = ArrayList<Int>()
        for (b in boxes) {
            val x0 = (b.left.coerceIn(0f, 1f) * img.width).toInt(); val x1 = (b.right.coerceIn(0f, 1f) * img.width).toInt()
            val y0 = (b.top.coerceIn(0f, 1f) * img.height).toInt(); val y1 = (b.bottom.coerceIn(0f, 1f) * img.height).toInt()
            val step = maxOf(1, (x1 - x0) / 64)
            var y = y0
            while (y < y1) { var x = x0; while (x < x1) { out += img.pixels[y * img.width + x]; x += step }; y += step }
        }
        return out.toIntArray()
    }
}
