package com.s25studio.camera.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import com.s25studio.core.model.AeMode
import com.s25studio.core.model.AfMode
import com.s25studio.core.model.AwbMode
import com.s25studio.core.model.CameraCapability
import com.s25studio.core.model.ColorCalibration
import com.s25studio.core.model.DeviceCapabilities
import com.s25studio.core.model.FloatRangeS
import com.s25studio.core.model.HardwareLevel
import com.s25studio.core.model.IntRangeS
import com.s25studio.core.model.LensFacing
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LongRange
import com.s25studio.core.model.Size
import com.s25studio.engine.color.SensorWhiteBalance
import android.hardware.camera2.params.ColorSpaceTransform

/**
 * Compatibility Manager / Lens Manager probe. Reads every capability from CameraCharacteristics at
 * runtime (public Camera2 API only). Nothing here assumes a particular device: on a Galaxy S25 it
 * reports whatever the HAL exposes to third-party apps, which can be less than the stock camera uses.
 */
class CapabilityProbe(private val context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    fun probe(): DeviceCapabilities {
        val lenses = mutableListOf<LensInfo>()
        val seen = mutableSetOf<String>()
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        for (id in ids) {
            // An id can be both a standalone camera and a physical member of a logical camera
            // (the S25 lists ultra-wide "2" both ways): record it once.
            if (id in seen) continue
            val info = runCatching { lensInfo(id) }.getOrNull() ?: continue
            lenses += info; seen += id
            // Hidden physical sub-cameras of a logical multi-camera (exposed via public API).
            for (pid in info.physicalCameraIds) if (pid !in seen) {
                runCatching { lensInfo(pid) }.getOrNull()?.let { lenses += it; seen += pid }
            }
        }
        val defaultBack = lenses.filter { it.facing == LensFacing.BACK && it.cameraId in ids }
            .maxByOrNull { (if (it.isLogicalMultiCamera) 10 else 0) + (if (it.role == com.s25studio.core.model.LensRole.WIDE) 5 else 0) }
        return DeviceCapabilities(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT, lenses, defaultBack?.cameraId)
    }

    private fun lensInfo(id: String): LensInfo {
        val c = manager.getCameraCharacteristics(id)
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraMetadata.LENS_FACING_FRONT -> LensFacing.FRONT
            CameraMetadata.LENS_FACING_BACK -> LensFacing.BACK
            else -> LensFacing.EXTERNAL
        }
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.asList()?.mapNotNull(::capability)?.toSet() ?: emptySet()
        val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> HardwareLevel.LEGACY
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> HardwareLevel.FULL
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> HardwareLevel.LEVEL_3
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> HardwareLevel.EXTERNAL
            else -> HardwareLevel.LIMITED
        }
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpeg = map?.getOutputSizes(ImageFormat.JPEG)?.map { Size(it.width, it.height) } ?: emptyList()
        val raw = if (CameraCapability.RAW in caps) map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.map { Size(it.width, it.height) } ?: emptyList() else emptyList()
        val maxRes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.getOutputSizes(ImageFormat.JPEG)?.map { Size(it.width, it.height) }
        } else null
        val physSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val pixelArray = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val iso = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exp = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val evRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        val maxDigital = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val physicalIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) c.physicalCameraIds.toList() else emptyList()
        return LensInfo(
            cameraId = id,
            facing = facing,
            focalLengthsMm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList(),
            apertures = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList(),
            sensorWidthMm = physSize?.width ?: 0f,
            sensorHeightMm = physSize?.height ?: 0f,
            pixelArray = pixelArray?.let { Size(it.width, it.height) } ?: Size(0, 0),
            isLogicalMultiCamera = CameraCapability.LOGICAL_MULTI_CAMERA in caps,
            physicalCameraIds = physicalIds,
            hardwareLevel = level,
            capabilities = caps,
            isoRange = iso?.let { IntRangeS(it.lower, it.upper) },
            exposureTimeRangeNs = exp?.let { LongRange(it.lower, it.upper) },
            maxFrameDurationNs = c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION),
            exposureCompensationRange = evRange?.let { IntRangeS(it.lower, it.upper) } ?: IntRangeS(0, 0),
            exposureCompensationStep = evStep?.toFloat() ?: (1f / 3f),
            minFocusDistanceDiopters = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
            hyperfocalDistanceDiopters = c.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f,
            focusCalibrated = c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION) == CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED,
            zoomRatioRange = zoomRange?.let { FloatRangeS(it.lower, it.upper) } ?: FloatRangeS(1f, maxDigital),
            maxDigitalZoom = maxDigital,
            afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.asList()?.mapNotNull(::afMode)?.toSet() ?: emptySet(),
            awbModes = c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.asList()?.mapNotNull(::awbMode)?.toSet() ?: emptySet(),
            aeModes = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)?.asList()?.mapNotNull(::aeMode)?.toSet() ?: emptySet(),
            maxMeteringRegionsAe = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0,
            maxMeteringRegionsAf = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0,
            maxMeteringRegionsAwb = c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB) ?: 0,
            jpegSizes = jpeg.sortedByDescending { it.pixels },
            rawSizes = raw.sortedByDescending { it.pixels },
            maxResolutionJpegSizes = maxRes?.sortedByDescending { it.pixels } ?: emptyList(),
            previewFpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.map { IntRangeS(it.lower, it.upper) } ?: emptyList(),
            opticalStabilization = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
            videoStabilization = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.any { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true,
            flashAvailable = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            noiseReductionModes = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toSet() ?: emptySet(),
            edgeModes = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.toSet() ?: emptySet(),
            colorCalibration = colorCalibration(c),
        )
    }

    /** Reads the sensor's DNG-style colour matrices; null when the HAL does not report them. */
    private fun colorCalibration(c: CameraCharacteristics): ColorCalibration? = runCatching {
        val cm1 = c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)?.let(::flat) ?: return null
        val t1 = c.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)?.let { SensorWhiteBalance.illuminantKelvin(it) } ?: return null
        val cm2 = c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)?.let(::flat)
        val t2 = c.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.toInt()?.let { SensorWhiteBalance.illuminantKelvin(it) }
        ColorCalibration(
            colorMatrix1 = cm1,
            illuminant1Kelvin = t1,
            colorMatrix2 = cm2?.takeIf { t2 != null },
            illuminant2Kelvin = t2?.takeIf { cm2 != null },
            calibration1 = c.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM1)?.let(::flat),
            calibration2 = c.get(CameraCharacteristics.SENSOR_CALIBRATION_TRANSFORM2)?.let(::flat),
        )
    }.getOrNull()

    private fun flat(t: ColorSpaceTransform): List<Float> =
        (0 until 9).map { t.getElement(it % 3, it / 3).toFloat() }

    private fun capability(v: Int): CameraCapability? = when (v) {
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> CameraCapability.BACKWARD_COMPATIBLE
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> CameraCapability.MANUAL_SENSOR
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> CameraCapability.MANUAL_POST_PROCESSING
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW -> CameraCapability.RAW
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> CameraCapability.BURST_CAPTURE
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> CameraCapability.READ_SENSOR_SETTINGS
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> CameraCapability.LOGICAL_MULTI_CAMERA
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> CameraCapability.DEPTH_OUTPUT
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> CameraCapability.PRIVATE_REPROCESSING
        CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> CameraCapability.YUV_REPROCESSING
        else -> when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && v == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR -> CameraCapability.ULTRA_HIGH_RESOLUTION_SENSOR
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && v == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT -> CameraCapability.DYNAMIC_RANGE_TEN_BIT
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && v == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE -> CameraCapability.STREAM_USE_CASE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && v == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_COLOR_SPACE_PROFILES -> CameraCapability.COLOR_SPACE_PROFILES
            else -> null
        }
    }

    private fun afMode(v: Int) = when (v) {
        CameraMetadata.CONTROL_AF_MODE_OFF -> AfMode.OFF; CameraMetadata.CONTROL_AF_MODE_AUTO -> AfMode.AUTO
        CameraMetadata.CONTROL_AF_MODE_MACRO -> AfMode.MACRO; CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE -> AfMode.CONTINUOUS_PICTURE
        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO -> AfMode.CONTINUOUS_VIDEO; CameraMetadata.CONTROL_AF_MODE_EDOF -> AfMode.EDOF
        else -> null
    }

    private fun awbMode(v: Int) = when (v) {
        CameraMetadata.CONTROL_AWB_MODE_OFF -> AwbMode.OFF; CameraMetadata.CONTROL_AWB_MODE_AUTO -> AwbMode.AUTO
        CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT -> AwbMode.INCANDESCENT; CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT -> AwbMode.FLUORESCENT
        CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT -> AwbMode.WARM_FLUORESCENT; CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT -> AwbMode.DAYLIGHT
        CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT -> AwbMode.CLOUDY_DAYLIGHT; CameraMetadata.CONTROL_AWB_MODE_TWILIGHT -> AwbMode.TWILIGHT
        CameraMetadata.CONTROL_AWB_MODE_SHADE -> AwbMode.SHADE
        else -> null
    }

    private fun aeMode(v: Int) = when (v) {
        CameraMetadata.CONTROL_AE_MODE_OFF -> AeMode.OFF; CameraMetadata.CONTROL_AE_MODE_ON -> AeMode.ON
        CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH -> AeMode.ON_AUTO_FLASH; CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH -> AeMode.ON_ALWAYS_FLASH
        CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE -> AeMode.ON_AUTO_FLASH_REDEYE
        CameraMetadata.CONTROL_AE_MODE_ON_EXTERNAL_FLASH -> AeMode.ON_EXTERNAL_FLASH
        else -> null
    }
}
