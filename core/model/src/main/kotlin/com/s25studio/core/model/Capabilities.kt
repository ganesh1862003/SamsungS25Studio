package com.s25studio.core.model

import kotlinx.serialization.Serializable

/**
 * Camera capabilities discovered at runtime from CameraCharacteristics.
 * Nothing in this file is hardcoded for a particular device: the Android
 * CapabilityProbe fills these values from the camera HAL.
 */
@Serializable
enum class HardwareLevel(val rank: Int) {
    LEGACY(0), LIMITED(1), EXTERNAL(1), FULL(2), LEVEL_3(3);

    fun atLeast(other: HardwareLevel) = rank >= other.rank
}

@Serializable
enum class LensFacing { BACK, FRONT, EXTERNAL }

@Serializable
data class Size(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height
    val megapixels: Double get() = pixels / 1_000_000.0
    val aspect: Double get() = width.toDouble() / height
    override fun toString() = "${width}x$height"
}

@Serializable
data class LongRange(val lower: Long, val upper: Long) {
    fun clamp(v: Long) = v.coerceIn(lower, upper)
    operator fun contains(v: Long) = v in lower..upper
}

@Serializable
data class IntRangeS(val lower: Int, val upper: Int) {
    fun clamp(v: Int) = v.coerceIn(lower, upper)
    operator fun contains(v: Int) = v in lower..upper
}

@Serializable
data class FloatRangeS(val lower: Float, val upper: Float) {
    fun clamp(v: Float) = v.coerceIn(lower, upper)
    operator fun contains(v: Float) = v in lower..upper
}

/**
 * The sensor's colour calibration as reported by Camera2 (DNG-style): XYZ-to-camera matrices for
 * up to two reference illuminants, plus optional per-unit calibration. Row-major 3x3.
 */
@Serializable
data class ColorCalibration(
    val colorMatrix1: List<Float>,
    val illuminant1Kelvin: Float,
    val colorMatrix2: List<Float>? = null,
    val illuminant2Kelvin: Float? = null,
    val calibration1: List<Float>? = null,
    val calibration2: List<Float>? = null,
)

/** One physical or logical camera as reported by the HAL. */
@Serializable
data class LensInfo(
    val cameraId: String,
    val facing: LensFacing,
    /** Physical focal lengths in mm (usually one). */
    val focalLengthsMm: List<Float>,
    val apertures: List<Float>,
    /** Physical sensor size in mm (SENSOR_INFO_PHYSICAL_SIZE). */
    val sensorWidthMm: Float,
    val sensorHeightMm: Float,
    /** Pixel array size (SENSOR_INFO_PIXEL_ARRAY_SIZE). */
    val pixelArray: Size,
    val isLogicalMultiCamera: Boolean = false,
    val physicalCameraIds: List<String> = emptyList(),
    val hardwareLevel: HardwareLevel = HardwareLevel.LIMITED,
    val capabilities: Set<CameraCapability> = emptySet(),
    val isoRange: IntRangeS? = null,
    val exposureTimeRangeNs: LongRange? = null,
    val maxFrameDurationNs: Long? = null,
    val exposureCompensationRange: IntRangeS = IntRangeS(0, 0),
    /** EV per compensation step, e.g. 1/3 or 1/6. */
    val exposureCompensationStep: Float = 1f / 3f,
    /** Minimum focus distance in diopters (0 = fixed focus). */
    val minFocusDistanceDiopters: Float = 0f,
    val hyperfocalDistanceDiopters: Float = 0f,
    val focusCalibrated: Boolean = false,
    val zoomRatioRange: FloatRangeS = FloatRangeS(1f, 1f),
    val maxDigitalZoom: Float = 1f,
    val afModes: Set<AfMode> = emptySet(),
    val awbModes: Set<AwbMode> = emptySet(),
    val aeModes: Set<AeMode> = emptySet(),
    val maxMeteringRegionsAe: Int = 0,
    val maxMeteringRegionsAf: Int = 0,
    val maxMeteringRegionsAwb: Int = 0,
    val jpegSizes: List<Size> = emptyList(),
    val rawSizes: List<Size> = emptyList(),
    /** Sizes only available in ULTRA_HIGH_RESOLUTION_SENSOR maximum-resolution mode. */
    val maxResolutionJpegSizes: List<Size> = emptyList(),
    val previewFpsRanges: List<IntRangeS> = emptyList(),
    val opticalStabilization: Boolean = false,
    val videoStabilization: Boolean = false,
    val flashAvailable: Boolean = false,
    val noiseReductionModes: Set<Int> = emptySet(),
    val edgeModes: Set<Int> = emptySet(),
    val supportsUltraHdr: Boolean = false,
    val supportedExtensions: Set<CameraExtension> = emptySet(),
    val colorCalibration: ColorCalibration? = null,
) {
    val primaryFocalLengthMm: Float get() = focalLengthsMm.firstOrNull() ?: 0f

    /** 35mm-equivalent focal length using the sensor diagonal crop factor. */
    val equivalentFocalLength35mm: Float
        get() {
            if (sensorWidthMm <= 0f || sensorHeightMm <= 0f) return 0f
            val diag = kotlin.math.sqrt(sensorWidthMm * sensorWidthMm + sensorHeightMm * sensorHeightMm)
            val crop = 43.2666f / diag
            return primaryFocalLengthMm * crop
        }

    val supportsManualSensor: Boolean get() = CameraCapability.MANUAL_SENSOR in capabilities && isoRange != null && exposureTimeRangeNs != null
    val supportsRaw: Boolean get() = CameraCapability.RAW in capabilities && rawSizes.isNotEmpty()
    val supportsManualPostProcessing: Boolean get() = CameraCapability.MANUAL_POST_PROCESSING in capabilities
    val supportsManualFocus: Boolean get() = minFocusDistanceDiopters > 0f && supportsManualSensor
    val supportsBurst: Boolean get() = CameraCapability.BURST_CAPTURE in capabilities
    val largestJpeg: Size? get() = jpegSizes.maxByOrNull { it.pixels }
    val largestRaw: Size? get() = rawSizes.maxByOrNull { it.pixels }
    val maxExposureNs: Long? get() = exposureTimeRangeNs?.upper

    /** Approximate role of this lens on a multi-camera phone, derived from equivalent focal length. */
    val role: LensRole
        get() = when {
            facing == LensFacing.FRONT -> LensRole.FRONT
            equivalentFocalLength35mm <= 0f -> LensRole.UNKNOWN
            equivalentFocalLength35mm < 18f -> LensRole.ULTRA_WIDE
            equivalentFocalLength35mm < 35f -> LensRole.WIDE
            else -> LensRole.TELEPHOTO
        }
}

@Serializable
enum class LensRole(val label: String) {
    ULTRA_WIDE("Ultra-wide"), WIDE("Wide"), TELEPHOTO("Telephoto"), FRONT("Front"), UNKNOWN("Lens")
}

@Serializable
enum class CameraCapability {
    BACKWARD_COMPATIBLE, MANUAL_SENSOR, MANUAL_POST_PROCESSING, RAW, BURST_CAPTURE,
    READ_SENSOR_SETTINGS, LOGICAL_MULTI_CAMERA, ULTRA_HIGH_RESOLUTION_SENSOR,
    DEPTH_OUTPUT, PRIVATE_REPROCESSING, YUV_REPROCESSING, DYNAMIC_RANGE_TEN_BIT,
    STREAM_USE_CASE, COLOR_SPACE_PROFILES
}

@Serializable
enum class AfMode { OFF, AUTO, MACRO, CONTINUOUS_PICTURE, CONTINUOUS_VIDEO, EDOF }

@Serializable
enum class AwbMode { OFF, AUTO, INCANDESCENT, FLUORESCENT, WARM_FLUORESCENT, DAYLIGHT, CLOUDY_DAYLIGHT, TWILIGHT, SHADE }

@Serializable
enum class AeMode { OFF, ON, ON_AUTO_FLASH, ON_ALWAYS_FLASH, ON_AUTO_FLASH_REDEYE, ON_EXTERNAL_FLASH, ON_LOW_LIGHT_BOOST }

/** CameraX / Camera2 vendor extensions (OEM-provided, availability checked at runtime). */
@Serializable
enum class CameraExtension { NIGHT, HDR, BOKEH, FACE_RETOUCH, AUTO }

/** Whole-device capability snapshot. */
@Serializable
data class DeviceCapabilities(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val lenses: List<LensInfo>,
    /** Logical back camera used by CameraX for seamless zoom, if any. */
    val defaultBackCameraId: String? = null,
) {
    val backLenses: List<LensInfo> get() = lenses.filter { it.facing == LensFacing.BACK }
    val frontLenses: List<LensInfo> get() = lenses.filter { it.facing == LensFacing.FRONT }
    fun lens(id: String) = lenses.firstOrNull { it.cameraId == id }
    val anyRaw: Boolean get() = lenses.any { it.supportsRaw }
    val anyManualSensor: Boolean get() = lenses.any { it.supportsManualSensor }
}
