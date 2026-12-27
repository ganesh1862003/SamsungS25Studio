package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusPointTest {
    /** A sensor frame of 4x3 pixels turned [rotation] degrees clockwise, pixel by pixel, as the phone shows it. */
    private fun rotate(u: Int, v: Int, w: Int, h: Int, rotation: Int): Pair<Int, Int> = when (rotation) {
        90 -> (h - 1 - v) to u
        180 -> (w - 1 - u) to (h - 1 - v)
        270 -> v to (w - 1 - u)
        else -> u to v
    }

    @Test fun aPointInTheUprightPictureIsTheSameSpotOnTheSensor() {
        val w = 4; val h = 3
        for (r in listOf(0, 90, 180, 270)) for (u in 0 until w) for (v in 0 until h) {
            val (x, y) = rotate(u, v, w, h, r)
            val uw = if (r % 180 == 0) w else h; val uh = if (r % 180 == 0) h else w
            val (su, sv) = FocusPoint.toSensor((x + 0.5f) / uw, (y + 0.5f) / uh, r)
            assertEquals("r=$r u", (u + 0.5f) / w, su, 1e-5f)
            assertEquals("r=$r v", (v + 0.5f) / h, sv, 1e-5f)
            val (bx, by) = FocusPoint.toUpright(su, sv, r)
            assertEquals((x + 0.5f) / uw, bx, 1e-5f); assertEquals((y + 0.5f) / uh, by, 1e-5f)
        }
    }

    @Test fun theCentreStaysTheCentre() {
        for (r in listOf(0, 90, 180, 270, -90, 450)) assertEquals(0.5f to 0.5f, FocusPoint.toSensor(0.5f, 0.5f, r))
    }

    @Test fun onAPortraitS25TheTopOfThePictureIsTheSensorsLeft() {
        // Back camera, sensor turned 90 degrees: the top edge of the portrait view is the sensor's left edge.
        val (u, v) = FocusPoint.toSensor(0.5f, 0f, 90)
        assertEquals(0f, u, 1e-6f); assertEquals(0.5f, v, 1e-6f)
    }
}
