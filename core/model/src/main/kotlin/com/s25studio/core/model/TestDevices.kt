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
}
