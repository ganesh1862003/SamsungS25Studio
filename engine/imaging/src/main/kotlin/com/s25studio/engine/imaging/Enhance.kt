package com.s25studio.engine.imaging

import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.Parallel
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The Enhance tool: one-tap improvement plus scene-specific sliders, all computed on the phone
 * from the photo itself (no model, no network).
 */
@Serializable
data class EnhanceSettings(
    /** 0..1: balanced light and colour measured from this photo, with a touch of vibrance and face-safe structure. */
    val accent: Float = 0f,
    /** 0..1: warm, low-sun light on the brighter areas, as at sunrise or sunset. */
    val goldenHour: Float = 0f,
    /** -1..1: richer (or calmer) greens and yellow-greens only: leaves, grass, trees. */
    val foliage: Float = 0f,
    /** -1..1: local contrast on textures (stone, bark, clouds) that leaves skin alone. */
    val structure: Float = 0f,
) {
    val isNeutral: Boolean get() = accent == 0f && goldenHour == 0f && foliage == 0f && structure == 0f
}

object Enhance {
    /** The grade one-tap Enhance adds at [accent], measured from [img] (before any other edit). */
    fun accentGrade(img: ArgbImage, accent: Float): GlobalGrade {
        if (accent <= 0f) return GlobalGrade.NEUTRAL
        val auto = AutoAdjust.colour(img, AutoAdjust.light(img, GlobalGrade.NEUTRAL)).copy(vibrance = 0.25f)
        return GlobalGrade.lerp(GlobalGrade.NEUTRAL, auto, accent.coerceIn(0f, 1f))
    }

    /** Structure used by the render: the slider plus the share one-tap Enhance brings. */
    fun totalStructure(s: EnhanceSettings) = (s.structure + 0.25f * s.accent).coerceIn(-1f, 1f)

    /**
     * Skin likelihood 0..1 from colour alone (YCbCr skin cluster, which holds across skin tones under
     * normal light). Used to keep structure off faces; not a face detector.
     */
    fun skin(p: Int): Float {
        val r = Px.r(p).toFloat(); val g = Px.g(p).toFloat(); val b = Px.b(p).toFloat()
        val y = 0.299f * r + 0.587f * g + 0.114f * b
        if (y < 35f || y > 245f) return 0f
        val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
        val cr = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        // Centre of the skin cluster and its spread, in Cb/Cr.
        val dcb = (cb - 110f) / 14f
        val dcr = (cr - 152f) / 13f
        val d2 = dcb * dcb + dcr * dcr
        return if (d2 >= 4f) 0f else (1f - d2 / 4f).let { it * it }
    }

    /** Colour sliders (golden hour, foliage), per pixel, in place. */
    fun applyColour(img: ArgbImage, s: EnhanceSettings) {
        val gh = s.goldenHour.coerceIn(0f, 1f)
        val fol = s.foliage.coerceIn(-1f, 1f)
        if (gh == 0f && fol == 0f) return
        val px = img.pixels
        Parallel.forRanges(px.size, minChunk = 65_536) { from, to ->
            for (i in from until to) {
                val p = px[i]
                var r = Px.r(p) * Px.INV255; var g = Px.g(p) * Px.INV255; var b = Px.b(p) * Px.INV255
                if (fol != 0f) {
                    val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val c = mx - mn
                    if (c > 0.04f && mx == g) {
                        // Hue of green-dominant pixels: 60 (yellow-green) .. 180 (cyan); foliage peaks near 100.
                        val h = 120f + 60f * (b - r) / c
                        val w = (1f - abs(h - 100f) / 55f).coerceIn(0f, 1f) * (c / mx).coerceIn(0f, 1f).let { min(1f, it * 3f) }
                        if (w > 0f) {
                            val k = 1f + 0.6f * fol * w // saturation scale around the pixel's own luma
                            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                            r = l + (r - l) * k; g = l + (g - l) * k; b = l + (b - l) * k
                            if (fol > 0f) { val lift = 0.04f * fol * w; r += lift * 0.5f; g += lift; b += lift * 0.3f }
                        }
                    }
                }
                if (gh > 0f) {
                    val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                    // Low sun lights the brighter areas warm; the deepest shadows stay as they are.
                    val w = gh * smooth(0.15f, 0.85f, l)
                    r += 0.10f * w * (1f - r); g += 0.035f * w * (1f - g); b -= 0.07f * w * b
                    // A little extra warmth-friendly saturation in the oranges.
                    if (r > g && g > b) { val k = 1f + 0.15f * w; r = l + (r - l) * k; g = l + (g - l) * k; b = l + (b - l) * k }
                }
                px[i] = Px.packF(Px.a(p), r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            }
        }
    }

    /**
     * Structure: luma detail against a blur about 1% of the image width wide, added back in the
     * midtones and held off skin, so stone and clouds get punch while faces stay smooth.
     */
    fun applyStructure(img: ArgbImage, amount: Float) {
        if (amount == 0f) return
        val w = img.width; val h = img.height
        // Work on a downscaled luma for the blur (fast), sample it back bilinearly.
        val f = max(1, min(w, h) / 600)
        val small = Px.lumaPlane(if (f > 1) Px.downscale(img, f) else img)
        val sigma = max(1.5f, small.width / 100f)
        val base = Blur.gaussianApprox(small, sigma)
        val px = img.pixels
        val k = amount * 1.6f
        Parallel.forRanges(h, minChunk = 32) { y0, y1 ->
            for (y in y0 until y1) {
                val sy = (y + 0.5f) / f - 0.5f
                for (x in 0 until w) {
                    val i = y * w + x
                    val p = px[i]
                    val l = Px.luma(p)
                    val bl = base.sample((x + 0.5f) / f - 0.5f, sy)
                    val mid = 1f - abs(l - 0.5f) * 2f // strongest in the midtones
                    val protect = 1f - skin(p)
                    val d = (l - bl) * k * (0.35f + 0.65f * mid) * protect
                    if (d == 0f) continue
                    val nl = (l + d).coerceIn(0f, 1f)
                    val s = if (l > 1e-3f) nl / l else 1f
                    px[i] = Px.packF(Px.a(p), (Px.r(p) * Px.INV255 * s).coerceIn(0f, 1f), (Px.g(p) * Px.INV255 * s).coerceIn(0f, 1f), (Px.b(p) * Px.INV255 * s).coerceIn(0f, 1f))
                }
            }
        }
    }

    private fun smooth(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
}
