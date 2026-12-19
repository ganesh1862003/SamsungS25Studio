package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Capabilities as reported by a real Galaxy S25 (SM-S931B) running the app on 2026-12-07
 * (Settings > Device compatibility). Sensor sizes are back-computed from the reported focal
 * lengths and 35 mm equivalents; everything else is copied from the report.
 */
object GalaxyS25Fixture {
    private val caps = setOf(CameraCapability.BACKWARD_COMPATIBLE, CameraCapability.RAW, CameraCapability.MANUAL_SENSOR,
        CameraCapability.MANUAL_POST_PROCESSING, CameraCapability.BURST_CAPTURE, CameraCapability.READ_SENSOR_SETTINGS)

    private fun lens(id: String, facing: LensFacing, f: Float, eq: Float, iso: Int, minShutterDen: Long, maxShutterDen: Long,
                     jpeg: Size, focusD: Float, ois: Boolean, level: HardwareLevel, zoom: FloatRangeS = FloatRangeS(1f, 8f)): LensInfo {
        val diag = 43.2666f * f / eq
        return LensInfo(
            cameraId = id, facing = facing, focalLengthsMm = listOf(f), apertures = listOf(1.8f),
            sensorWidthMm = diag * 0.8f, sensorHeightMm = diag * 0.6f, pixelArray = jpeg, hardwareLevel = level,
            capabilities = caps, isoRange = IntRangeS(iso, 3200),
            exposureTimeRangeNs = LongRange(1_000_000_000L / minShutterDen, 1_000_000_000L / maxShutterDen),
            minFocusDistanceDiopters = focusD, zoomRatioRange = zoom, jpegSizes = listOf(jpeg), rawSizes = listOf(jpeg),
            opticalStabilization = ois, flashAvailable = facing == LensFacing.BACK,
        )
    }

    val wide = lens("5", LensFacing.BACK, 5.4f, 22.5f, 25, 43858, 4, Size(4080, 3060), 10f, true, HardwareLevel.LEVEL_3)
    val ultraWide = lens("2", LensFacing.BACK, 2.2f, 13.2f, 48, 20059, 7, Size(4000, 3000), 0f, false, HardwareLevel.LIMITED)
    val tele = lens("6", LensFacing.BACK, 7.0f, 66.5f, 25, 30740, 5, Size(3648, 2736), 2.5f, true, HardwareLevel.LIMITED)
    val logical = lens("0", LensFacing.BACK, 5.4f, 22.5f, 25, 20059, 7, Size(4080, 3060), 10f, false, HardwareLevel.LEVEL_3,
        zoom = FloatRangeS(0.6f, 10f)).copy(isLogicalMultiCamera = true, physicalCameraIds = listOf("2", "5", "6"),
        capabilities = caps + CameraCapability.LOGICAL_MULTI_CAMERA)
    val front = lens("1", LensFacing.FRONT, 3.3f, 25.5f, 43, 12400, 5, Size(4000, 3000), 5f, false, HardwareLevel.FULL)
    val front2 = lens("3", LensFacing.FRONT, 3.3f, 30.5f, 43, 31060, 5, Size(3392, 2544), 5f, false, HardwareLevel.FULL)

    val device = DeviceCapabilities("samsung", "SM-S931B", 37, listOf(logical, ultraWide, wide, tele, front, front2), "0")
}

class GalaxyS25ReportTest {
    private val d = GalaxyS25Fixture.device

    @Test fun backLensShortcutsMatchPhysicalLenses() {
        val opts = LensOptions.forCamera(d, GalaxyS25Fixture.logical)
        assertEquals(listOf("0.6x", "1x", "2x", "3x", "10x"), opts.map { it.label })
        assertEquals(listOf(true, true, false, true, false), opts.map { it.optical })
        assertTrue(opts.first { it.label == "2x" }.detail.contains("digital"))
    }

    @Test fun secondFrontCameraIsNotAZoomStep() {
        val opts = LensOptions.forCamera(d, GalaxyS25Fixture.front)
        assertTrue(opts.none { it.optical && it.zoomRatio > 1.05f })
    }

    @Test fun frontCameraOffersOnlyItsOwnLens() {
        // S25 user screenshot: the selfie camera showed 1x, 2x and 8x; 2x and 8x were only crops.
        val opts = LensOptions.forCamera(d, GalaxyS25Fixture.front.copy(zoomRatioRange = FloatRangeS(1f, 8f)))
        assertEquals(listOf("1x"), opts.map { it.label })
    }

    @Test fun modesMatchTheReport() {
        val c = ModeCompatibility(d, hasGyroscope = true)
        val all = c.evaluateAll()
        assertTrue(all.all { it.available })
        val reduced = all.filter { it.degraded.isNotEmpty() }.map { it.mode }.toSet()
        assertEquals(setOf(CameraMode.ASTRO, CameraMode.LONG_EXPOSURE), reduced)
        assertFalse(c.has(Requirement.LONG_EXPOSURE))
    }

    @Test fun reportListsEachCameraOnce() {
        val text = CompatibilityReport.render(d, ModeCompatibility(d, true), true)
        d.lenses.forEach { l -> assertEquals("camera ${l.cameraId}", 1, Regex("Camera ${l.cameraId} ·").findAll(text).count()) }
    }
}
