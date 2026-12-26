package com.s25studio.engine.color

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Colour Engine pipeline. Compiles a [GlobalGrade] into a per-pixel transform:
 *
 *  sRGB in -> linear -> exposure -> CAT02 white balance -> Oklab
 *     -> tone (contrast sigmoid, regional tone, shoulder roll-off, black lift) on L
 *     -> chroma (saturation, vibrance, HSL bands, grading wheels) in LCh
 *     -> skin protection (blend toward tone-only rendition in skin hues)
 *     -> gamut map (chroma reduction at constant L,h) -> sRGB out
 *
 * Tone is applied to perceptual lightness only, so contrast never causes hue shifts. All
 * operators are monotonic in L (verified by unit tests) to avoid posterisation and inversions.
 */
class ColorPipeline(val grade: GlobalGrade) {
    private val exposureGain = 2f.pow(grade.exposureEv)
    private val wbMatrix: FloatArray? = run {
        if (abs(grade.temperature) < 0.01f && abs(grade.tint) < 0.01f) null
        else {
            val refK = 6500f
            val refMired = 1e6f / refK
            // Warmer output = adapting toward a lower colour temperature.
            val targetK = 1e6f / (refMired + grade.temperature * 1.2f).coerceIn(40f, 600f)
            ColorMath.adaptationMatrix(refK, 0f, targetK, -grade.tint)
        }
    }
    private val contrastK = 1f + grade.contrast * (if (grade.contrast >= 0) 0.9f else 0.6f)
    private val knee = 1f - grade.highlightRolloff.coerceIn(0f, 1f) * 0.28f
    private val bandParams = HueBand.entries.map { grade.hslFor(it) }
    private val anyHsl = bandParams.any { !it.isNeutral }
    private val curve: ToneCurve.Compiled? = grade.curve.takeIf { !it.isIdentity }?.compile()

    private val tmpLin = Rgb()
    private val tmpLab = Rgb()
    private val tmpOut = Rgb()
    private val ab = FloatArray(2)

    /** Apply to a display-encoded sRGB colour (0..1). Not thread safe; create one pipeline per thread. */
    fun processSrgb(r: Float, g: Float, b: Float, out: Rgb): Rgb {
        tmpLin.set(ColorMath.srgbToLinear(r), ColorMath.srgbToLinear(g), ColorMath.srgbToLinear(b))
        processLinear(tmpLin, tmpOut)
        out.set(
            ColorMath.linearToSrgb(tmpOut.r).coerceIn(0f, 1f),
            ColorMath.linearToSrgb(tmpOut.g).coerceIn(0f, 1f),
            ColorMath.linearToSrgb(tmpOut.b).coerceIn(0f, 1f),
        )
        // The tone curve works on display values, like the curve tools in other editors.
        curve?.apply(out)
        // A per-channel curve adds colour of its own (an S-curve pulls red and blue apart), after skin
        // protection ran: hold skin to the same limit here.
        if (curve != null && lastSkinWeight > 0f) {
            tmpLin.set(ColorMath.srgbToLinear(out.r), ColorMath.srgbToLinear(out.g), ColorMath.srgbToLinear(out.b))
            val lab = ColorMath.linearSrgbToOklab(tmpLin, tmpLab)
            val c = ColorMath.chroma(lab.g, lab.b); val cap = lastInChroma * SKIN_CHROMA_LIMIT
            if (c > cap && c > 1e-5f) {
                val k = ColorMath.lerp(1f, cap / c, lastSkinWeight)
                lab.g *= k; lab.b *= k
                ColorMath.oklabToLinearSrgb(lab, tmpLin)
                out.set(ColorMath.linearToSrgb(tmpLin.r.coerceAtLeast(0f)).coerceIn(0f, 1f), ColorMath.linearToSrgb(tmpLin.g.coerceAtLeast(0f)).coerceIn(0f, 1f),
                    ColorMath.linearToSrgb(tmpLin.b.coerceAtLeast(0f)).coerceIn(0f, 1f))
            }
        }
        return out
    }

    private var lastSkinWeight = 0f
    private var lastInChroma = 0f

    /** Apply to linear sRGB. Output is in-gamut linear sRGB. */
    fun processLinear(input: Rgb, out: Rgb): Rgb {
        var r = input.r * exposureGain
        var g = input.g * exposureGain
        var b = input.b * exposureGain
        // The colourfulness the photo came with, before the look's warmth: skin is held close to it.
        val inChroma = if (grade.skinProtection > 0f) {
            ColorMath.linearSrgbToOklab(tmpLab.set(r, g, b), tmpLab); ColorMath.chroma(tmpLab.g, tmpLab.b)
        } else 0f
        wbMatrix?.let { m ->
            val nr = m[0] * r + m[1] * g + m[2] * b
            val ng = m[3] * r + m[4] * g + m[5] * b
            val nb = m[6] * r + m[7] * g + m[8] * b
            r = max(nr, 0f); g = max(ng, 0f); b = max(nb, 0f)
        }
        ColorMath.linearSrgbToOklab(tmpLab.set(r, g, b), tmpLab)
        val l0 = tmpLab.r
        val a0 = tmpLab.g
        val b0 = tmpLab.b

        // ---- Tone on L ----
        val l1 = toneL(l0)
        // Keep perceived colourfulness roughly constant as lightness changes.
        val ratio = if (l0 > 1e-4f) (l1 / l0) else 1f
        val chromaScale = ratio.coerceIn(0f, 4f).pow(0.35f)
        var a1 = a0 * chromaScale
        var b1 = b0 * chromaScale
        // Highlight desaturation near white (film shoulder behaviour).
        val hd = grade.highlightDesaturation * ColorMath.smoothstep(0.86f, 1.0f, l1)
        a1 *= (1f - hd); b1 *= (1f - hd)
        val toneOnlyA = a1
        val toneOnlyB = b1

        // ---- Chroma operations in LCh ----
        var c = ColorMath.chroma(a1, b1)
        var h = ColorMath.hueDeg(a1, b1)
        var l2 = l1
        if (c > 1e-5f) {
            if (anyHsl) {
                val w = bandWeights(h)
                var hs = 0f; var ss = 0f; var ls = 0f
                for (i in 0 until 8) {
                    val wi = w[i]
                    if (wi == 0f) continue
                    val p = bandParams[i]
                    hs += wi * p.hueShiftDeg; ss += wi * p.saturation; ls += wi * p.luminance
                }
                // Luminance shifts scale with chroma so neutrals are unaffected.
                val chromaWeight = ColorMath.smoothstep(0.0f, 0.08f, c)
                h = (h + hs * chromaWeight + 360f) % 360f
                c *= (1f + ss).coerceAtLeast(0f)
                l2 = (l2 + ls * 0.12f * chromaWeight).coerceAtLeast(0f)
            }
            c *= (1f + grade.saturation).coerceAtLeast(0f)
            if (grade.vibrance != 0f) {
                // Vibrance favours low-chroma colours; 0.24 is roughly the chroma of saturated sRGB primaries.
                val low = (1f - (c / 0.24f)).coerceIn(0f, 1f)
                c *= (1f + grade.vibrance * low).coerceAtLeast(0f)
            }
        }
        ColorMath.abFromLch(c, h, ab)
        var a2 = ab[0]
        var b2 = ab[1]

        // ---- Grading wheels (additive tint in ab, weighted by tonal region) ----
        val balance = grade.gradeBalance * 0.2f
        val wShadow = 1f - ColorMath.smoothstep(0.05f, 0.55f + balance, l2)
        val wHigh = ColorMath.smoothstep(0.45f + balance, 0.95f, l2)
        val wMid = (1f - wShadow - wHigh).coerceAtLeast(0f)
        fun wheel(wh: GradeWheel, weight: Float) {
            if (weight <= 0f) return
            if (wh.strength > 0f) {
                val rad = Math.toRadians(wh.hueDeg.toDouble())
                a2 += (cos(rad) * wh.strength * 0.06 * weight).toFloat()
                b2 += (sin(rad) * wh.strength * 0.06 * weight).toFloat()
            }
            if (wh.luminance != 0f) l2 += wh.luminance * 0.08f * weight
        }
        wheel(grade.shadowsWheel, wShadow)
        wheel(grade.midtonesWheel, wMid)
        wheel(grade.highlightsWheel, wHigh)

        // ---- Skin protection: pull skin hues back toward the tone-only rendition ----
        lastSkinWeight = 0f
        if (grade.skinProtection > 0f) {
            val sw = skinWeight(l1, toneOnlyA, toneOnlyB) * grade.skinProtection
            lastSkinWeight = sw; lastInChroma = inChroma
            if (sw > 0f) {
                // Allow a little of the look's saturation change through (natural, not frozen).
                val keep = 0.25f
                a2 = ColorMath.lerp(a2, ColorMath.lerp(toneOnlyA, a2, keep), sw)
                b2 = ColorMath.lerp(b2, ColorMath.lerp(toneOnlyB, b2, keep), sw)
                l2 = ColorMath.lerp(l2, ColorMath.lerp(l1, l2, 0.5f), sw)
                // However warm or punchy the look, skin may get at most 12% more colourful than it was
                // (real photos: Golden Hour and Cool Slide made faces 1.4x as colourful, orange skin).
                val c2 = ColorMath.chroma(a2, b2); val cap = inChroma * SKIN_CHROMA_LIMIT
                if (c2 > cap && c2 > 1e-5f) {
                    val k = ColorMath.lerp(1f, cap / c2, sw)
                    a2 *= k; b2 *= k
                }
            }
        }

        tmpLab.set(l2.coerceAtLeast(0f), a2, b2)
        gamutMap(tmpLab, out)
        return out
    }

    /** Tone curve on Oklab L. Exposed for testing monotonicity. */
    fun toneL(lIn: Float): Float {
        var l = lIn
        // Shoulder: values above the knee roll smoothly into 1.0 instead of clipping.
        if (l > knee) {
            val span = 1f - knee
            l = if (span < 1e-4f) min(l, 1f) else knee + span * tanh((l - knee) / span)
        }
        l = l.coerceIn(0f, 1f)
        // Contrast: symmetric power sigmoid around 0.5 (in Oklab L ~ perceptual middle).
        if (contrastK != 1f) {
            val x = l.coerceIn(1e-6f, 1f - 1e-6f)
            val p = x.pow(contrastK)
            val q = (1f - x).pow(contrastK)
            l = p / (p + q)
            // The sigmoid goes to black much faster than its strength suggests: Natural, the default look, with
            // hardly any contrast, took grey level 12 of 255 to 3, so the land in a sunset and the dark side of a
            // party photo turned solid black (on 1 in 6 pixels of a real sunset). Deep shadows now darken by at
            // most a share that follows the contrast asked for.
            if (contrastK > 1f && x < 0.5f) {
                val least = x * (1f - 1.2f * grade.contrast).coerceAtLeast(0f)
                // A smooth maximum of the two, fading out by the middle tones.
                val soft = 0.5f * (l + least + sqrt((l - least) * (l - least) + 1e-5f))
                l += (soft - l) * (1f - ColorMath.smoothstep(0.15f, 0.45f, x)) * ColorMath.smoothstep(0f, 0.03f, x)
            }
        }
        // Regional tone: smooth bumps, amplitude limited to keep the curve monotonic.
        l += 0.10f * grade.highlights * bump(l, 0.72f, 0.16f) * (if (grade.highlights < 0) l else (1f - l) * 1.5f)
        l += 0.12f * grade.shadows * bump(l, 0.28f, 0.16f) * (if (grade.shadows > 0) (1f - l) else l * 1.5f)
        l += 0.06f * grade.whites * ColorMath.smoothstep(0.65f, 1.0f, l) * (1f - l * 0.5f)
        l += 0.05f * grade.blacks * (1f - ColorMath.smoothstep(0.0f, 0.35f, l))
        l = l.coerceIn(0f, 1f)
        // Black lift (matte).
        if (grade.blackLift > 0f) l = grade.blackLift + l * (1f - grade.blackLift)
        return l
    }

    private fun bump(x: Float, center: Float, width: Float): Float = ColorMath.gaussian(x - center, width)

    private val weights = FloatArray(8)

    /** Partition-of-unity weights for the 8 hue bands (raised-cosine between neighbours). */
    private fun bandWeights(hue: Float): FloatArray {
        weights.fill(0f)
        val bands = HueBand.entries
        for (i in bands.indices) {
            val c0 = bands[i].centerDeg
            val c1 = bands[(i + 1) % 8].centerDeg + if (i == 7) 360f else 0f
            var hh = hue
            if (i == 7 && hh < c0) hh += 360f
            if (hh >= c0 && hh < c1) {
                val t = (hh - c0) / (c1 - c0)
                val w1 = 0.5f - 0.5f * cos(Math.PI.toFloat() * t)
                weights[i] = 1f - w1
                weights[(i + 1) % 8] = w1
                return weights
            }
        }
        // Hue below first centre (wraps from magenta to red).
        val c0 = bands[7].centerDeg - 360f
        val c1 = bands[0].centerDeg
        val t = ((hue - c0) / (c1 - c0)).coerceIn(0f, 1f)
        val w1 = 0.5f - 0.5f * cos(Math.PI.toFloat() * t)
        weights[7] = 1f - w1; weights[0] = w1
        return weights
    }

    /**
     * Gamut mapping: reduce chroma at constant L and hue until the colour fits linear sRGB.
     * Avoids the hue shifts and harsh clipping produced by per-channel clamping.
     */
    private fun gamutMap(lab: Rgb, out: Rgb) {
        ColorMath.oklabToLinearSrgb(lab, out)
        if (inGamut(out)) return
        val l = lab.r.coerceIn(0f, 1f)
        if (l >= 1f) { out.set(1f, 1f, 1f); return }
        if (l <= 0f) { out.set(0f, 0f, 0f); return }
        var lo = 0f; var hi = 1f
        val a = lab.g; val b = lab.b
        repeat(10) {
            val mid = (lo + hi) / 2f
            ColorMath.oklabToLinearSrgb(tmpLab.set(l, a * mid, b * mid), out)
            if (inGamut(out)) lo = mid else hi = mid
        }
        ColorMath.oklabToLinearSrgb(tmpLab.set(l, a * lo, b * lo), out)
        out.set(out.r.coerceIn(0f, 1f), out.g.coerceIn(0f, 1f), out.b.coerceIn(0f, 1f))
    }

    private fun inGamut(c: Rgb): Boolean {
        val e = 1e-4f
        return c.r >= -e && c.g >= -e && c.b >= -e && c.r <= 1f + e && c.g <= 1f + e && c.b <= 1f + e
    }

    companion object {
        /** Oklab hue/chroma/lightness window covering typical human skin across ethnicities. */
        // Measured on 21 real faces (HDR+ dataset): Oklab hue 14-52 degrees (median 34), chroma 0.03-0.10,
        // lightness 0.28-0.78. The window used to be centred at 52 degrees and started at lightness 0.25-0.4,
        // so it covered only about half of real skin.
        const val SKIN_HUE_DEG = 36f
        /** Skin may get at most this much more colourful (Oklab chroma) than the photo had it. */
        const val SKIN_CHROMA_LIMIT = 1.12f
        const val SKIN_HUE_SIGMA = 18f

        fun skinWeight(l: Float, a: Float, b: Float): Float {
            val c = sqrt(a * a + b * b)
            if (c < 0.015f || c > 0.2f) return 0f
            val h = ColorMath.hueDeg(a, b)
            val hw = ColorMath.gaussian(ColorMath.hueDistance(h, SKIN_HUE_DEG), SKIN_HUE_SIGMA)
            val cw = ColorMath.smoothstep(0.015f, 0.035f, c) * (1f - ColorMath.smoothstep(0.13f, 0.2f, c))
            val lw = ColorMath.smoothstep(0.15f, 0.3f, l) * (1f - ColorMath.smoothstep(0.92f, 0.99f, l))
            return hw * cw * lw
        }
    }
}
