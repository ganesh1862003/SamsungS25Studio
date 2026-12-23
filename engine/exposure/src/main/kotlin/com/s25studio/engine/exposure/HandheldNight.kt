package com.s25studio.engine.exposure

import com.s25studio.core.model.LensInfo
import kotlin.math.log2
import kotlin.math.min

/**
 * Handheld low light for ordinary (Auto) shots. When auto exposure has gone slow and high-ISO
 * (S25 in a dim restaurant: ISO 3156-7227 at 1/25 s, people and plates soft), one long frame
 * blurs from hand shake and from people moving. Instead take several short frames, merge them with
 * alignment (ghost-rejected, so moving people don't double), and make up the remaining light with
 * gain on the merged, low-noise result.
 */
object HandheldNight {
    data class Plan(val frames: Int, val iso: Int, val shutterNs: Long, val gainEv: Double) {
        val note: String get() = "low-light merge of $frames frames at ISO $iso, 1/${(1e9 / shutterNs).toInt()} s" +
            if (gainEv >= 0.05) ", +%.1f EV".format(gainEv) else ""
    }

    /** Slowest auto shutter that is still kept as a single shot. */
    const val SLOW_SHUTTER_S = 1.0 / 45
    const val MIN_ISO = 1600
    /** Most gain added after the merge; past this the deep shadows turn to mush even when merged. */
    const val MAX_GAIN_EV = 2.0

    /**
     * [autoIso]/[autoExposureNs] are what auto exposure is using right now. Returns null when one
     * normal frame is fine (bright enough, or already fast).
     */
    fun plan(autoIso: Int?, autoExposureNs: Long?, lens: LensInfo, people: Boolean): Plan? {
        val iso = autoIso ?: return null
        val t = (autoExposureNs ?: return null) / 1e9
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        if (t < SLOW_SHUTTER_S || iso < MIN_ISO) return null
        // People move: 1/60 s freezes a gesture; still scenes can use 1/50 s.
        val frameT = (if (people) 1.0 / 60 else 1.0 / 50).coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val light = iso * t // ISO-seconds auto exposure wanted
        val isoCap = min(isoR.upper, 6400)
        val frameIso = (light / frameT).coerceIn(isoR.lower.toDouble(), isoCap.toDouble())
        val gain = log2(light / (frameIso * frameT)).coerceIn(0.0, MAX_GAIN_EV)
        // Each stop of gain doubles the noise; more frames pay it back (noise falls with sqrt(frames)).
        val frames = when { gain < 0.5 -> 4; gain < 1.25 -> 6; else -> 8 }
        return Plan(frames, ExposureEngine.snapIso(frameIso.toInt()).coerceIn(isoR.lower, isoCap), (frameT * 1e9).toLong(), gain)
    }
}
