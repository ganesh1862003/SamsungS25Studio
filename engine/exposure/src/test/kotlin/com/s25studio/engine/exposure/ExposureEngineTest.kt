package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ExposureEngineTest {
    private val lens = TestDevices.flagshipWide

    @Test fun sunny16() {
        // f/16, 1/100 s, ISO 100 -> EV 14.6
        assertEquals(14.64, ExposureEngine.ev100(16.0, 0.01, 100), 0.05)
    }

    @Test fun brightSceneUsesBaseIsoAndFastShutter() {
        val s = ExposureEngine.solve(14.0, lens, 1f, ExposureIntent())
        assertEquals(50, s.iso)
        assertTrue(s.shutterNs < 1_000_000L)
        assertEquals(0.0, s.underexposureEv, 0.01)
    }

    @Test fun dimSceneHandheldRaisesIso() {
        val s = ExposureEngine.solve(1.0, lens, 1f, ExposureIntent(stabilizationFactor = 4.0))
        assertTrue("iso ${s.iso}", s.iso > 400)
        // handheld limit with OIS factor 4 at ~23mm eq is ~1/6 s
        assertTrue(s.shutterNs <= 200_000_000L)
    }

    @Test fun subjectMotionCapsShutter() {
        val s = ExposureEngine.solve(10.0, lens, 1f, ExposureIntent(maxShutterForSubjectS = 1.0 / 1000))
        assertTrue(s.shutterNs <= 1_100_000L)
        assertTrue(ExposureSolution.Limit.SUBJECT_MOTION in s.limitedBy)
    }

    @Test fun tripodNightPrefersLowIso() {
        val s = ExposureEngine.solve(0.0, lens, 1f, ExposureIntent(tripod = true))
        assertTrue(s.iso <= 100)
        assertTrue(s.shutterNs >= 1_000_000_000L)
    }

    @Test fun veryDarkHitsIsoLimitAndReportsUnderexposure() {
        val s = ExposureEngine.solve(-4.0, lens, 1f, ExposureIntent(maxIso = 1600))
        assertEquals(1600, s.iso)
        assertTrue("positive = darker than target", s.underexposureEv > 1.0)
        assertTrue(ExposureSolution.Limit.MAX_ISO in s.limitedBy)
    }

    @Test fun astroRuleIsReasonable() {
        val t = ExposureEngine.astroMaxShutterS(lens)
        assertTrue("t=$t", t in 3.0..25.0)
    }

    @Test fun stopsClampedToHardware() {
        val stops = ExposureEngine.shutterStopsFor(lens)
        assertTrue(stops.isNotEmpty())
        assertTrue(stops.all { it in 10_000L..30_000_000_000L })
        assertTrue(ExposureEngine.isoStopsFor(lens).all { it in 50..3200 })
        assertTrue(ExposureEngine.isoStopsFor(TestDevices.basicLens).isEmpty())
    }

    @Test fun evIndexing() {
        assertEquals(6, ExposureEngine.evToCompensationIndex(1f, lens))
        assertEquals(12, ExposureEngine.evToCompensationIndex(5f, lens))
    }

    @Test fun bracket() {
        val b = ExposureEngine.bracketShutters(10_000_000L, listOf(-2f, 0f, 2f), lens)
        assertEquals(listOf(2_500_000L, 10_000_000L, 40_000_000L), b)
    }

    @Test fun aBracketTakesNoFrameTwiceAtTheFastestShutter() {
        val fastest = lens.exposureTimeRangeNs!!.lower; val evs = listOf(-4f, -2f, -1f, 0f)
        assertEquals(evs, ExposureEngine.distinctBracket(10_000_000L, evs, lens))
        assertEquals(listOf(-2f, -1f, 0f), ExposureEngine.distinctBracket(fastest * 4, evs, lens))
        assertEquals(listOf(0f), ExposureEngine.distinctBracket(fastest, evs, lens))
    }

    @Test fun snapping() {
        assertEquals(1600, ExposureEngine.snapIso(1500))
        assertTrue(abs(ExposureEngine.snapShutterS(0.0041) - 1.0 / 250) < 1e-9)
    }

    @Test fun matchManualSlowsShutterToHandheldBeforeHighIso() {
        // Dim restaurant, EV 4.7, from 1/125 s: the shutter slows (to ~1/60 s) so ISO stays near 800.
        val (iso, t) = ExposureEngine.matchManual(4.7, lens, 8_000_000L)!!
        val ev = ExposureEngine.sceneEv100FromReadout(lens.apertures.first(), t, iso)
        assertEquals(4.7, ev, 0.4)
        assertTrue("shutter ${t / 1e6} ms", t in 12_000_000L..34_000_000L && iso <= 1000)
        // Bright daylight, EV 15: ISO bottoms out and the shutter speeds up.
        val (iso2, t2) = ExposureEngine.matchManual(15.0, lens, 33_333_333L)!!
        assertEquals(15.0, ExposureEngine.sceneEv100FromReadout(lens.apertures.first(), t2, iso2), 0.4)
        assertTrue(t2 < 2_000_000L)
    }
}
