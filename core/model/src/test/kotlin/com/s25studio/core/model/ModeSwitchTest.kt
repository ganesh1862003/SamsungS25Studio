package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Going from a preset's mode to any other mode leaves nothing of the preset behind, and everything the user locked. */
class ModeSwitchTest {
    private val food = CaptureSettings(iso = 400, shutterNs = 8_000_000L, exposureCompensationEv = 0.3f, whiteBalance = WhiteBalance.Kelvin(3200), focus = FocusStrategy.Single,
        metering = MeteringMode.SPOT, zoomRatio = 2f, format = ImageFormat.RAW_PLUS_JPEG, look = LookId.VIB, lookIntensity = 0.7f, flash = true)

    @Test fun nothingOfThePresetStays() {
        for (m in CameraMode.entries - CameraMode.PRO_MANUAL) {
            val s = ModeSwitch.start(food, m, ManualLocks(), LookId.NAT, 1f, leavingFlash = true)
            assertEquals("$m", CaptureSettings(zoomRatio = 2f, drive = m.defaultDrive), s)
        }
    }

    @Test fun whatTheUserLockedStays() {
        val all = ManualLocks(true, true, true, true, true, true, true, true, true)
        for (m in CameraMode.entries) assertEquals("$m", food.copy(drive = m.defaultDrive), ModeSwitch.start(food, m, all, LookId.NAT, 1f))
        val look = ModeSwitch.start(food, CameraMode.AUTO_SCENE, ManualLocks(look = true), LookId.NAT, 1f)
        assertEquals(LookId.VIB, look.look); assertEquals(0.7f, look.lookIntensity, 0f); assertNull(look.iso)
    }

    @Test fun theUsersFlashStaysAndProManualKeepsItsExposure() {
        assertTrue(ModeSwitch.start(food, CameraMode.AUTO_SCENE, ManualLocks(), LookId.NAT, 1f).flash)
        assertFalse(ModeSwitch.start(food, CameraMode.AUTO_SCENE, ManualLocks(), LookId.NAT, 1f, leavingFlash = true).flash)
        assertEquals(400, ModeSwitch.start(food, CameraMode.PRO_MANUAL, ManualLocks(), LookId.NAT, 1f).iso)
    }

    @Test fun onlySingleFocusOnALensThatMovesIsFocusedBeforeTheShot() {
        val s25 = TestDevices.GalaxyS25
        fun needs(f: FocusStrategy, zoom: Float = 1f, flash: Boolean = false) = FocusRange.needsFocusBeforeShot(f, FocusRange.at(s25.device, s25.logical, zoom, SensorReadout()), flash)
        for (z in listOf(1f, 2f, 3f, 10f)) assertTrue("$z", needs(FocusStrategy.Single, z))
        assertFalse("the ultra-wide has fixed focus", needs(FocusStrategy.Single, 0.6f))
        assertFalse("the flash focuses itself", needs(FocusStrategy.Single, flash = true))
        for (f in listOf(FocusStrategy.Continuous, FocusStrategy.SubjectTracking, FocusStrategy.Infinity, FocusStrategy.Hyperfocal, FocusStrategy.Manual(2f))) assertFalse("$f", needs(f))
    }
}
