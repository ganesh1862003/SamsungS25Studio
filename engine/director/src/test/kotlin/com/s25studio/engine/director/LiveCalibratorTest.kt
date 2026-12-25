package com.s25studio.engine.director

import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SensorReadout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCalibratorTest {
    private fun stats(mean: Float, hi: Float = 0f, lo: Float = 0f) =
        FrameStats(meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi, shadowClipFraction = lo,
            p05 = 0f, p50 = mean, p95 = 1f, sharpness = 0.1f, noiseSigma = 0.01f, meanR = mean, meanG = mean, meanB = mean,
            surroundToCenterRatio = 1f, topToBottomRatio = 1f, frameDifference = 0f)

    // S25 main camera: f/1.8.
    private val readout = SensorReadout(iso = 100, exposureNs = 10_000_000L, apertureF = 1.8f)

    @Test fun autoExposureTrustsReadout() {
        val ev = LiveCalibrator.meter(readout, 1.8f, stats(0.9f), manualExposure = false)!!
        assertEquals(LiveCalibrator.meter(readout, 1.8f, null, false)!!, ev, 1e-9)
    }

    @Test fun manualExposureUsesFrameBrightness() {
        val atGrey = LiveCalibrator.meter(readout, 1.8f, stats(0.4613f), manualExposure = true)!!
        val oneStopOver = LiveCalibrator.meter(readout, 1.8f, stats(0.6308f), manualExposure = true)!!
        assertEquals(1.0, oneStopOver - atGrey, 0.1)
        val dark = LiveCalibrator.meter(readout, 1.8f, stats(0.02f, lo = 0.7f), manualExposure = true)!!
        assertTrue(atGrey - dark >= 1.5)
    }

    @Test fun aBrightWindowBehindSomeoneDoesNotDarkenThem() {
        // Front camera in a car: 18% of the view is white window, the person and the car interior sit at
        // mid-grey (median 0.46). The average says "1 stop too bright"; following it darkened the face.
        val window = stats(0.6f, hi = 0.18f).copy(p50 = 0.4613f)
        val off = LiveCalibrator.brightnessOffsetEv(window)
        assertEquals(0.0, off, 0.15)
        // A whole bright scene (snow, a white wall) still reads bright.
        assertTrue(LiveCalibrator.brightnessOffsetEv(stats(0.85f, hi = 0.25f).copy(p50 = 0.8f)) >= 1.5)
    }

    @Test fun compensationIsUndoneUnderAe() {
        val plain = LiveCalibrator.meter(readout, 1.8f, null, false)!!
        val biased = LiveCalibrator.meter(readout, 1.8f, null, false, evCompensation = 1f)!!
        assertEquals(1.0, biased - plain, 1e-9)
    }

    @Test fun sustainedChangeTriggersOnceAndFlickerDoesNot() {
        val c = LiveCalibrator()
        assertNull(c.update(8.0, LightingProfile.INDOOR_WARM, 0))
        c.markApplied(8.0, LightingProfile.INDOOR_WARM, 0)
        // One bright frame (a lamp swings into view) then back: no recalibration.
        assertNull(c.update(11.0, LightingProfile.INDOOR_WARM, 2000))
        assertNull(c.update(8.0, LightingProfile.INDOOR_WARM, 2500))
        assertNull(c.update(8.0, LightingProfile.INDOOR_WARM, 3000))
        // Walk outside: sustained +5 EV.
        var d: LiveCalibrator.Decision? = null
        var t = 3500L
        repeat(6) { if (d == null) d = c.update(13.0, LightingProfile.OVERCAST, t); t += 500 }
        assertNotNull(d)
        assertTrue(d!!.reason, d!!.reason.contains("Overcast"))
        // Settled: no further triggers while the scene stays put.
        repeat(6) { assertNull(c.update(13.0, LightingProfile.OVERCAST, t)); t += 500 }
    }

    @Test fun respectsMinimumInterval() {
        val c = LiveCalibrator(minIntervalMs = 10_000)
        c.update(8.0, null, 0); c.markApplied(8.0, null, 0)
        assertNull(c.update(12.0, null, 500)); assertNull(c.update(12.0, null, 1000)); assertNull(c.update(12.0, null, 1500))
        assertNotNull(generateSequence(11_000L) { it + 500 }.take(5).firstNotNullOfOrNull { c.update(12.0, null, it) })
    }
}
