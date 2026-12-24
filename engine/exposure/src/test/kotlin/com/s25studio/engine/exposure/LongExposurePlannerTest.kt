package com.s25studio.engine.exposure

import com.s25studio.core.model.IntRangeS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongExposurePlannerTest {
    private val s = 1_000_000_000L
    // Galaxy S25 logical back camera, as reported on a real phone: 1/7 s maximum, ISO 25-3200.
    private val s25Max = s / 7
    private val s25Iso = IntRangeS(25, 3200)

    @Test fun twoSecondsOnS25UsesFifteenMaxLengthFrames() {
        val p = LongExposurePlanner.plan(2 * s, s25Max, aeIso = 800, aeShutterNs = s / 30, isoRange = s25Iso)
        assertFalse(p.native)
        assertEquals(15, p.frames)
        assertEquals(s25Max, p.perFrameNs)
        assertEquals(800.0 * 7 / 30, p.iso!!.toDouble(), 2.0) // ~187: same exposure as AE at 1/7 s
        assertEquals(0f, p.overexposureEv, 1e-6f)
        assertTrue(p.coveredNs >= 2 * s)
    }

    @Test fun veryLongRequestIsCapped() {
        val p = LongExposurePlanner.plan(30 * s, s25Max, 400, s / 15, s25Iso)
        assertEquals(LongExposurePlanner.MAX_FRAMES, p.frames)
    }

    @Test fun brightSceneUsesShortCorrectFramesInsteadOfClipping() {
        // Daylight waterfall: AE wants ISO 25 at 1/2000 s. At 1/7 s every frame would be ~8 stops
        // over (pros use a 6-stop ND here). Frames are kept at a correct 1/2000 s instead.
        val p = LongExposurePlanner.plan(2 * s, s25Max, 25, s / 2000, s25Iso, minSensorNs = s / 43858)
        assertEquals(25, p.iso)
        assertEquals(s / 2000.0, p.perFrameNs.toDouble(), s / 2000.0 * 0.05)
        assertEquals(0f, p.overexposureEv, 0.05f)
        assertEquals(15, p.frames)
    }

    @Test fun shortRequestIsNative() {
        val p = LongExposurePlanner.plan(s / 10, s / 4, 400, s / 30, s25Iso)
        assertTrue(p.native)
        assertEquals(1, p.frames)
    }
}
