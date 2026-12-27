package com.s25studio.core.model

import kotlin.math.abs
import kotlin.math.roundToInt

/** Every camera control the app offers. */
enum class Control(val label: String) {
    ISO("ISO"), SHUTTER("Shutter"), EV("Exposure compensation"), WHITE_BALANCE("White balance"),
    FOCUS("Manual focus"), AUTOFOCUS("Autofocus"), METERING("Metering"), ZOOM("Zoom"), FLASH("Flash"),
    FORMAT("Format"), TIMER("Timer"), DRIVE("Drive"), LOOK("Look"), STABILIZATION("Stabilisation"),
}

/**
 * The lens whose focus range applies right now. On a logical multi-camera (the S25's back camera 0)
 * the phone streams from one physical lens at a time, and each has its own focus: the ultra-wide is
 * fixed-focus and the 3x telephoto focuses no closer than about 40 cm, while the logical camera
 * reports the main lens's 10 cm. A slider built from the logical camera's range would do nothing at
 * 0.6x and most of its travel would do nothing at 3x.
 */
object FocusRange {
    data class Range(
        /** The physical lens in use (or the bound lens itself when it is not a multi-camera). */
        val lens: LensInfo,
        /** False when this lens has fixed focus or no manual sensor control. */
        val manual: Boolean,
        /** Closest focus in dioptres the lens can reach (0 = fixed focus). */
        val maxDiopters: Float,
        val hyperfocalDiopters: Float,
        val calibrated: Boolean,
        /** Plain words for why manual focus can't be used, null when it can. */
        val reason: String?,
    )

    /**
     * True when the lens has to be told to focus before a shot: single focus holds its distance until then.
     * Not on a fixed-focus lens, and not when the flash's own pre-metering focuses as well ([flashFocuses]).
     */
    fun needsFocusBeforeShot(focus: FocusStrategy, range: Range, flashFocuses: Boolean): Boolean =
        focus == FocusStrategy.Single && range.maxDiopters > 0f && !flashFocuses

    fun at(device: DeviceCapabilities?, base: LensInfo, zoomRatio: Float, readout: SensorReadout?): Range {
        val phys = physicalLens(device, base, zoomRatio, readout)
        val lens = phys ?: base
        // The logical camera's own range is an upper bound for every member.
        val maxD = if (phys != null && phys !== base) minOf(phys.minFocusDistanceDiopters, base.minFocusDistanceDiopters) else base.minFocusDistanceDiopters
        val manual = base.supportsManualSensor && maxD > 0f
        val reason = when {
            !base.supportsManualSensor -> "Manual focus distance is not available on this camera."
            maxD <= 0f -> "${roleName(lens)} has fixed focus, so there is no distance to set: everything from about arm's length is sharp."
            else -> null
        }
        val hyper = (if (lens.hyperfocalDistanceDiopters > 0f) lens.hyperfocalDistanceDiopters else base.hyperfocalDistanceDiopters).coerceIn(0f, maxD.coerceAtLeast(0f))
        return Range(lens, manual, maxD.coerceAtLeast(0f), hyper, if (phys != null) phys.focusCalibrated else base.focusCalibrated, reason)
    }

    /**
     * The physical member streaming at [zoomRatio]. The phone's own report is used when it names a
     * lens that can serve this zoom (a lens can't give a zoom below its native ratio, so a report left
     * over from before a zoom change is ignored); else the longest lens at or below the zoom.
     */
    fun physicalLens(device: DeviceCapabilities?, base: LensInfo, zoomRatio: Float, readout: SensorReadout?): LensInfo? {
        if (device == null || !base.isLogicalMultiCamera) return null
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: return null
        val members = base.physicalCameraIds.mapNotNull(device::lens).filter { it.equivalentFocalLength35mm > 0f }
        if (members.isEmpty()) return null
        fun native(l: LensInfo) = l.equivalentFocalLength35mm / baseEq
        val reported = readout?.activePhysicalCameraId?.let { id -> members.firstOrNull { it.cameraId == id } }
            ?.takeIf { native(it) <= zoomRatio + 0.05f }
        return reported ?: members.filter { native(it) <= zoomRatio + 0.05f }.maxByOrNull { it.equivalentFocalLength35mm }
            ?: members.minByOrNull { native(it) }
    }

    private fun roleName(l: LensInfo) = when (l.role) {
        LensRole.ULTRA_WIDE -> "The ultra-wide lens"
        LensRole.TELEPHOTO -> "The telephoto lens"
        LensRole.FRONT -> "The front camera"
        else -> "This lens"
    }
}

/**
 * The bound camera as the lens taking the picture makes it behave. The S25's logical back camera 0
 * reports no optical stabilisation of its own, while its main lens 5 and 3x lens 6 have it; shutter
 * limits for shake must use the physical lens's stabilisation, or every handheld shot on the main lens
 * is planned as if unstabilised (a shutter two stops faster and ISO two stops higher than needed).
 */
object LensInUse {
    fun at(device: DeviceCapabilities?, base: LensInfo, zoomRatio: Float, readout: SensorReadout?): LensInfo {
        val phys = FocusRange.physicalLens(device, base, zoomRatio, readout) ?: return base
        return if (phys.opticalStabilization == base.opticalStabilization) base else base.copy(opticalStabilization = phys.opticalStabilization)
    }
}

/**
 * What the camera request will carry for each control, decided from the settings and the lens in use.
 * [CameraController] sends exactly this, so a sweep over this object checks every control, lens and
 * mode without a phone. Anything asked for that the lens can't do is listed in [unavailable] with the
 * plain reason the screen shows, instead of being dropped silently.
 */
data class ControlPlan(
    val aeMode: AeMode,
    /** Manual ISO and shutter, or null in auto exposure. */
    val iso: Int?,
    val exposureNs: Long?,
    /** Exposure compensation index, or null when it doesn't apply (manual exposure, or not supported). */
    val evIndex: Int?,
    val awbMode: AwbMode,
    /** Kelvin target when AWB is off and gains come from the sensor calibration. */
    val kelvin: Int?,
    val afMode: AfMode,
    /** Focus distance sent with AF off, already clamped to the lens in use. */
    val focusDiopters: Float?,
    val flash: Boolean,
    val unavailable: Map<Control, String>,
) {
    companion object {
        /**
         * @param kelvinCalibrated the camera has the colour data that precise Kelvin needs (AWB gains and
         *   transform from a live frame, and the sensor's calibration matrices).
         */
        fun of(s: CaptureSettings, lens: LensInfo, device: DeviceCapabilities?, readout: SensorReadout?, kelvinCalibrated: Boolean): ControlPlan {
            val why = linkedMapOf<Control, String>()
            val avail = ControlAvailability.of(s, lens, device, readout)

            val manual = s.iso != null && s.shutterNs != null && lens.supportsManualSensor
            if ((s.iso != null || s.shutterNs != null) && !lens.supportsManualSensor) {
                avail[Control.ISO]?.let { why[Control.ISO] = it }; avail[Control.SHUTTER]?.let { why[Control.SHUTTER] = it }
            }
            val iso = if (manual) lens.isoRange!!.clamp(s.iso!!) else null
            val t = if (manual) lens.exposureTimeRangeNs!!.clamp(s.shutterNs!!) else null

            val flash = s.flash && avail[Control.FLASH] == null
            if (s.flash && !flash) why[Control.FLASH] = avail[Control.FLASH]!!
            val ae = when {
                manual -> AeMode.OFF
                // What the shot will use. CameraController sends only OFF itself: in auto exposure the AE
                // mode is left to CameraX, which switches to the flash mode and runs the flash
                // pre-metering for the shot (an app-set mode replaced CameraX's: no flash in preview.37,
                // dark flash photos in preview.38).
                flash && AeMode.ON_ALWAYS_FLASH in lens.aeModes -> AeMode.ON_ALWAYS_FLASH
                else -> AeMode.ON
            }

            val evSupported = lens.exposureCompensationRange.upper > lens.exposureCompensationRange.lower
            val evIndex = if (!manual && evSupported) lens.exposureCompensationRange.clamp((s.exposureCompensationEv / lens.exposureCompensationStep).roundToInt()) else null
            if (s.exposureCompensationEv != 0f && evIndex == null) why[Control.EV] = avail[Control.EV]
                ?: "Exposure compensation applies in auto exposure. Set ISO and shutter to Auto to use it."

            var awb = AwbMode.AUTO; var kelvin: Int? = null
            when (val wb = s.whiteBalance) {
                WhiteBalance.Auto -> {}
                is WhiteBalance.Preset -> if (wb.mode in lens.awbModes) awb = wb.mode else why[Control.WHITE_BALANCE] = "${wb.mode.name.lowercase().replace('_', ' ')} white balance is not offered by this camera: auto is used."
                is WhiteBalance.Kelvin -> if (lens.supportsManualPostProcessing && kelvinCalibrated) { awb = AwbMode.OFF; kelvin = wb.kelvin } else {
                    awb = nearestAwbPreset(wb.kelvin, lens)
                    why[Control.WHITE_BALANCE] = if (awb == AwbMode.AUTO) "Exact Kelvin needs colour data this camera doesn't give: auto white balance is used."
                        else "Exact Kelvin needs colour data this camera doesn't give: the nearest camera preset is used."
                }
            }

            val range = FocusRange.at(device, lens, s.zoomRatio, readout)
            var af = AfMode.CONTINUOUS_PICTURE; var d: Float? = null
            when (val f = s.focus) {
                is FocusStrategy.Manual, FocusStrategy.Infinity, FocusStrategy.Hyperfocal -> if (range.manual) {
                    af = AfMode.OFF
                    d = when (f) { is FocusStrategy.Manual -> f.diopters.coerceIn(0f, range.maxDiopters); FocusStrategy.Infinity -> 0f; else -> range.hyperfocalDiopters }
                } else why[Control.FOCUS] = range.reason!!
                FocusStrategy.Single -> af = AfMode.AUTO
                FocusStrategy.Continuous, FocusStrategy.SubjectTracking -> {}
            }
            if (s.metering != MeteringMode.MATRIX) avail[Control.METERING]?.let { why[Control.METERING] = it }
            if (s.format != ImageFormat.JPEG && s.format != ImageFormat.JPEG_MAX) avail[Control.FORMAT]?.let { why[Control.FORMAT] = it }
            if (s.timerSeconds > 0) avail[Control.TIMER]?.let { why[Control.TIMER] = it }
            if (abs(lens.zoomRatioRange.clamp(s.zoomRatio) - s.zoomRatio) > 0.01f) why[Control.ZOOM] =
                "This camera zooms from %.1fx to %.1fx.".format(lens.zoomRatioRange.lower, lens.zoomRatioRange.upper)
            return ControlPlan(ae, iso, t, evIndex, awb, kelvin, af, d, flash, why)
        }

        fun nearestAwbPreset(k: Int, l: LensInfo): AwbMode {
            val table = listOf(AwbMode.INCANDESCENT to 2850, AwbMode.WARM_FLUORESCENT to 3000, AwbMode.FLUORESCENT to 4200,
                AwbMode.DAYLIGHT to 5500, AwbMode.CLOUDY_DAYLIGHT to 6500, AwbMode.SHADE to 7500, AwbMode.TWILIGHT to 9000)
            return table.filter { it.first in l.awbModes }.minByOrNull { abs(it.second - k) }?.first ?: AwbMode.AUTO
        }
    }
}

/**
 * Which controls this camera, lens, zoom and setting combination can use. A control that is listed
 * is shown as unavailable on screen, with its reason, instead of as a control that does nothing.
 */
object ControlAvailability {
    fun of(s: CaptureSettings, lens: LensInfo, device: DeviceCapabilities?, readout: SensorReadout?): MutableMap<Control, String> {
        val out = linkedMapOf<Control, String>()
        if (!lens.supportsManualSensor) {
            out[Control.ISO] = "Manual ISO is not offered to apps on this camera."
            out[Control.SHUTTER] = "Manual shutter is not offered to apps on this camera."
        }
        if (lens.exposureCompensationRange.upper <= lens.exposureCompensationRange.lower) out[Control.EV] = "Exposure compensation is not supported on this camera."
        FocusRange.at(device, lens, s.zoomRatio, readout).reason?.let { out[Control.FOCUS] = it }
        if (lens.afModes.isNotEmpty() && lens.afModes.none { it == AfMode.AUTO || it == AfMode.CONTINUOUS_PICTURE }) out[Control.AUTOFOCUS] = "This camera has fixed focus."
        if (lens.maxMeteringRegionsAe <= 0) out[Control.METERING] = "This camera meters the whole frame only, so spot and centre-weighted can't be used."
        when {
            !lens.flashAvailable -> out[Control.FLASH] = if (lens.facing == LensFacing.FRONT) "The front camera has no flash." else "This camera has no flash."
            s.iso != null && s.shutterNs != null && lens.supportsManualSensor -> out[Control.FLASH] = "Flash needs auto exposure: set ISO and shutter to Auto to use it."
            s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER -> out[Control.FLASH] = "Flash works with single shots only, not with ${driveName(s.drive)}."
        }
        if (s.format.needsRaw && !lens.supportsRaw) out[Control.FORMAT] = "This camera doesn't give apps RAW: JPEG is saved."
        if (s.format == ImageFormat.ULTRA_HDR && !lens.supportsUltraHdr) out[Control.FORMAT] = "Ultra HDR is not offered to apps on this camera: JPEG is saved."
        if (s.drive == DriveMode.INTERVAL) out[Control.TIMER] = "Interval shooting has its own start: the timer is not used."
        return out
    }

    private fun driveName(d: DriveMode) = when (d) {
        DriveMode.BURST -> "burst"; DriveMode.BRACKET -> "brackets"; DriveMode.INTERVAL -> "interval shots"
        DriveMode.HDR_STACK -> "HDR merges"; DriveMode.NIGHT_STACK -> "night stacks"; DriveMode.LONG_EXPOSURE_STACK -> "long exposures"
        else -> d.name.lowercase()
    }
}
