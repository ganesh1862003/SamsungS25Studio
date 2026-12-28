package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrPlanTest {
    private val s25 = TestDevices.GalaxyS25

    /** The stall of 28 Dec: ISO 1140, 1/33 s. Every light, lens and zoom: no frame slower than the hand holds. */
    @Test fun noFrameIsTooSlowForTheHand() {
        for ((lens, zooms) in listOf(s25.wide to listOf(1f, 2f), s25.tele to listOf(3f, 10f))) for (zoom in zooms) for (light in listOf(0.05, 0.5, 2.0, 8.0, 20.0, 35.0, 60.0, 100.0)) {
            val focal = 22.5 * zoom; val t = if (light < 2) 1.0 / 100 else 1.0 / 33; val iso = (light / t).toInt().coerceIn(50, 3200); val ns = (t * 1e9).toLong()
            val auto = if (light < 0.5) 50 to (light / 50 * 1e9).toLong() else iso to ns
            val night = HandheldNight.plan(auto.first, auto.second, lens, false, focal)
            val p = HdrPlan.plan(auto.first, auto.second, lens, focal, night)
            val slowest = ExposureEngine.bracketShutters(p.shutterNs, p.evs, lens).max()
            assertTrue("$zoom x, light $light: $p", slowest <= maxOf(auto.second, 20_200_000L))
            assertTrue(0f in p.evs)
        }
        val stall = HdrPlan.plan(1140, 30_000_000L, s25.wide, 22.5, HandheldNight.plan(1140, 30_000_000L, s25.wide, false, 22.5))
        assertEquals(listOf(-2f, 0f), stall.evs); assertTrue("$stall", stall.shutterNs <= 20_000_000L && stall.normalFrames > 1)
    }

    @Test fun daylightKeepsTheBrightFrame() =
        assertEquals(listOf(-2f, 0f, 2f), HdrPlan.plan(50, 1_000_000L, s25.wide, 22.5).evs)

    @Test fun aDarkerFrameOnlyWhileTheDarkestIsWhite() {
        val l = s25.wide; val evs = listOf(-2f, 0f)
        assertEquals(-4f, HdrPlan.darker(evs, 0.04f, 20_000_000L, l)!!, 0f)
        assertNull(HdrPlan.darker(evs, 0.001f, 20_000_000L, l))
        assertNull("already four stops down", HdrPlan.darker(listOf(-4f, -2f, 0f), 0.04f, 20_000_000L, l))
        assertNull("no faster shutter left", HdrPlan.darker(evs, 0.04f, l.exposureTimeRangeNs!!.lower * 3, l))
    }
}
