package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.*
import org.junit.Test

class PeopleShutterTest {
    private val front = TestDevices.flagshipWide.copy(apertures = listOf(2.2f))

    @Test fun brightFoodCourtSelfieGetsAFastShutter() {
        // S25 front camera, 25 Dec: ISO 47 at 1/33 s with two faces; the card warned of shake.
        val p = PeopleShutter.plan(47, 30_303_030L, front, people = true, focalEq35 = 25.0)!!
        assertEquals(1e9 / 100, p.shutterNs.toDouble(), 1e5) // a whole 50 Hz cycle, like the stock camera
        assertTrue("iso ${p.iso}", p.iso in 125..160) // same exposure: 47 x 100/33 = 142
    }

    @Test fun noPeopleOrAlreadyFastStaysAuto() {
        assertNull(PeopleShutter.plan(47, 30_303_030L, front, people = false))
        assertNull(PeopleShutter.plan(100, 8_000_000L, front, people = true))
    }

    @Test fun dimRoomIsLeftToTheNightMerge() {
        // ISO 1600 at 1/30 s: 1/125 s would need ISO 6400, so nothing is gained here.
        assertNull(PeopleShutter.plan(1600, 33_000_000L, front, people = true))
    }

    @Test fun inBetweenUsesTheIsoCapAndAFasterShutter() {
        // ISO 400 at 1/30 s: ISO 800 gives 1/60 s... still slower than 1/70, so no gain claimed.
        assertNull(PeopleShutter.plan(400, 33_000_000L, front, people = true))
        // ISO 200 at 1/40 s: ISO 800 at 1/160 is more than needed; 1/100 s at ISO 500.
        val p = PeopleShutter.plan(200, 25_000_000L, front, people = true)!!
        assertEquals(1e9 / 100, p.shutterNs.toDouble(), 1e5)
        assertTrue("iso ${p.iso}", p.iso in 450..560)
    }

    @Test fun cinemaScreenGetsOneFrameAtAbout1_50() {
        // S25 in a cinema: AE chose ISO 533 at 1/33 s.
        val p = PeopleShutter.screen(533, 30_303_030L, TestDevices.flagshipWide)!!
        assertTrue(p.forScreen)
        assertEquals(1e9 / 50, p.shutterNs.toDouble(), 1e6)
        assertTrue("iso ${p.iso}", p.iso in 750..850)
        assertNull("already fast enough", PeopleShutter.screen(533, 10_000_000L, TestDevices.flagshipWide))
    }
}
