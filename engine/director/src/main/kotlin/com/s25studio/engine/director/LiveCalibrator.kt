package com.s25studio.engine.director

import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.SensorReadout
import com.s25studio.engine.exposure.ExposureEngine
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * Live calibration: keeps a mode's settings matched to what the camera actually sees.
 *
 * 1. [meter] measures scene brightness from the live preview. While auto-exposure runs, the
 *    sensor readout already reflects the scene. While the app drives exposure manually (preset
 *    modes), the readout only echoes the app's own ISO/shutter, so the measured brightness of the
 *    frame is used to correct it: a frame 1 stop brighter than mid-grey means the scene is 1 EV
 *    brighter than the settings assume.
 * 2. [update] smooths the metered EV and decides when the active mode should be re-solved: a
 *    sustained change of at least [evThreshold] stops, or a change in the detected lighting.
 *    Short flickers (a passing car's headlights, panning across a lamp) are ignored.
 */
class LiveCalibrator(
    private val evThreshold: Double = 0.5,
    private val samplesToConfirm: Int = 2,
    private val minIntervalMs: Long = 1500,
    private val smoothing: Double = 0.4,
) {
    data class Decision(val sceneEv100: Double, val lighting: LightingProfile?, val reason: String)

    private var ema: Double? = null
    private var appliedEv: Double? = null
    private var appliedLighting: LightingProfile? = null
    private var pending = 0
    private var lastApplyMs = Long.MIN_VALUE / 2

    /** Smoothed metered scene EV100, if any sample has been seen. */
    val currentEv: Double? get() = ema

    /** Call after the mode was (re)applied with [ev] and [lighting], so changes are measured from there. */
    fun markApplied(ev: Double?, lighting: LightingProfile?, nowMs: Long) {
        appliedEv = ev; appliedLighting = lighting; pending = 0; lastApplyMs = nowMs
    }

    fun reset() { ema = null; appliedEv = null; appliedLighting = null; pending = 0 }

    fun update(meteredEv: Double?, lighting: LightingProfile?, nowMs: Long): Decision? {
        if (meteredEv == null) return null
        val e = ema?.let { it + smoothing * (meteredEv - it) } ?: meteredEv
        ema = e
        val base = appliedEv ?: run { appliedEv = e; appliedLighting = lighting; return null }
        val delta = e - base
        val lightingChanged = lighting != null && appliedLighting != null && lighting != appliedLighting
        // Both the smoothed and the latest sample must agree, so the smoothing lag of a single spike
        // cannot trigger a recalibration on its own.
        val rawAgrees = abs(meteredEv - base) >= evThreshold && (meteredEv - base) * delta > 0
        if ((abs(delta) >= evThreshold && rawAgrees) || lightingChanged) pending++ else pending = 0
        if (pending < samplesToConfirm || nowMs - lastApplyMs < minIntervalMs) return null
        val reason = when {
            lightingChanged && abs(delta) >= evThreshold -> "Light changed to ${lighting!!.label}, scene %+.1f EV".format(meteredEv - base)
            lightingChanged -> "Light changed to ${lighting!!.label}"
            else -> "Scene %s by %.1f EV".format(if (meteredEv > base) "brighter" else "darker", abs(meteredEv - base))
        }
        // The change is confirmed: settle on the latest measurement instead of the lagging average,
        // so one scene change produces one recalibration rather than a staircase of them.
        ema = meteredEv
        markApplied(meteredEv, lighting ?: appliedLighting, nowMs)
        return Decision(meteredEv, lighting, reason)
    }

    companion object {
        /** sRGB-encoded value of 18% grey: what a correctly exposed average scene renders to. */
        private const val MID_GREY_LINEAR = 0.18
        private const val MAX_CORRECTION_EV = 4.0

        /**
         * Scene EV100 from the live view. [manualExposure] is true when the app has set ISO and
         * shutter itself (AE off), so the frame brightness must correct the settings' EV.
         */
        fun meter(readout: SensorReadout, aperture: Float?, stats: FrameStats?, manualExposure: Boolean, evCompensation: Float = 0f): Double? {
            val iso = readout.iso ?: return null
            val t = readout.exposureNs ?: return null
            val n = readout.apertureF ?: aperture ?: return null
            val settingsEv = ExposureEngine.sceneEv100FromReadout(n, t, iso)
            if (!manualExposure) return settingsEv + evCompensation // AE biased by compensation: undo the bias
            val s = stats ?: return settingsEv
            return settingsEv + brightnessOffsetEv(s)
        }

        /** Stops by which the frame is brighter (+) or darker (-) than mid-grey, clamped and clip-aware. */
        fun brightnessOffsetEv(s: FrameStats): Double {
            // A bright window or sky in part of the frame (more than 5% washed out) drags the average up,
            // and following it darkens the person in front (S25 front camera in a car: windows white,
            // Classic Portrait at ISO 100 left the face about 1.3 stops dark). Then meter on the median,
            // which is what most of the picture, and the subject, actually looks like.
            val windowInView = s.highlightClipFraction > 0.05f
            val v = if (windowInView) minOf(s.meanLuma, s.p50) else s.meanLuma
            val lin = srgbToLinear(v.toDouble().coerceIn(1e-4, 1.0))
            var ev = ln(lin / MID_GREY_LINEAR) / ln(2.0)
            // Clipping hides how far off the exposure is: push the estimate further out, but only when
            // the whole picture is bright, not when a window is.
            if (s.highlightClipFraction > 0.2f && s.p50 > 0.6f) ev = maxOf(ev, 1.5)
            if (s.shadowClipFraction > 0.5f) ev = minOf(ev, -1.5)
            return ev.coerceIn(-MAX_CORRECTION_EV, MAX_CORRECTION_EV)
        }

        private fun srgbToLinear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
}
