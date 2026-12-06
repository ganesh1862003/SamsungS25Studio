package com.s25studio.engine.color

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Small mutable RGB triple used in hot loops to avoid allocation. */
class Rgb(var r: Float = 0f, var g: Float = 0f, var b: Float = 0f) {
    fun set(r: Float, g: Float, b: Float): Rgb { this.r = r; this.g = g; this.b = b; return this }
    fun copyFrom(o: Rgb): Rgb = set(o.r, o.g, o.b)
    override fun toString() = "Rgb(%.4f, %.4f, %.4f)".format(r, g, b)
}

/**
 * Colour-science primitives: sRGB transfer, luminance, Oklab, CAT02 chromatic adaptation
 * and correlated colour temperature to chromaticity.
 */
object ColorMath {
    fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

    fun linearToSrgb(c: Float): Float {
        val x = c.coerceAtLeast(0f)
        return if (x <= 0.0031308f) x * 12.92f else (1.055 * x.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }

    /** Rec.709 / sRGB luminance from linear RGB. */
    fun luminance(r: Float, g: Float, b: Float): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    // ---- Oklab (Björn Ottosson, 2020), operating on linear sRGB ----
    fun linearSrgbToOklab(c: Rgb, out: Rgb): Rgb {
        val l = cbrt(0.4122214708f * c.r + 0.5363325363f * c.g + 0.0514459929f * c.b)
        val m = cbrt(0.2119034982f * c.r + 0.6806995451f * c.g + 0.1073969566f * c.b)
        val s = cbrt(0.0883024619f * c.r + 0.2817188376f * c.g + 0.6299787005f * c.b)
        return out.set(
            0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s,
            1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s,
            0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s,
        )
    }

    fun oklabToLinearSrgb(c: Rgb, out: Rgb): Rgb {
        val l_ = c.r + 0.3963377774f * c.g + 0.2158037573f * c.b
        val m_ = c.r - 0.1055613458f * c.g - 0.0638541728f * c.b
        val s_ = c.r - 0.0894841775f * c.g - 1.2914855480f * c.b
        val l = l_ * l_ * l_
        val m = m_ * m_ * m_
        val s = s_ * s_ * s_
        return out.set(
            4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s,
            -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s,
            -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s,
        )
    }

    fun chroma(a: Float, b: Float) = sqrt(a * a + b * b)

    /** Hue in degrees [0, 360). */
    fun hueDeg(a: Float, b: Float): Float {
        val h = Math.toDegrees(atan2(b.toDouble(), a.toDouble())).toFloat()
        return if (h < 0) h + 360f else h
    }

    fun abFromLch(c: Float, hDeg: Float, out: FloatArray) {
        val r = Math.toRadians(hDeg.toDouble())
        out[0] = (c * cos(r)).toFloat(); out[1] = (c * sin(r)).toFloat()
    }

    /** Signed shortest angular distance between two hues, degrees. */
    fun hueDistance(a: Float, b: Float): Float {
        var d = (a - b) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun gaussian(x: Float, sigma: Float): Float = exp(-(x * x) / (2f * sigma * sigma))

    fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    // ---- Correlated colour temperature ----

    /** CIE daylight / Planckian locus approximation (Kim et al. cubic spline), valid 1667K–25000K. */
    fun cctToXy(kelvin: Float): Pair<Double, Double> {
        val t = kelvin.toDouble().coerceIn(1667.0, 25000.0)
        val x = when {
            t <= 4000 -> -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
            else -> -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        }
        val y = when {
            t <= 2222 -> -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
            t <= 4000 -> -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }
        return x to y
    }

    /** Linear-sRGB colour of a white at [kelvin] with luminance 1 (may be out of gamut). */
    fun kelvinToLinearSrgb(kelvin: Float, tint: Float = 0f): FloatArray {
        var (x, y) = cctToXy(kelvin)
        // Tint moves perpendicular to the locus, approximated along the green-magenta axis in xy.
        y += tint * 0.0005
        val yy = 1.0
        val xx = x / y * yy
        val zz = (1 - x - y) / y * yy
        val r = 3.2404542 * xx - 1.5371385 * yy - 0.4985314 * zz
        val g = -0.9692660 * xx + 1.8760108 * yy + 0.0415560 * zz
        val b = 0.0556434 * xx - 0.2040259 * yy + 1.0572252 * zz
        return floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat())
    }

    /**
     * Per-channel white-balance gains (normalised to G = 1) that neutralise a light source of
     * [kelvin]. Used for manual WB on top of camera output and as COLOR_CORRECTION_GAINS
     * approximation when the HAL supports manual post-processing.
     */
    fun whiteBalanceGains(kelvin: Float, tint: Float = 0f): FloatArray {
        val w = kelvinToLinearSrgb(kelvin, tint)
        return floatArrayOf(w[1] / w[0], 1f, w[1] / w[2])
    }

    // CAT02 matrices for von Kries adaptation in a sharpened cone space.
    private val M_CAT02 = floatArrayOf(
        0.7328f, 0.4296f, -0.1624f,
        -0.7036f, 1.6975f, 0.0061f,
        0.0030f, 0.0136f, 0.9834f,
    )
    private val M_SRGB_TO_XYZ = floatArrayOf(
        0.4124564f, 0.3575761f, 0.1804375f,
        0.2126729f, 0.7151522f, 0.0721750f,
        0.0193339f, 0.1191920f, 0.9503041f,
    )

    /**
     * 3x3 matrix (row-major) adapting linear sRGB from a scene lit by [fromK] to appear as if lit
     * by [toK], using CAT02. Used by temperature/tint editing so colour shifts are physically based
     * rather than simple channel gains.
     */
    fun adaptationMatrix(fromK: Float, fromTint: Float, toK: Float, toTint: Float): FloatArray {
        val src = kelvinToLinearSrgb(fromK, fromTint)
        val dst = kelvinToLinearSrgb(toK, toTint)
        val m = mul(M_CAT02, M_SRGB_TO_XYZ)
        val mInv = invert(m)
        val s = apply(m, src)
        val d = apply(m, dst)
        val diag = floatArrayOf(d[0] / s[0], 0f, 0f, 0f, d[1] / s[1], 0f, 0f, 0f, d[2] / s[2])
        val full = mul(mInv, mul(diag, m))
        // Normalise so that mid-grey luminance is preserved.
        val grey = apply(full, floatArrayOf(0.18f, 0.18f, 0.18f))
        val k = 0.18f / luminance(grey[0], grey[1], grey[2])
        return FloatArray(9) { full[it] * k }
    }

    fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(9) { i ->
        val r = i / 3; val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

    fun apply(m: FloatArray, v: FloatArray): FloatArray = floatArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
    )

    fun invert(m: FloatArray): FloatArray {
        val a = m[0]; val b = m[1]; val c = m[2]; val d = m[3]; val e = m[4]; val f = m[5]; val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        require(kotlin.math.abs(det) > 1e-9f) { "Singular matrix" }
        val inv = 1f / det
        return floatArrayOf(
            (e * i - f * h) * inv, (c * h - b * i) * inv, (b * f - c * e) * inv,
            (f * g - d * i) * inv, (a * i - c * g) * inv, (c * d - a * f) * inv,
            (d * h - e * g) * inv, (b * g - a * h) * inv, (a * e - b * d) * inv,
        )
    }

    val IDENTITY3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
}
