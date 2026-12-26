package com.s25studio.engine.imaging

import com.s25studio.engine.color.Parallel
import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/**
 * Portrait tool: skin smoothing, shine removal and face light. When faces were found in the photo, skin
 * is what matches those faces (see [FaceRegions]). Without a face it is guessed by colour alone
 * (see [Enhance.skin]), and then a wooden table can be affected too.
 */
@Serializable
data class PortraitSettings(
    /** 0..1: evens out skin while keeping some of its texture. */
    val skinSmoothing: Float = 0f,
    /** 0..1: tones down shiny, near-white highlights on skin. */
    val shineRemoval: Float = 0f,
    /** 0..1: lifts the brightness of faces and skin, up to about +1 EV in the shadows. */
    val faceLight: Float = 0f,
) {
    val isNeutral: Boolean get() = skinSmoothing == 0f && shineRemoval == 0f && faceLight == 0f
}

object Portrait {
    fun apply(img: ArgbImage, s: PortraitSettings, regions: FaceRegions? = null) {
        if (s.isNeutral) return
        val w = img.width; val h = img.height
        val f = max(1, min(w, h) / 500)
        val small = if (f > 1) Px.downscale(img, f) else img
        // Soft skin mask: colour likelihood, blurred so edges of faces blend.
        val skinSmall = FloatPlane(small.width, small.height, FloatArray(small.width * small.height) { if (regions != null) 0f else Enhance.skin(small.pixels[it]) })
        val mask = Blur.gaussianApprox(skinSmall, max(1.5f, small.width / 250f))
        val skinMap = regions?.skin; val lightMap = regions?.light
        // Edge-preserving smooth luma for the skin (guided filter keeps the outline of eyes and lips).
        val smooth = if (s.skinSmoothing > 0f) Blur.guidedSelf(Px.lumaPlane(small), max(2, small.width / 120), 0.01f) else null
        val px = img.pixels
        val sm = s.skinSmoothing.coerceIn(0f, 1f); val sh = s.shineRemoval.coerceIn(0f, 1f); val fl = s.faceLight.coerceIn(0f, 1f)
        Parallel.forRanges(h, minChunk = 32) { y0, y1 ->
            for (y in y0 until y1) {
                val sy = (y + 0.5f) / f - 0.5f
                for (x in 0 until w) {
                    val sx = (x + 0.5f) / f - 0.5f
                    val xn = (x + 0.5f) / w; val yn = (y + 0.5f) / h
                    val m = if (skinMap != null) skinMap.sample(xn * skinMap.width - 0.5f, yn * skinMap.height - 0.5f) else mask.sample(sx, sy)
                    // Face light covers the whole head with a wide, soft edge, so the face doesn't look pasted on.
                    val lm = if (lightMap != null && fl > 0f) lightMap.sample(xn * lightMap.width - 0.5f, yn * lightMap.height - 0.5f) else m
                    if (m < 0.02f && lm < 0.02f) continue
                    val i = y * w + x
                    val p = px[i]
                    val l = Px.luma(p)
                    var nl = l
                    if (smooth != null) {
                        val base = smooth.sample(sx, sy)
                        nl = base + (nl - base) * (1f - 0.85f * sm * m) // keep some of the skin texture at full strength
                    }
                    if (sh > 0f && nl > 0.7f) nl -= (nl - 0.7f) * 0.6f * sh * m * ((nl - 0.7f) / 0.3f).coerceIn(0f, 1f)
                    if (fl > 0f) nl += nl * 0.9f * fl * lm * (1f - nl) * (1f - nl) // up to about +1 EV in the shadows, fading out towards white
                    if (nl == l) continue
                    val k = if (l > 1e-3f) (nl / l) else 1f
                    var r = Px.r(p) * Px.INV255 * k; var g = Px.g(p) * Px.INV255 * k; var b = Px.b(p) * Px.INV255 * k
                    // Shiny spots are desaturated by the glare: give back a little of the skin's colour.
                    if (sh > 0f && l > 0.75f) { val c = 0.25f * sh * m; val avg = (r + g + b) / 3f; r += (r - avg) * c; g += (g - avg) * c; b += (b - avg) * c }
                    px[i] = Px.packF(Px.a(p), r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
                }
            }
        }
    }
}
