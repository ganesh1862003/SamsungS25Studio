package com.s25studio.core.model

import kotlin.math.abs

/**
 * Compares what the app asked the camera for with what the camera reports it actually used for
 * each frame (Camera2 CaptureResult). This is how the app knows a setting really took effect,
 * rather than assuming it did.
 */
object SettingsVerifier {
    enum class Status { OK, MISMATCH, NOT_REPORTED, NOT_APPLICABLE }

    data class Check(val setting: String, val requested: String, val actual: String, val status: Status, val note: String? = null) {
        val failed get() = status == Status.MISMATCH
        fun line() = "${when (status) { Status.OK -> "PASS"; Status.MISMATCH -> "FAIL"; Status.NOT_REPORTED -> "N/R "; Status.NOT_APPLICABLE -> "N/A " }}  " +
            "$setting: asked $requested, camera used $actual" + (note?.let { " ($it)" } ?: "")
    }

    /** Relative tolerance for ISO and shutter: the HAL may round to its own steps. */
    const val EXPOSURE_TOLERANCE = 0.12
    const val FOCUS_TOLERANCE_D = 0.35f
    const val ZOOM_TOLERANCE = 0.06f
    const val WB_TOLERANCE_K = 900

    /**
     * Checks every setting in [s] that the app controls manually on [lens].
     * Automatic settings are reported as N/A: there is nothing fixed to compare against.
     */
    fun verify(s: CaptureSettings, r: SensorReadout, lens: LensInfo, device: DeviceCapabilities? = null): List<Check> = buildList {
        val manualExposure = s.isManualExposure && lens.supportsManualSensor
        // On a logical multi-camera the physical lens in use (e.g. the ultra-wide at 0.6x) can have a
        // narrower range than the logical camera reports; the camera clamping to it is not a failure.
        val physical = r.activePhysicalCameraId?.takeIf { lens.isLogicalMultiCamera && it in lens.physicalCameraIds }?.let { device?.lens(it) }
        if (manualExposure) {
            var wantIso = lens.isoRange?.clamp(s.iso!!) ?: s.iso!!
            physical?.isoRange?.let { wantIso = it.clamp(wantIso) }
            var wantT = lens.exposureTimeRangeNs?.clamp(s.shutterNs!!) ?: s.shutterNs!!
            physical?.exposureTimeRangeNs?.let { wantT = it.clamp(wantT) }
            add(relative("ISO", wantIso.toDouble(), r.iso?.toDouble(), { it.toInt().toString() }))
            add(relative("Shutter", wantT.toDouble(), r.exposureNs?.toDouble(), { ShutterFormat.format(it.toLong()) }))
            if (r.aeOff == false) add(Check("Auto-exposure", "off", "on", Status.MISMATCH, "camera kept auto-exposure running"))
        } else {
            add(Check("Exposure", "auto", r.iso?.let { "ISO $it, ${r.exposureNs?.let(ShutterFormat::format) ?: "?"}" } ?: "not reported", Status.NOT_APPLICABLE))
            if (s.exposureCompensationEv != 0f && lens.exposureCompensationRange.upper > lens.exposureCompensationRange.lower) {
                val idx = Math.round(s.exposureCompensationEv / lens.exposureCompensationStep).coerceIn(lens.exposureCompensationRange.lower, lens.exposureCompensationRange.upper)
                add(when (val got = r.aeCompensationIndex) {
                    null -> Check("Exposure compensation", "%+.1f EV".format(s.exposureCompensationEv), "not reported", Status.NOT_REPORTED)
                    else -> Check("Exposure compensation", "%+.1f EV".format(idx * lens.exposureCompensationStep), "%+.1f EV".format(got * lens.exposureCompensationStep),
                        if (got == idx) Status.OK else Status.MISMATCH)
                })
            }
        }

        // The focus range of the physical lens in use (fixed focus on the ultra-wide, ~40 cm on the 3x).
        val focusRange = FocusRange.at(device, lens, s.zoomRatio, r)
        val wantFocus: Float? = when (val f = s.focus) {
            is FocusStrategy.Manual -> f.diopters.coerceIn(0f, focusRange.maxDiopters)
            FocusStrategy.Infinity -> 0f
            FocusStrategy.Hyperfocal -> focusRange.hyperfocalDiopters
            else -> null
        }
        if (wantFocus != null && !focusRange.manual) add(Check("Focus distance", "-", "-", Status.NOT_APPLICABLE, focusRange.reason))
        else if (wantFocus != null) {
            val got = r.focusDistanceDiopters
            add(when {
                got == null -> Check("Focus distance", fmtD(wantFocus), "not reported", Status.NOT_REPORTED)
                else -> Check("Focus distance", fmtD(wantFocus), fmtD(got), if (abs(got - wantFocus) <= FOCUS_TOLERANCE_D) Status.OK else Status.MISMATCH,
                    when {
                        r.afOff == false -> "autofocus still running"
                        // Phones report their farthest calibrated focus position, not a true 0 dioptres.
                        wantFocus <= 0.01f && got > 0.01f && abs(got - wantFocus) <= FOCUS_TOLERANCE_D ->
                            "this is the camera's farthest focus position: phones report a calibrated far end rather than exactly infinity"
                        else -> null
                    })
            })
        } else add(Check("Focus", focusName(s.focus), r.focusDistanceDiopters?.let(::fmtD) ?: "not reported", Status.NOT_APPLICABLE))

        when (val wb = s.whiteBalance) {
            is WhiteBalance.Kelvin -> if (lens.supportsManualPostProcessing && lens.colorCalibration != null) {
                val got = r.awbCct
                add(when {
                    got == null -> Check("White balance", "${wb.kelvin}K", "not reported", Status.NOT_REPORTED)
                    else -> Check("White balance", "${wb.kelvin}K", "${got}K", if (abs(got - wb.kelvin) <= WB_TOLERANCE_K) Status.OK else Status.MISMATCH,
                        "Kelvin is approximate; checked to ±${WB_TOLERANCE_K}K")
                })
            } else add(Check("White balance", "${wb.kelvin}K", "nearest preset", Status.NOT_APPLICABLE, if (lens.supportsManualPostProcessing) "no colour calibration reported" else "no MANUAL_POST_PROCESSING"))
            else -> add(Check("White balance", if (wb is WhiteBalance.Auto) "auto" else "preset", r.awbCct?.let { "${it}K" } ?: "not reported", Status.NOT_APPLICABLE))
        }

        val gotZoom = r.zoomRatio
        val wantZoom = lens.zoomRatioRange.clamp(s.zoomRatio)
        // Some HALs (seen on the Galaxy S25) report CONTROL_ZOOM_RATIO as 1.0 in results even after
        // switching lenses. When the reported ratio disagrees, check which physical lens is streaming:
        // if it is the one this zoom needs, the zoom did apply and only the reported number is wrong.
        val expectedPhys = device?.let { expectedPhysical(it, lens, wantZoom) }
        val physMatches = expectedPhys != null && (r.activePhysicalCameraId == expectedPhys.cameraId ||
            (r.activePhysicalCameraId == null && r.lensFocalLengthMm != null && expectedPhys.focalLengthsMm.any { abs(it - r.lensFocalLengthMm) < 0.15f }))
        add(when {
            gotZoom == null -> Check("Zoom", "%.2fx".format(wantZoom), "not reported", Status.NOT_REPORTED)
            abs(gotZoom - wantZoom) <= ZOOM_TOLERANCE * maxOf(1f, wantZoom) -> Check("Zoom", "%.2fx".format(wantZoom), "%.2fx".format(gotZoom), Status.OK)
            physMatches -> Check("Zoom", "%.2fx".format(wantZoom), "camera ${expectedPhys!!.cameraId} active (reports %.2fx)".format(gotZoom), Status.OK,
                "the camera reports a zoom of %.2fx, but the expected lens is streaming".format(gotZoom))
            else -> Check("Zoom", "%.2fx".format(wantZoom), "%.2fx".format(gotZoom) + (r.activePhysicalCameraId?.let { " on camera $it" } ?: ""), Status.MISMATCH)
        })
    }

    /**
     * For a lens shortcut: which physical lens the logical camera actually streamed from,
     * checked by the camera's reported active physical id, or failing that its focal length.
     */
    fun verifyLens(option: LensOption, expected: LensInfo?, r: SensorReadout): Check {
        if (!option.optical || expected == null) {
            return Check("Lens ${option.label}", "digital crop", r.activePhysicalCameraId?.let { "camera $it" } ?: "-", Status.NOT_APPLICABLE)
        }
        r.activePhysicalCameraId?.let { id ->
            return Check("Lens ${option.label}", "camera ${expected.cameraId} (${expected.role.label})", "camera $id",
                if (id == expected.cameraId) Status.OK else Status.MISMATCH)
        }
        val f = r.lensFocalLengthMm ?: return Check("Lens ${option.label}", expected.role.label, "not reported", Status.NOT_REPORTED)
        val want = expected.primaryFocalLengthMm
        return Check("Lens ${option.label}", "%.1f mm (%s)".format(want, expected.role.label), "%.1f mm".format(f),
            if (abs(f - want) <= 0.1f * want) Status.OK else Status.MISMATCH)
    }

    /** The physical lens behind an optical shortcut on [base] (a logical camera), if any. */
    /** The physical member of a logical camera that should stream at [zoom]: the longest lens not longer than the zoomed view. */
    fun expectedPhysical(device: DeviceCapabilities, base: LensInfo, zoom: Float): LensInfo? {
        if (!base.isLogicalMultiCamera) return null
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: return null
        val members = base.physicalCameraIds.mapNotNull(device::lens).filter { it.equivalentFocalLength35mm > 0f }
        val target = baseEq * zoom * 1.05f
        return members.filter { it.equivalentFocalLength35mm <= target }.maxByOrNull { it.equivalentFocalLength35mm }
            ?: members.minByOrNull { it.equivalentFocalLength35mm }
    }

    fun physicalFor(device: DeviceCapabilities, base: LensInfo, option: LensOption): LensInfo? {
        if (!option.optical || !base.isLogicalMultiCamera) return null
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: return null
        return base.physicalCameraIds.mapNotNull(device::lens)
            .minByOrNull { abs(it.equivalentFocalLength35mm / baseEq - option.zoomRatio) }
    }

    private fun relative(name: String, want: Double, got: Double?, fmt: (Double) -> String): Check = when {
        got == null -> Check(name, fmt(want), "not reported", Status.NOT_REPORTED)
        else -> Check(name, fmt(want), fmt(got), if (abs(got - want) <= EXPOSURE_TOLERANCE * want) Status.OK else Status.MISMATCH)
    }

    private fun fmtD(d: Float) = if (d <= 0.01f) "∞" else "%.2f m".format(1f / d)
    private fun focusName(f: FocusStrategy) = when (f) {
        FocusStrategy.Continuous -> "continuous AF"; FocusStrategy.Single -> "single AF"; FocusStrategy.SubjectTracking -> "tracking AF"
        else -> "manual"
    }
}
