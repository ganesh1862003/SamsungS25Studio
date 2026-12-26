package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.imaging.computational.FaceLift
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where the skin and the faces of a photo are, from the faces found in it.
 *
 * A fixed "skin colour" range misses dark skin and skin under coloured light, and picks up wooden
 * tables. Here each face teaches its own skin colour (the middle of the face box), so it works for
 * every skin tone, and only pixels on or near a person count.
 */
class FaceRegions(
    /** 0..1: how sure we are that this is skin (eyes, brows, lips' edges and hair stay near 0). */
    val skin: FloatPlane,
    /** 0..1: soft light mask over heads, for brightening a face without a visible edge. */
    val light: FloatPlane,
) {
    companion object {
        private const val WORK_SHORT_SIDE = 480

        /** [faces] and [subject] (person mask, optional) are in [img]'s normalised coordinates. Null without faces. */
        fun find(img: ArgbImage, faces: List<FaceLift.Box>, subject: FloatPlane? = null): FaceRegions? {
            val boxes = faces.filter { it.right - it.left > 0.01f && it.bottom - it.top > 0.01f }
            if (boxes.isEmpty()) return null
            val f = max(1, min(img.width, img.height) / WORK_SHORT_SIDE)
            val s = if (f > 1) Px.downscale(img, f) else img
            val w = s.width; val h = s.height
            val skin = FloatPlane(w, h); val light = FloatPlane(w, h)
            for (box in boxes) {
                val tone = Tone.of(s, box) ?: continue
                val cx = (box.left + box.right) / 2 * w; val cy = (box.top + box.bottom) / 2 * h
                val rx = (box.right - box.left) / 2 * w; val ry = (box.bottom - box.top) / 2 * h
                val x0 = (cx - 4 * rx).toInt().coerceIn(0, w); val x1 = (cx + 4 * rx).toInt().coerceIn(0, w)
                val y0 = (cy - 4 * ry).toInt().coerceIn(0, h); val y1 = (cy + 4 * ry).toInt().coerceIn(0, h)
                for (y in y0 until y1) for (x in x0 until x1) {
                    val i = y * w + x
                    val dx = (x - cx) / rx; val dy = (y - cy) / ry
                    val d = sqrt(dx * dx + dy * dy)
                    val person = if (subject != null) subject.sample((x + 0.5f) / w * subject.width - 0.5f, (y + 0.5f) / h * subject.height - 0.5f).coerceIn(0f, 1f) else 1f
                    // Farther from the face, a red sari or a beige coat can match the skin's colour better than a hand does.
                    val near = if (subject != null) 1f - ColorMath.smoothstep(2.2f, 4f, d) else 1f - ColorMath.smoothstep(1.3f, 2.2f, d)
                    val sk = tone.likelihood(s.pixels[i]) * near * person
                    if (sk > skin.data[i]) skin.data[i] = sk
                    // Heads are taller than the detector's box: reach up over the hair, and fade out over the shoulders.
                    val hy = (y - (cy - 0.15f * ry)) / (1.25f * ry); val hd = sqrt(dx * dx + hy * hy)
                    val li = (1f - ColorMath.smoothstep(0.85f, 2.1f, hd)) * (0.15f + 0.85f * person)
                    if (li > light.data[i]) light.data[i] = li
                }
            }
            val soft = max(1.2f, min(w, h) / 300f)
            return FaceRegions(Blur.gaussianApprox(skin, soft), Blur.gaussianApprox(light, max(1.5f, min(w, h) / 120f)))
        }

        /**
         * How much Face light (0..1, see [PortraitSettings.faceLight]) a backlit face needs, or 0.
         *
         * A dark face alone is no reason: it may be dark skin, correctly exposed. The light has to say so,
         * with the surroundings much brighter than the face, because that is what makes a camera's
         * metering turn a face dark. The result is capped, so a face is never turned into a pale mask.
         */
        fun backlitFaceLight(img: ArgbImage, faces: List<FaceLift.Box>, subject: FloatPlane? = null): Float {
            val main = faces.maxByOrNull { (it.right - it.left) * (it.bottom - it.top) } ?: return 0f
            val f = max(1, min(img.width, img.height) / 240)
            val s = if (f > 1) Px.downscale(img, f) else img
            val tone = Tone.of(s, main) ?: return 0f
            var sum = 0.0; var n = 0; var white = 0
            for (y in 0 until s.height) for (x in 0 until s.width) {
                val xn = (x + 0.5f) / s.width; val yn = (y + 0.5f) / s.height
                val person = if (subject != null) subject.sample(xn * subject.width - 0.5f, yn * subject.height - 0.5f) > 0.3f
                    else faces.any { b -> xn > b.left - (b.right - b.left) * 0.6f && xn < b.right + (b.right - b.left) * 0.6f && yn > b.top - (b.bottom - b.top) * 0.5f }
                if (person) continue
                val l = Px.luma(s.pixels[y * s.width + x]); sum += l; n++
                if (l > 0.93f) white++
            }
            if (n < s.pixels.size * 0.05f) return 0f // the face fills the photo: nothing to compare with
            val around = (sum / n).toFloat(); val whiteShare = white.toFloat() / n
            val backlit = max(ColorMath.smoothstep(0.18f, 0.42f, around - tone.luma), ColorMath.smoothstep(0.10f, 0.35f, whiteShare))
            val dark = 1f - ColorMath.smoothstep(0.24f, 0.46f, tone.luma)
            val v = MAX_AUTO_LIGHT * backlit * dark
            return if (v < 0.08f) 0f else v
        }

        private const val MAX_AUTO_LIGHT = 0.6f
    }

    /** One person's skin colour in this photo's light. */
    internal class Tone(val cb: Float, val cr: Float, val luma: Float, private val spread: Float) {
        fun likelihood(p: Int): Float {
            val l = Px.luma(p)
            // Much darker than the face: hair, brows, eyes, nostrils, clothes.
            val lit = ColorMath.smoothstep(luma * 0.32f, luma * 0.58f, l)
            if (lit == 0f) return 0f
            // The same skin in the light has more chroma than in shade, so compare colour per brightness.
            val k = (luma / max(l, 0.02f)).coerceIn(0.6f, 1.7f)
            val db = (cbOf(p) * k - cb) / spread; val dr = (crOf(p) * k - cr) / spread
            val d2 = db * db + dr * dr
            return lit * (1f - ColorMath.smoothstep(1.2f, 7f, d2))
        }

        companion object {
            fun cbOf(p: Int) = -0.168736f * Px.r(p) - 0.331264f * Px.g(p) + 0.5f * Px.b(p)
            fun crOf(p: Int) = 0.5f * Px.r(p) - 0.418688f * Px.g(p) - 0.081312f * Px.b(p)

            /** Measured on the middle of the face, or null if the box covers too few pixels. */
            fun of(s: ArgbImage, b: FaceLift.Box): Tone? {
                val cx = (b.left + b.right) / 2; val cy = b.top + (b.bottom - b.top) * 0.55f
                val hw = (b.right - b.left) * 0.28f; val hh = (b.bottom - b.top) * 0.25f
                val x0 = ((cx - hw) * s.width).toInt().coerceIn(0, s.width); val x1 = ((cx + hw) * s.width).toInt().coerceIn(0, s.width)
                val y0 = ((cy - hh) * s.height).toInt().coerceIn(0, s.height); val y1 = ((cy + hh) * s.height).toInt().coerceIn(0, s.height)
                val px = ArrayList<Int>((x1 - x0).coerceAtLeast(0) * (y1 - y0).coerceAtLeast(0))
                for (y in y0 until y1) for (x in x0 until x1) px += s.pixels[y * s.width + x]
                if (px.size < 12) return null
                // The darkest third of a face's middle is mostly eyes, nostrils, beard and shadow.
                val lit = px.sortedBy { Px.luma(it) }.let { it.subList(it.size / 3, it.size) }
                fun median(v: List<Float>) = v.sorted()[v.size / 2]
                val cb = median(lit.map(::cbOf)); val cr = median(lit.map(::crOf))
                val mad = median(lit.map { max(abs(cbOf(it) - cb), abs(crOf(it) - cr)) })
                return Tone(cb, cr, median(lit.map(Px::luma)), max(mad * 2.2f, 0.25f * hypot(cb, cr)).coerceIn(6.5f, 14f))
            }
        }
    }
}
