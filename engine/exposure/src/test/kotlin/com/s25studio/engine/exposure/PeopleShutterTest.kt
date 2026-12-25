package com.s25studio.engine.exposure

import com.s25studio.core.model.TestDevices
import org.junit.Assert.*
import org.junit.Test

class PeopleShutterTest {
    private val front = TestDevices.flagshipWide.copy(apertures = listOf(2.2f))

    @Test fun brightFoodCourtSelfieGetsAFastShutter() {
        // S25 front camera, 25 Dec: ISO 47 at 1/33 s with two faces; the card warned of shake.
        val p = PeopleShutter.plan(47, 30_303_030L, front, people = true, focalEq35 = 25.0)!!
        assertEquals(1e9 / 125, p.shutterNs.toDouble(), 1e5)
        assertTrue("iso ${p.iso}", p.iso in 160..200) // same exposure: 47 x 125/33 = 178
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
        // ISO 400 at 1/30 s: ISO 800 gives 1/60 s... still slower than 1/90, so no gain claimed.
        assertNull(PeopleShutter.plan(400, 33_000_000L, front, people = true))
        // ISO 200 at 1/40 s: ISO 800 at 1/160 is more than needed; 1/125 s at ISO 640.
        val p = PeopleShutter.plan(200, 25_000_000L, front, people = true)!!
        assertEquals(1e9 / 125, p.shutterNs.toDouble(), 1e5)
        assertTrue(p.iso in 600..700)
    }
}
