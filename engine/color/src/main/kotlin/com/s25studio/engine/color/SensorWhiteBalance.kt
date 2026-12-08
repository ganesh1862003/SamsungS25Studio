package com.s25studio.engine.color

import com.s25studio.core.model.ColorCalibration
import kotlin.math.abs
import kotlin.math.ln

/**
 * Colour temperature <-> white-balance gains using the sensor's own calibration (the DNG method):
 * the camera-space colour of a white at temperature T is CC(T) * CM(T) * XYZ_white(T), where the
 * colour matrix CM is interpolated in inverse temperature between the sensor's two reference
 * illuminants. Gains are the reciprocal of that neutral.
 *
 * This replaces mapping raw sensor gains onto sRGB white points, which ignores the sensor's
 * spectral response and gave values that were far off on real phones (e.g. a strongly blue cast
 * when "3200K" was requested under warm indoor light).
 */
class SensorWhiteBalance(private val cal: ColorCalibration) {
    private val cm1 = cal.colorMatrix1.toFloatArray()
    private val cm2 = cal.colorMatrix2?.toFloatArray()
    private val cc1 = cal.calibration1?.toFloatArray()
    private val cc2 = cal.calibration2?.toFloatArray()

    /** Camera-space neutral (green = 1) for a white light at [kelvin]. */
    fun neutral(kelvin: Float): FloatArray {
        val w = weight(kelvin)
        val cm = mix(cm1, cm2 ?: cm1, w)
        val cc = when { cc1 != null && cc2 != null -> mix(cc1, cc2, w); cc1 != null -> cc1; else -> null }
        val (x, y) = ColorMath.cctToXy(kelvin)
        val xyz = floatArrayOf((x / y).toFloat(), 1f, ((1 - x - y) / y).toFloat())
        var n = mul(cm, xyz)
        if (cc != null) n = mul(cc, n)
        val g = n[1].takeIf { abs(it) > 1e-6f } ?: 1f
        return floatArrayOf(n[0] / g, 1f, n[2] / g)
    }

    /** COLOR_CORRECTION_GAINS-style gains (R, G, B; G = 1) that make a [kelvin] light neutral. */
    fun gains(kelvin: Float): FloatArray {
        val n = neutral(kelvin)
        return floatArrayOf(1f / n[0].coerceAtLeast(1e-4f), 1f, 1f / n[2].coerceAtLeast(1e-4f))
    }

    /** Colour temperature whose neutral best matches the camera's white-balance gains. */
    fun kelvinFromGains(rGain: Float, gGain: Float, bGain: Float): Int {
        val r = rGain / gGain; val b = bGain / gGain
        var best = 5000; var bestErr = Double.MAX_VALUE
        // Search in mireds (perceptually even): 1700K .. 12000K.
        var mired = 1e6 / 12000
        while (mired <= 1e6 / 1700) {
            val k = (1e6 / mired).toFloat()
            val g = gains(k)
            val err = sq(ln(g[0] / r.toDouble())) + sq(ln(g[2] / b.toDouble()))
            if (err < bestErr) { bestErr = err; best = k.toInt() }
            mired += 2.0
        }
        return (best + 50) / 100 * 100
    }

    private fun weight(kelvin: Float): Float {
        val t2 = cal.illuminant2Kelvin ?: return 0f
        val t1 = cal.illuminant1Kelvin
        if (cm2 == null || t1 == t2) return 0f
        val inv = 1f / kelvin; val i1 = 1f / t1; val i2 = 1f / t2
        return ((inv - i1) / (i2 - i1)).coerceIn(0f, 1f)
    }

    companion object {
        /** Camera2 SENSOR_REFERENCE_ILLUMINANT codes to colour temperature. */
        fun illuminantKelvin(code: Int): Float? = when (code) {
            1 -> 6500f; 2 -> 4200f; 3 -> 2856f; 4 -> 5500f; 9 -> 5500f; 10 -> 6500f; 11 -> 7500f
            12 -> 6430f; 13 -> 5000f; 14 -> 4150f; 15 -> 3525f; 17 -> 2856f; 18 -> 4874f; 19 -> 6774f
            20 -> 5503f; 21 -> 6504f; 22 -> 7504f; 23 -> 5003f; 24 -> 3200f
            else -> null
        }

        private fun sq(v: Double) = v * v
        private fun mix(a: FloatArray, b: FloatArray, w: Float) = FloatArray(9) { a[it] + (b[it] - a[it]) * w }
        private fun mul(m: FloatArray, v: FloatArray) = floatArrayOf(
            m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
            m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
            m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
        )
    }
}
