package com.s25studio.core.model

import com.s25studio.core.model.SettingsVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsVerifierTest {
    private val identity = listOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val wide = GalaxyS25Fixture.logical.copy(hyperfocalDistanceDiopters = 0.5f, colorCalibration = ColorCalibration(identity, 6504f))

    private fun status(checks: List<SettingsVerifier.Check>, name: String) = checks.first { it.setting == name }.status

    @Test fun manualSettingsThatTookEffectPass() {
        val s = CaptureSettings(iso = 400, shutterNs = 8_000_000L, focus = FocusStrategy.Manual(2f), whiteBalance = WhiteBalance.Kelvin(5000), zoomRatio = 1f)
        val r = SensorReadout(iso = 400, exposureNs = 8_000_000L, focusDistanceDiopters = 2.1f, awbCct = 5200, zoomRatio = 1f, aeOff = true, afOff = true)
        val c = SettingsVerifier.verify(s, r, wide)
        assertTrue(c.joinToString("\n") { it.line() }, c.none { it.failed })
        listOf("ISO", "Shutter", "Focus distance", "White balance", "Zoom").forEach { assertEquals(it, Status.OK, status(c, it)) }
    }

    @Test fun settingsTheCameraIgnoredFail() {
        val s = CaptureSettings(iso = 400, shutterNs = 8_000_000L, focus = FocusStrategy.Manual(2f))
        // Camera kept running AE and AF: ISO and focus differ from what was asked.
        val r = SensorReadout(iso = 1250, exposureNs = 8_000_000L, focusDistanceDiopters = 0.4f, zoomRatio = 1f, aeOff = false, afOff = false)
        val c = SettingsVerifier.verify(s, r, wide)
        assertEquals(Status.MISMATCH, status(c, "ISO"))
        assertEquals(Status.OK, status(c, "Shutter"))
        assertEquals(Status.MISMATCH, status(c, "Auto-exposure"))
        assertEquals(Status.MISMATCH, status(c, "Focus distance"))
    }

    @Test fun requestsAreClampedToTheLensBeforeComparing() {
        // S25 logical camera tops out at 1/7 s: asking for 1 s and getting 1/7 s is the camera doing its best, not a failure.
        val s = CaptureSettings(iso = 100, shutterNs = 1_000_000_000L)
        val r = SensorReadout(iso = 100, exposureNs = 1_000_000_000L / 7, zoomRatio = 1f, aeOff = true)
        assertEquals(Status.OK, status(SettingsVerifier.verify(s, r, wide), "Shutter"))
    }

    @Test fun missingResultsAreReportedNotFailed() {
        val c = SettingsVerifier.verify(CaptureSettings(iso = 200, shutterNs = 10_000_000L), SensorReadout(), wide)
        assertEquals(Status.NOT_REPORTED, status(c, "ISO"))
        assertTrue(c.none { it.failed })
    }

    @Test fun lensSwitchIsCheckedByPhysicalId() {
        val opts = LensOptions.forCamera(GalaxyS25Fixture.device, GalaxyS25Fixture.logical)
        val tele = opts.first { it.label == "3x" }
        val phys = SettingsVerifier.physicalFor(GalaxyS25Fixture.device, GalaxyS25Fixture.logical, tele)!!
        assertEquals("6", phys.cameraId)
        assertEquals(Status.OK, SettingsVerifier.verifyLens(tele, phys, SensorReadout(activePhysicalCameraId = "6")).status)
        // Still streaming from the wide lens at 3x: the zoom is really a crop.
        assertEquals(Status.MISMATCH, SettingsVerifier.verifyLens(tele, phys, SensorReadout(activePhysicalCameraId = "5")).status)
        // No physical id reported: fall back to focal length.
        assertEquals(Status.OK, SettingsVerifier.verifyLens(tele, phys, SensorReadout(lensFocalLengthMm = 7.0f)).status)
        val uw = opts.first { it.label == "0.6x" }
        assertEquals("2", SettingsVerifier.physicalFor(GalaxyS25Fixture.device, GalaxyS25Fixture.logical, uw)!!.cameraId)
    }

    @Test fun kelvinWithoutColourCalibrationIsNotJudged() {
        // No calibration: the app falls back to the nearest AWB preset, so no Kelvin number is checked.
        val s = CaptureSettings(whiteBalance = WhiteBalance.Kelvin(3200))
        val c = SettingsVerifier.verify(s, SensorReadout(awbCct = null), wide.copy(colorCalibration = null))
        assertEquals(Status.NOT_APPLICABLE, status(c, "White balance"))
    }

    @Test fun isoClampedByTheUltraWideIsNotAFailure() {
        // S25 at 0.6x: asked ISO 37, the ultra-wide's minimum is 48.
        val uw = GalaxyS25Fixture.device.lens("2")!!.copy(isoRange = IntRangeS(48, 3200))
        val dev = GalaxyS25Fixture.device.copy(lenses = GalaxyS25Fixture.device.lenses.map { if (it.cameraId == "2") uw else it })
        val logical = wide.copy(isoRange = IntRangeS(25, 3200))
        val s = CaptureSettings(iso = 37, shutterNs = 33_333_333L)
        val r = SensorReadout(iso = 48, exposureNs = 33_333_333L, aeOff = true, activePhysicalCameraId = "2", zoomRatio = 0.6f)
        assertEquals(Status.OK, status(SettingsVerifier.verify(s, r, logical, dev), "ISO"))
        assertEquals(Status.MISMATCH, status(SettingsVerifier.verify(s, r, logical), "ISO"))
    }

    @Test fun zoomReportedAsOneButUltraWideActiveIsOk() {
        // Preview.7 on the S25: 0.6x requested, result says CONTROL_ZOOM_RATIO 1.00, but the picture is ultra-wide.
        val dev = GalaxyS25Fixture.device
        val s = CaptureSettings(zoomRatio = 0.6f)
        val onUw = SensorReadout(zoomRatio = 1f, activePhysicalCameraId = "2")
        val onWide = SensorReadout(zoomRatio = 1f, activePhysicalCameraId = "5")
        assertEquals(Status.OK, status(SettingsVerifier.verify(s, onUw, wide, dev), "Zoom"))
        assertEquals(Status.MISMATCH, status(SettingsVerifier.verify(s, onWide, wide, dev), "Zoom"))
        // 8x is a crop of the 3x tele: tele active counts as applied.
        assertEquals(Status.OK, status(SettingsVerifier.verify(CaptureSettings(zoomRatio = 8f), SensorReadout(zoomRatio = 1f, activePhysicalCameraId = "6"), wide, dev), "Zoom"))
    }
}
