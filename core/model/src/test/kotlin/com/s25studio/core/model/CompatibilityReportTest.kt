package com.s25studio.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityReportTest {
    @Test fun reportListsEveryLensAndMode() {
        val d = TestDevices.flagship
        val text = CompatibilityReport.render(d, ModeCompatibility(d, true), hasGyroscope = true)
        d.lenses.forEach { assertTrue("missing camera ${it.cameraId}", text.contains("Camera ${it.cameraId}")) }
        CameraMode.entries.forEach { assertTrue("missing mode ${it.title}", text.contains("${it.title}: ")) }
        assertFalse(text.contains("UNAVAILABLE"))
    }

    @Test fun basicDeviceExplainsMissingFeatures() {
        val d = TestDevices.basic
        val text = CompatibilityReport.render(d, ModeCompatibility(d, false), hasGyroscope = false)
        assertTrue(text.contains("[ ] ${Requirement.RAW.label}"))
        assertTrue(text.contains("UNAVAILABLE - Needs ${Requirement.RAW.label}"))
        assertTrue(text.contains("RAW not supported"))
        assertTrue(text.contains("Gyroscope: no"))
    }
}
