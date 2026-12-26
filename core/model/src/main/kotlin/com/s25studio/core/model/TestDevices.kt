package com.s25studio.core.model

/**
 * Synthetic capability snapshots used only by unit tests and previews. These are NOT used to
 * drive the real app (which always probes CameraCharacteristics at runtime). Values approximate
 * a typical 2025 flagship triple camera so logic can be exercised without hardware.
 */
object TestDevices {
    private val common = setOf(
        CameraCapability.BACKWARD_COMPATIBLE, CameraCapability.MANUAL_SENSOR, CameraCapability.MANUAL_POST_PROCESSING,
        CameraCapability.RAW, CameraCapability.BURST_CAPTURE, CameraCapability.READ_SENSOR_SETTINGS,
    )

    val flagshipWide = LensInfo(
        cameraId = "0", facing = LensFacing.BACK, focalLengthsMm = listOf(6.3f), apertures = listOf(1.8f),
        sensorWidthMm = 9.8f, sensorHeightMm = 7.4f, pixelArray = Size(8160, 6120),
        hardwareLevel = HardwareLevel.FULL, capabilities = common,
        isoRange = IntRangeS(50, 3200), exposureTimeRangeNs = LongRange(10_000L, 30_000_000_000L),
        exposureCompensationRange = IntRangeS(-12, 12), exposureCompensationStep = 1f / 6f,
        minFocusDistanceDiopters = 10f, zoomRatioRange = FloatRangeS(0.6f, 10f), maxDigitalZoom = 10f,
        afModes = setOf(AfMode.OFF, AfMode.AUTO, AfMode.CONTINUOUS_PICTURE),
        awbModes = AwbMode.entries.toSet(), aeModes = setOf(AeMode.OFF, AeMode.ON),
        maxMeteringRegionsAe = 1, maxMeteringRegionsAf = 1,
        jpegSizes = listOf(Size(4080, 3060), Size(4000, 2252), Size(1920, 1080)),
        rawSizes = listOf(Size(4080, 3060)), opticalStabilization = true, flashAvailable = true,
    )
    val flagshipUltraWide = flagshipWide.copy(
        cameraId = "2", focalLengthsMm = listOf(1.8f), apertures = listOf(2.2f), sensorWidthMm = 4.0f, sensorHeightMm = 3.0f,
        pixelArray = Size(4000, 3000), minFocusDistanceDiopters = 33f, opticalStabilization = false,
        zoomRatioRange = FloatRangeS(1f, 4f),
    )
    val flagshipTele = flagshipWide.copy(
        cameraId = "3", focalLengthsMm = listOf(6.8f), apertures = listOf(2.4f), sensorWidthMm = 3.6f, sensorHeightMm = 2.7f,
        pixelArray = Size(3648, 2736), minFocusDistanceDiopters = 2.5f, zoomRatioRange = FloatRangeS(1f, 10f),
    )
    val flagship = DeviceCapabilities("TestOEM", "Flagship", 36, listOf(flagshipWide, flagshipUltraWide, flagshipTele), "0")

    /** A LIMITED device without manual sensor or RAW. */
    val basicLens = LensInfo(
        cameraId = "0", facing = LensFacing.BACK, focalLengthsMm = listOf(4.2f), apertures = listOf(2.0f),
        sensorWidthMm = 5.6f, sensorHeightMm = 4.2f, pixelArray = Size(4000, 3000),
        hardwareLevel = HardwareLevel.LIMITED, capabilities = setOf(CameraCapability.BACKWARD_COMPATIBLE),
        exposureCompensationRange = IntRangeS(-6, 6), jpegSizes = listOf(Size(4000, 3000)),
    )
    val basic = DeviceCapabilities("TestOEM", "Basic", 34, listOf(basicLens), "0")

    /**
     * The Galaxy S25 (SM-S931B) cameras as its own report gave them on 2026-12-07: logical back camera 0
     * over the ultra-wide 2 (fixed focus), main 5 (focuses from 10 cm) and 3x telephoto 6 (from 40 cm),
     * and front camera 1 (no flash). As on the phone, logical camera 0 reports no OIS while lenses 5 and 6 do. Mode lists and metering regions were not in the report: these are
     * the usual Samsung values, and the control sweep also runs without them.
     */
    object GalaxyS25 {
        private val caps = setOf(CameraCapability.BACKWARD_COMPATIBLE, CameraCapability.RAW, CameraCapability.MANUAL_SENSOR,
            CameraCapability.MANUAL_POST_PROCESSING, CameraCapability.BURST_CAPTURE, CameraCapability.READ_SENSOR_SETTINGS)
        private fun lens(id: String, facing: LensFacing, f: Float, eq: Float, n: Float, iso: Int, fastDen: Long, slowDen: Long,
                         px: Size, focusD: Float, ois: Boolean, zoom: FloatRangeS = FloatRangeS(1f, 8f)): LensInfo {
            val diag = 43.2666f * f / eq
            return LensInfo(cameraId = id, facing = facing, focalLengthsMm = listOf(f), apertures = listOf(n),
                sensorWidthMm = diag * 0.8f, sensorHeightMm = diag * 0.6f, pixelArray = px, hardwareLevel = HardwareLevel.FULL,
                capabilities = caps, isoRange = IntRangeS(iso, 3200), exposureTimeRangeNs = LongRange(1_000_000_000L / fastDen, 1_000_000_000L / slowDen),
                exposureCompensationRange = IntRangeS(-20, 20), exposureCompensationStep = 0.1f,
                minFocusDistanceDiopters = focusD, hyperfocalDistanceDiopters = if (focusD > 0f) 0.5f else 0f, zoomRatioRange = zoom,
                afModes = if (focusD > 0f) setOf(AfMode.OFF, AfMode.AUTO, AfMode.CONTINUOUS_PICTURE) else setOf(AfMode.OFF),
                awbModes = AwbMode.entries.toSet() - AwbMode.TWILIGHT,
                aeModes = if (facing == LensFacing.BACK) setOf(AeMode.OFF, AeMode.ON, AeMode.ON_AUTO_FLASH, AeMode.ON_ALWAYS_FLASH) else setOf(AeMode.OFF, AeMode.ON),
                maxMeteringRegionsAe = 1, maxMeteringRegionsAf = 1, maxMeteringRegionsAwb = 1,
                jpegSizes = listOf(px), rawSizes = listOf(px), opticalStabilization = ois, flashAvailable = facing == LensFacing.BACK)
        }
        val logical = lens("0", LensFacing.BACK, 5.4f, 22.5f, 1.8f, 25, 20059, 7, Size(4080, 3060), 10f, false, FloatRangeS(0.6f, 10f))
            .let { it.copy(isLogicalMultiCamera = true, physicalCameraIds = listOf("2", "5", "6"), capabilities = it.capabilities + CameraCapability.LOGICAL_MULTI_CAMERA) }
        val ultraWide = lens("2", LensFacing.BACK, 2.2f, 13.2f, 2.2f, 48, 20059, 7, Size(4000, 3000), 0f, false)
        val wide = lens("5", LensFacing.BACK, 5.4f, 22.5f, 1.8f, 25, 43858, 4, Size(4080, 3060), 10f, true)
        val tele = lens("6", LensFacing.BACK, 7.0f, 66.5f, 2.4f, 25, 30740, 5, Size(3648, 2736), 2.5f, true)
        val front = lens("1", LensFacing.FRONT, 3.3f, 25.5f, 2.2f, 43, 12400, 5, Size(4000, 3000), 5f, false)
        val front2 = lens("3", LensFacing.FRONT, 3.3f, 30.5f, 2.2f, 43, 31060, 5, Size(3392, 2544), 5f, false)
        val device = DeviceCapabilities("samsung", "SM-S931B", 37, listOf(logical, ultraWide, wide, tele, front, front2), "0")
    }
}
