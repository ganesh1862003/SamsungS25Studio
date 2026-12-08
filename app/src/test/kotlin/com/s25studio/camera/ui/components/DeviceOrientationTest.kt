package com.s25studio.camera.ui.components

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceOrientationTest {
    @Test fun snapsToQuarterTurnsWithHysteresis() {
        assertEquals(0, snapOrientation(10, 0))
        assertEquals(90, snapOrientation(95, 0))
        assertEquals(270, snapOrientation(275, 0))
        // Near the 45-degree boundary the current orientation is kept, so it does not flicker.
        assertEquals(90, snapOrientation(40, 90))
        assertEquals(0, snapOrientation(50, 0))
    }

    @Test fun landscapeMapsToCameraXTargetRotation() {
        assertEquals(Surface.ROTATION_0, surfaceRotationFor(0))
        assertEquals(Surface.ROTATION_270, surfaceRotationFor(90))
        assertEquals(Surface.ROTATION_180, surfaceRotationFor(180))
        assertEquals(Surface.ROTATION_90, surfaceRotationFor(270))
    }
}
