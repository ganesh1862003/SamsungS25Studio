package com.s25studio.engine.color

import com.s25studio.core.model.ColorCalibration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorWhiteBalanceTest {
    // An idealised sensor whose native space is linear sRGB (XYZ -> sRGB), calibrated at A and D65.
    private val xyzToSrgb = listOf(3.2404542f, -1.5371385f, -0.4985314f, -0.9692660f, 1.8760108f, 0.0415560f, 0.0556434f, -0.2040259f, 1.0572252f)
    private val srgbSensor = SensorWhiteBalance(ColorCalibration(xyzToSrgb, 2856f, xyzToSrgb, 6504f))

    // A sensor with a much stronger red/blue imbalance than sRGB, as real Bayer sensors have.
    private val realisticCm = listOf(0.9f, -0.25f, -0.1f, -0.45f, 1.35f, 0.08f, -0.05f, 0.18f, 0.55f)
    private val realistic = SensorWhiteBalance(ColorCalibration(realisticCm.map { it * 0.9f }, 2856f, realisticCm, 6504f))

    @Test fun nearNeutralAt6500KOnAnSrgbSensor() {
        // The Planckian 6500K white is slightly off D65 (sRGB's white), so gains are near, not exactly, 1.
        val g = srgbSensor.gains(6504f)
        assertEquals(1f, g[0], 0.08f); assertEquals(1f, g[2], 0.08f)
    }

    @Test fun warmLightNeedsLessRedMoreBlue() {
        val g = srgbSensor.gains(3200f)
        assertTrue(g[0] < 1f && g[2] > 1f)
        // Matches the sRGB-based formula on a sensor that really is sRGB.
        val ref = ColorMath.whiteBalanceGains(3200f)
        assertEquals(ref[0], g[0], 0.03f); assertEquals(ref[2], g[2], 0.05f)
    }

    @Test fun roundTripThroughGainsOnBothSensors() {
        for (s in listOf(srgbSensor, realistic)) for (k in listOf(2700, 3200, 4200, 5500, 6500, 8000)) {
            val g = s.gains(k.toFloat())
            val back = s.kelvinFromGains(g[0], g[1], g[2])
            assertEquals("round trip $k", k.toDouble(), back.toDouble(), k * 0.04)
        }
    }

    @Test fun uncalibratedMappingWouldBeWrongOnARealisticSensor() {
        // The old approach read sensor gains as if they were sRGB gains. On a realistic sensor the
        // gains for daylight are far from 1, so that mapping lands on the wrong temperature.
        val daylightGains = realistic.gains(5500f)
        val naive = com.s25studio.engine.color.ColorMath.whiteBalanceGains(5500f)
        assertTrue(kotlin.math.abs(daylightGains[2] / daylightGains[0] - naive[2] / naive[0]) > 0.2f)
    }

    @Test fun illuminantCodes() {
        assertEquals(2856f, SensorWhiteBalance.illuminantKelvin(17)!!, 0f)
        assertEquals(6504f, SensorWhiteBalance.illuminantKelvin(21)!!, 0f)
    }
}
