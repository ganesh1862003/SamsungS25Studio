package com.s25studio.engine.preset

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.CaptureSettings
import com.s25studio.core.model.DeviceCapabilities
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.core.model.Requirement
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.exposure.ExposureEngine
import com.s25studio.engine.exposure.ExposureIntent
import com.s25studio.engine.imaging.EditRecipe

/** Live conditions the preset adapts to. */
data class Conditions(
    val lighting: LightingProfile,
    val environment: EnvironmentProfile = EnvironmentProfile.UNKNOWN,
    /** Scene EV100 from the camera's auto-exposure readout, if available. */
    val sceneEv100: Double? = null,
    val onTripod: Boolean = false,
    /** Phone rotation rate from the gyroscope (rad/s), e.g. hand shake or a moving vehicle. */
    val shakeRadS: Float = 0f,
    /** Which camera is in use. The front camera has one lens: presets use it at 1x, with its own aperture. */
    val facing: com.s25studio.core.model.LensFacing = com.s25studio.core.model.LensFacing.BACK,
    /**
     * The zoom the person is shooting at, when the live re-solve keeps it instead of the preset's own.
     * Shake and the handheld shutter limit grow with zoom: at 10x a tremor blurs ten times as much as
     * at 1x (S25, 25 Dec: a 10x shot in a dim room was solved as if at 1x).
     */
    val shootingZoom: Float? = null,
)

data class LensChoice(
    val lens: LensInfo,
    /** Zoom ratio to request on the logical camera (CameraX zoom). */
    val zoomRatio: Float,
    val targetEquivMm: Float,
    /** True when a physical lens covers the focal length without digital crop. */
    val optical: Boolean,
    val note: String,
)

data class ResolvedPreset(
    val preset: Preset,
    val conditions: Conditions,
    val mode: CameraMode,
    val lens: LensChoice?,
    val capture: CaptureSettings,
    val look: LookId,
    val lookIntensity: Float,
    val grade: GlobalGrade,
    val development: EditRecipe,
    val notes: List<String>,
    val unmetRequirements: Set<Requirement>,
)

/**
 * Preset Engine: turns an adaptive [Preset] into concrete settings for the current light, scene
 * brightness and the device's real capabilities.
 */
class PresetEngine(private val device: DeviceCapabilities, private val compatibility: ModeCompatibility) {
    companion object {
        /** Above this rotation rate the phone is treated as moving (normal hand shake is ~0.02-0.05 rad/s). */
        const val SHAKE_THRESHOLD_RAD_S = 0.08f
        const val MAX_SHAKE_BLUR_PX = 2.0
        /** Slowest shutter auto exposure uses handheld at normal frame rates. */
        const val AUTO_HANDHELD_LIMIT_S = 1.0 / 30
        /** Scene EV100 below which a preset avoids digital zoom. */
        const val LOW_LIGHT_EV = 6.0
        /** A shake-limited shutter may cost at most this much exposure before auto exposure takes over. */
        const val MAX_SHAKE_UNDEREXPOSURE_EV = 0.7
        /** A fixed exposure may be this much darker than the light calls for before ISO and then shutter give way. */
        const val MAX_UNDEREXPOSURE_EV = 1.0
        /** Past this, even after giving way, fixed settings hand over to auto exposure. */
        const val MAX_FIXED_UNDEREXPOSURE_EV = 1.5
        /** The S25's own camera never went above ISO 3200 in 303 measured photos. */
        const val STOCK_MAX_ISO = 3200
    }

    fun resolve(preset: Preset, cond: Conditions, intensity: Float = preset.intensity): ResolvedPreset {
        val notes = mutableListOf<String>()
        val adapt = preset.adaptations[cond.lighting] ?: Adaptation()
        if (adapt.advice.isNotBlank()) notes += adapt.advice

        // Mode: lighting override, then compatibility fallback.
        var mode = adapt.modeOverride ?: preset.mode
        val avail = compatibility.evaluate(mode)
        if (!avail.available) {
            notes += "${mode.title} unavailable: ${avail.note}"
            mode = avail.alternative ?: CameraMode.AUTO_SCENE
        }
        val unmet = preset.requirements.filterNot { compatibility.has(it) }.toSet()
        unmet.forEach { notes += "Device lacks ${it.label}; preset runs with a fallback." }

        // The front camera has its own lens and no zoom steps (S25 front camera, Classic Portrait: the
        // preset asked for 3x, the screen showed a 3x crop, and exposure was solved for the back lens's f/1.8).
        val front = if (cond.facing == com.s25studio.core.model.LensFacing.FRONT) device.lenses.firstOrNull { it.facing == com.s25studio.core.model.LensFacing.FRONT } else null
        var lensChoice = if (front != null) LensChoice(front, 1f, front.equivalentFocalLength35mm, true,
            "Front camera: its own ${front.equivalentFocalLength35mm.toInt()}mm-equivalent lens at 1x.") else
            cond.shootingZoom?.let { lensAtZoom(it) } ?: chooseLens(preset.lens)
        // In low light a digital crop throws away light and detail (seen on the S25: a food preset at
        // 2x, ISO 3753, soft and grey next to Samsung Camera's 1x shot). Fall back to the lens's native
        // framing; the photographer can still zoom by hand.
        val dim = (cond.sceneEv100 ?: 10.0) < LOW_LIGHT_EV
        if (dim && front == null && cond.shootingZoom == null && lensChoice != null && !lensChoice.optical) {
            val native = lensChoice.lens.equivalentFocalLength35mm
            val baseEq = lensChoice.targetEquivMm / lensChoice.zoomRatio.coerceAtLeast(0.01f)
            if (native > 0f && baseEq > 0f) {
                val zr = native / baseEq
                lensChoice = lensChoice.copy(zoomRatio = zr, targetEquivMm = native, optical = true,
                    note = "Low light: ${native.toInt()}mm-equivalent without digital zoom for a brighter, cleaner photo.")
            }
        }
        lensChoice?.let { notes += it.note }

        val policy = preset.capture
        val lens = lensChoice?.lens
        val evBias = policy.evBias + adapt.evBiasDelta
        val maxIso = adapt.maxIsoOverride ?: policy.maxIso
        // A light's drive (a night merge, a burst) replaces only a single shot: a preset built on its own
        // drive (long exposure, interval, burst) keeps it. Before, at night Fireworks and Silky Seascape lost
        // their long exposure and Star Trails its interval to a noise-reduction merge.
        val drive = adapt.driveOverride?.takeIf { policy.drive == DriveMode.SINGLE } ?: policy.drive
        val tripod = policy.tripod || cond.onTripod

        var iso: Int? = null
        var shutter: Long? = null
        // A moving phone (walking, a vehicle) needs a shutter short enough to keep shake blur under
        // ~2 px, whatever the preset's own limit is. Auto exposure can't be told that, so this switches
        // the preset to a solved manual exposure.
        val shakeCapS = if (lens != null && !tripod && cond.shakeRadS > SHAKE_THRESHOLD_RAD_S) {
            val ois = if (lens.opticalStabilization) 4.0 else 1.0
            val pxPerSecond = ExposureEngine.shakeBlurPixels(cond.shakeRadS.toDouble(), 1.0, lens, zoomOnLens(lensChoice), 4000) / ois
            if (pxPerSecond > 0) (MAX_SHAKE_BLUR_PX / pxPerSecond) else null
        } else null
        // Under the "moving" threshold the hand still shakes, and zoomed in it shows (10x, 0.06 rad/s:
        // 1/80 s smeared 5 px). When the preset fixes the exposure anyway, its shutter respects that too;
        // it is not on its own a reason to leave auto exposure.
        val steadyCapS = if (lens != null && !tripod && shakeCapS == null && cond.shakeRadS > ExposureEngine.TYPICAL_HAND_SHAKE_RAD_S) {
            val ois = if (lens.opticalStabilization) 4.0 else 1.0
            val pxPerSecond = ExposureEngine.shakeBlurPixels(cond.shakeRadS.toDouble(), 1.0, lens, zoomOnLens(lensChoice), 4000) / ois
            if (pxPerSecond > 0) (MAX_SHAKE_BLUR_PX / pxPerSecond) else null
        } else null
        // A shutter limit of 1/30 s or slower is what auto exposure already keeps to handheld, so it
        // does not justify manual exposure: auto lets the camera's own processing (multi-frame noise
        // reduction on the S25) run, which manual sensor settings turn off.
        val subjectNeedsFast = policy.maxShutterS?.let { it < AUTO_HANDHELD_LIMIT_S - 1e-6 } == true
        val wantsManual = subjectNeedsFast || policy.minShutterS != null || tripod || shakeCapS != null
        if (lens != null && lens.supportsManualSensor && wantsManual && cond.sceneEv100 != null) {
            val subjectCap = listOfNotNull(policy.maxShutterS?.takeIf { subjectNeedsFast }, shakeCapS, steadyCapS).minOrNull()
            if (shakeCapS != null && (policy.maxShutterS == null || shakeCapS < policy.maxShutterS))
                notes += "Phone is moving: shutter kept at ${com.s25studio.core.model.ShutterFormat.format((ExposureEngine.snapShutterS(shakeCapS) * 1e9).toLong())} or faster to limit blur."
            val sol = ExposureEngine.solve(
                cond.sceneEv100, lens, zoomOnLens(lensChoice),
                ExposureIntent(maxShutterForSubjectS = subjectCap, maxIso = maxIso, tripod = tripod,
                    compensationEv = evBias.toDouble(), stabilizationFactor = if (lens.opticalStabilization) 4.0 else 1.0),
            )
            iso = sol.iso; shutter = sol.shutterNs
            // The shake cap alone must never leave the photo dark: in dim light auto exposure with
            // stabilisation gives a far better picture than a frozen but black one (seen on the S25:
            // 1/400 s at ISO 1591 in a dim room, a black viewfinder).
            val onlyForShake = shakeCapS != null && !subjectNeedsFast && policy.minShutterS == null && !tripod
            if (onlyForShake && sol.underexposureEv > MAX_SHAKE_UNDEREXPOSURE_EV) {
                iso = null; shutter = null
                notes.removeAll { it.startsWith("Phone is moving") }
                notes += "Phone is moving but the light is too low for a fast shutter: hold still for a sharp photo."
            }
            // Too dark for the subject's shutter (sports at 1/1000 s indoors, birds in flight at dusk): a
            // photographer raises ISO to the camera's top first, then gives up some shutter speed, and
            // never hands over a black frame. Found by the every-combination sweep: up to 6 stops dark.
            var final = sol
            if (iso != null && sol.underexposureEv > MAX_UNDEREXPOSURE_EV) {
                val intent = ExposureIntent(maxShutterForSubjectS = subjectCap, maxIso = maxOf(maxIso, minOf(lens.isoRange?.upper ?: 3200, STOCK_MAX_ISO)),
                    tripod = tripod, compensationEv = evBias.toDouble(), stabilizationFactor = if (lens.opticalStabilization) 4.0 else 1.0)
                var s2 = ExposureEngine.solve(cond.sceneEv100, lens, zoomOnLens(lensChoice), intent)
                if (s2.underexposureEv > MAX_UNDEREXPOSURE_EV && subjectCap != null) {
                    val relaxed = subjectCap * Math.pow(2.0, s2.underexposureEv - MAX_UNDEREXPOSURE_EV * 0.5)
                    s2 = ExposureEngine.solve(cond.sceneEv100, lens, zoomOnLens(lensChoice), intent.copy(maxShutterForSubjectS = relaxed))
                    if (s2.shutterNs > sol.shutterNs * 1.2)
                        notes += "Too dark for ${com.s25studio.core.model.ShutterFormat.format(sol.shutterNs)}: shutter slowed to ${com.s25studio.core.model.ShutterFormat.format(s2.shutterNs)}, so movement may blur: hold still and follow the subject smoothly."
                }
                if (s2.underexposureEv > MAX_FIXED_UNDEREXPOSURE_EV) {
                    // Still far too dark for fixed settings: auto exposure and the low-light merge do better.
                    iso = null; shutter = null
                    notes.removeAll { it.startsWith("Too dark for") || it.startsWith("Phone is moving") }
                    notes += "Light is too low for this preset's fixed settings: auto exposure takes over. Hold still, or use Night mode."
                } else { iso = s2.iso; shutter = s2.shutterNs; final = s2 }
            }
            policy.minShutterS?.let { minS ->
                val minNs = (minS * 1e9).toLong()
                if (shutter != null && shutter!! < minNs) {
                    // Deliberate blur: lengthen shutter and drop ISO to compensate.
                    val factor = minNs.toDouble() / shutter!!
                    // A built long exposure keeps the full time (the capture adds up frames); a single
                    // frame can only go to the sensor's limit.
                    val stacked = policy.drive == DriveMode.LONG_EXPOSURE_STACK
                    shutter = if (stacked) minNs else lens.exposureTimeRangeNs?.clamp(minNs) ?: minNs
                    // ISO for the light at the new shutter, from the scene itself: dividing the old ISO assumed
                    // the old settings were correct, which they weren't when ISO had hit its cap (panning at
                    // EV 5 came out 3 stops dark).
                    val n = lens.apertures.firstOrNull() ?: 1.8f
                    val needIso = 100.0 * n * n / (Math.pow(2.0, cond.sceneEv100!! - evBias) * (shutter!! / 1e9))
                    val isoTop = maxOf(maxIso, minOf(lens.isoRange?.upper ?: STOCK_MAX_ISO, STOCK_MAX_ISO))
                    iso = ExposureEngine.snapIso(needIso.toInt().coerceAtMost(isoTop)).let { lens.isoRange?.clamp(it) ?: it }
                    val darkBy = kotlin.math.log2(needIso / iso!!)
                    if (!stacked && darkBy > MAX_FIXED_UNDEREXPOSURE_EV) {
                        iso = null; shutter = null
                        notes += "Light is too low for this preset's fixed settings: auto exposure takes over. Hold still, or use Night mode."
                    } else if (!stacked && darkBy > 0.5) notes += "Light is limited: about %.1f EV under target at ISO %d. Hold still for a sharp photo.".format(darkBy, iso)
                    if (!stacked && iso != null && iso!! <= (lens.isoRange?.lower ?: 0) * 1.1 && needIso < iso!! / 1.6) {
                        // Too bright for the slow shutter even at base ISO, and a phone has no ND filter: use the
                        // slowest shutter that doesn't wash the photo out (panning at 1/30 s was 6 EV over in sun).
                        val okS = ExposureEngine.snapShutterS(shutter!! / 1e9 * needIso / iso!!)
                        val okNs = (okS * 1e9).toLong().let { lens.exposureTimeRangeNs?.clamp(it) ?: it }
                        shutter = okNs
                        notes += "Too bright for ${com.s25studio.core.model.ShutterFormat.format(minNs)}: shutter shortened to ${com.s25studio.core.model.ShutterFormat.format(okNs)} so the photo isn't washed out; there will be less motion blur."
                    }
                }
            }
            if (iso != null && final.underexposureEv > 0.5) notes += "Light is limited: about %.1f EV under target at ISO %d. Consider Night mode or a support.".format(final.underexposureEv, final.iso)
        } else if (wantsManual && (lens == null || !lens.supportsManualSensor)) {
            notes += "Manual exposure not supported on this lens; using auto exposure with ${"%+.1f".format(evBias)} EV."
        }

        // Lighting adaptations used to pin a Kelvin value for the guessed light. A Kelvin setting only
        // moves warm/cool, so under LED or tube light it left a green cast the camera's auto white
        // balance (which also corrects tint) avoids. Only a preset's deliberate creative Kelvin is kept;
        // the adaptation's warmth intent stays in its grade.
        val wb = policy.whiteBalanceK?.let { WhiteBalance.Kelvin(it) } ?: WhiteBalance.Auto
        var format = policy.format
        if (format.needsRaw && lens?.supportsRaw != true) { format = ImageFormat.JPEG_MAX; notes += "RAW not available; capturing max-quality JPEG." }
        val focus = when (val f = policy.focus) {
            is FocusStrategy.Manual -> if (lens?.supportsManualFocus == true) f else FocusStrategy.Continuous
            FocusStrategy.Hyperfocal, FocusStrategy.Infinity -> if (lens?.supportsManualFocus == true) f else FocusStrategy.Continuous
            else -> f
        }

        val t = intensity.coerceIn(0f, 1.5f)
        val look = adapt.lookOverride ?: preset.look
        val lookIntensity = (preset.lookIntensity * adapt.lookIntensityScale * t).coerceIn(0f, 1.5f)
        val colour = GlobalGrade.lerp(GlobalGrade.NEUTRAL, preset.colour, t)
        val grade = GlobalGrade.stack(colour, GlobalGrade.lerp(GlobalGrade.NEUTRAL, adapt.gradeDelta, t))

        val capture = CaptureSettings(
            iso = iso, shutterNs = shutter, exposureCompensationEv = if (iso != null) 0f else evBias,
            whiteBalance = wb, focus = focus, metering = adapt.meteringOverride ?: policy.metering,
            zoomRatio = lensChoice?.zoomRatio ?: 1f, format = format, drive = drive,
            look = look, lookIntensity = lookIntensity, flash = policy.flash,
            timerSeconds = if (drive == DriveMode.TIMER || tripod) 2 else 0,
        )
        val dev = EditRecipe(
            look = look, lookIntensity = lookIntensity, grade = GlobalGrade.stack(grade, preset.development.grade),
            detail = preset.development.detail, effects = preset.development.effects,
        )
        return ResolvedPreset(preset, cond, mode, lensChoice, capture, look, lookIntensity, grade, dev, notes.distinct(), unmet)
    }

    /**
     * Picks the lens/zoom for a recommended focal range using the real lens list. Zoom ratios are
     * relative to the default back camera (which is what CameraX zoom ratio refers to).
     */
    /**
     * How far the chosen physical lens is zoomed. A [LensChoice]'s zoomRatio is the logical camera's
     * (3 = 67mm on the S25); on the 3x lens itself that is 1x, so shake and the handheld limit must use
     * this, not the logical ratio (which counted the 3x twice and made 3x presets ~1.6 EV too dark).
     */
    fun zoomOnLens(c: LensChoice): Float {
        val eq = c.lens.equivalentFocalLength35mm
        return if (eq > 0f && c.targetEquivMm > 0f) (c.targetEquivMm / eq).coerceAtLeast(1f) else c.zoomRatio
    }

    /** The lens the back camera uses at a given (logical) zoom, as the person set it. */
    fun lensAtZoom(zoom: Float): LensChoice? {
        val back = device.backLenses
        if (back.isEmpty()) return null
        val base = device.defaultBackCameraId?.let { device.lens(it) } ?: back.first()
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: 24f
        val zr = zoom.coerceIn(base.zoomRatioRange.lower, base.zoomRatioRange.upper)
        val eq = baseEq * zr
        val physical = back.filter { it.equivalentFocalLength35mm > 0f && it.equivalentFocalLength35mm <= eq * 1.05f }.maxByOrNull { it.equivalentFocalLength35mm }
            ?: back.minByOrNull { it.equivalentFocalLength35mm }
        val crop = physical?.let { eq / it.equivalentFocalLength35mm } ?: zr
        return LensChoice(physical ?: base, zr, eq, crop <= 1.1f, "Lens: ${eq.toInt()}mm-equivalent at your %.1fx.".format(zr))
    }

    fun chooseLens(rec: LensRecommendation): LensChoice? {
        val back = device.backLenses
        if (back.isEmpty()) return null
        val base = device.defaultBackCameraId?.let { device.lens(it) } ?: back.first()
        val baseEq = base.equivalentFocalLength35mm.takeIf { it > 0f } ?: 24f
        val target = ((rec.minEquivMm + rec.maxEquivMm) / 2f)
        val raw = target / baseEq
        // Snap near-integer ratios (2.95 -> 3) like the lens buttons do, so a preset's lens matches a button.
        val snapped = if (raw >= 1f && kotlin.math.abs(raw - kotlin.math.round(raw)) < 0.15f) kotlin.math.round(raw) else raw
        val zr = snapped.coerceIn(base.zoomRatioRange.lower, base.zoomRatioRange.upper)
        val achievedEq = baseEq * zr
        // Physical lens whose native focal length is at or just below the target gives optical quality.
        val physical = back.filter { it.equivalentFocalLength35mm > 0f && it.equivalentFocalLength35mm <= achievedEq * 1.05f }
            .maxByOrNull { it.equivalentFocalLength35mm }
        val crop = if (physical != null) achievedEq / physical.equivalentFocalLength35mm else zr
        val optical = crop <= 1.1f
        val note = when {
            achievedEq < rec.minEquivMm * 0.95f -> "Longest available reach is ${achievedEq.toInt()}mm-equivalent (preset prefers ${rec.minEquivMm.toInt()}mm+)."
            optical -> "Lens: ${achievedEq.toInt()}mm-equivalent (optical)."
            crop <= 2.05f && (physical?.pixelArray?.megapixels ?: 0.0) >= 40.0 ->
                "Lens: ${achievedEq.toInt()}mm-equivalent via %.1fx sensor crop of a high-resolution sensor.".format(crop)
            else -> "Lens: ${achievedEq.toInt()}mm-equivalent includes %.1fx digital zoom.".format(crop)
        }
        return LensChoice(physical ?: base, zr, achievedEq, optical, note)
    }
}
