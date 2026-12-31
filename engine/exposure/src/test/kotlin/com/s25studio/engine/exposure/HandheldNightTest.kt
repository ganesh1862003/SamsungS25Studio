package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.log2

class HandheldNightTest {
    private val lens = TestDevices.flagshipWide

    @Test fun restaurantShotBecomesShortFrames() {
        // S25, 2026-12-23: Auto Scene used ISO 7227 at 1/25 s with two faces in view; the photo was soft.
        val p = HandheldNight.plan(7227, 40_000_000L, lens, people = true)!!
        assertEquals(1e9 / 50, p.shutterNs.toDouble(), 1e6) // whole 10 ms: no 50 Hz banding
        assertTrue(p.frames >= 4)
        // Total light (frame ISO x time x gain) matches what auto exposure wanted, within a third of a stop
        // unless the gain cap kicks in.
        val got = p.iso * p.shutterNs / 1e9 * Math.pow(2.0, p.gainEv)
        assertTrue("gain ${p.gainEv}", p.gainEv <= HandheldNight.MAX_GAIN_EV)
        if (p.gainEv < HandheldNight.MAX_GAIN_EV) assertEquals(0.0, log2(got / (7227 * 0.04)), 0.34)
    }

    @Test fun brightOrFastShotsStaySingle() {
        assertNull(HandheldNight.plan(100, 8_000_000L, lens, people = false))
        assertNull(HandheldNight.plan(3200, 12_500_000L, lens, people = false)) // already 1/80
        assertNull(HandheldNight.plan(400, 40_000_000L, lens, people = false))  // slow but low ISO: decent light
    }

    @Test fun dimPortraitAtASixtiethIsMerged() {
        // S25, 30 Dec: ISO 3182 at 1/60 s, which the camera reports as 16,666,666 ns.
        for (ns in listOf(16_666_666L, 16_666_667L)) {
            val p = HandheldNight.plan(3182, ns, lens, people = true, focalEq35 = 23.0)!!
            assertTrue(p.frames >= 4); assertEquals(20_000_000L, p.shutterNs); assertEquals(0.0, p.gainEv, 0.05)
        }
    }

    @Test fun nightStreetIsMergedHoweverAutoSplitsTheLight() {
        // S25, 25 Dec 01:05: a night street at ISO 2343, 1/33 s came out as one grainy frame.
        assertNotNull(HandheldNight.plan(2343, 30_000_000L, lens, people = false))
        // The live view a moment earlier may read just under ISO 1600 at 1/40 s: same light, still merged.
        assertNotNull(HandheldNight.plan(1500, 25_000_000L, lens, people = false))
    }

    @Test fun zoomedInSlowShotIsSplitEvenAtModestIso() {
        // S25 at 3x (69 mm eq): Auto took 1/8 s at ISO 800 of the moon; it came out doubled.
        val p = HandheldNight.plan(800, 125_000_000L, lens, people = false, focalEq35 = 69.0)!!
        assertTrue("frame shutter ${p.shutterNs}", p.shutterNs <= 1_000_000_000L / 50 + 1)
        // At 1x a 1/30 s, ISO 400 shot is still fine as one frame.
        assertNull(HandheldNight.plan(400, 33_000_000L, lens, people = false, focalEq35 = 23.0))
    }

    @Test fun washedOutHighlightsGetNoLift() {
        // S25, 25 Dec: a cake on a white plate, 5% washed out, was merged with +0.5 EV.
        val p = HandheldNight.plan(3200, 40_000_000L, lens, people = false, focalEq35 = 69.0, highlightClip = 0.05f)!!
        assertEquals(0.0, p.gainEv, 1e-9)
    }
}
