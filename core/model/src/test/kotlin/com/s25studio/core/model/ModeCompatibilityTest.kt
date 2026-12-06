package com.s25studio.core.model

import org.junit.Assert.*
import org.junit.Test

class ModeCompatibilityTest {
    @Test fun flagshipSupportsAllModesWithGyro() {
        val c = ModeCompatibility(TestDevices.flagship, hasGyroscope = true)
        val unavailable = c.evaluateAll().filterNot { it.available }
        assertTrue("unexpected: $unavailable", unavailable.isEmpty())
    }

    @Test fun basicDeviceFallsBack() {
        val c = ModeCompatibility(TestDevices.basic, hasGyroscope = false)
        val raw = c.evaluate(CameraMode.RAW_STUDIO)
        assertFalse(raw.available)
        assertEquals(setOf(Requirement.RAW), raw.missing)
        assertEquals(CameraMode.AUTO_SCENE, raw.alternative)
        val astro = c.evaluate(CameraMode.ASTRO)
        assertFalse(astro.available)
        assertEquals(CameraMode.NIGHT, astro.alternative)
        assertNotNull(astro.note)
        val pano = c.evaluate(CameraMode.PANORAMA)
        assertFalse(pano.available)
        assertEquals(CameraMode.LANDSCAPE, pano.alternative)
    }

    @Test fun equivalentFocalAndRoles() {
        val w = TestDevices.flagshipWide
        assertEquals(23f, w.equivalentFocalLength35mm, 2f)
        assertEquals(LensRole.WIDE, w.role)
        assertEquals(LensRole.ULTRA_WIDE, TestDevices.flagshipUltraWide.role)
        assertEquals(LensRole.TELEPHOTO, TestDevices.flagshipTele.role)
    }

    @Test fun shutterFormatting() {
        assertEquals("1/250", ShutterFormat.format(4_000_000L))
        assertEquals("1\"", ShutterFormat.format(1_000_000_000L))
        assertEquals("0.5\"", ShutterFormat.format(500_000_000L))
        assertEquals("30\"", ShutterFormat.format(30_000_000_000L))
    }
}
