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
    const val MAX_FRAMES = 8
    /** With more of the view than this washed out, the merge adds no brightness. */
    const val CLIP_NO_GAIN = 0.02f

    /** Rounds down to a whole number of 10 ms (one cycle of 50 Hz light flicker) when 10 ms or longer. */
    fun flickerSafe(t: Double): Double = if (t >= 0.01) kotlin.math.floor(t / 0.01 + 1e-6) * 0.01 else t

    /**
     * [autoIso]/[autoExposureNs] are what auto exposure is using right now. Returns null when one
     * normal frame is fine (bright enough, or already fast).
     */
    /**
     * [moving]: the live view shows movement that isn't the hand's. [highlightClip] is the share of the view already washed out to white: then no gain is added after
     * the merge (S25, 25 Dec: a cake on a white plate got +0.5 EV while the app's own tip asked for
     * -0.7 EV, and the plate and white chocolate lost their detail).
     */
    fun plan(autoIso: Int?, autoExposureNs: Long?, lens: LensInfo, people: Boolean, focalEq35: Double? = null, highlightClip: Float = 0f, moving: Boolean = false): Plan? {
        val iso = autoIso ?: return null
        val t = (autoExposureNs ?: return null) / 1e9
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        // Zoomed in, hand shake is magnified: the classic 1/focal-length rule, with one stop of credit
        // for stabilisation (S25 at 3x, 69 mm: auto chose 1/8 s at ISO 800 and the moon doubled).
        // Stabilised lenses get two stops of credit (the S25's wide and 3x lenses have OIS). With one
        // stop, 10x merged even at 1/100 s and ISO 200, and 3x took 1/69 s frames at ISO 3200 where the
        // stock camera shoots 1/33 s at ISO 500-1000.
        val credit = if (lens.opticalStabilization) 4.0 else 2.0
        val slowForLens = focalEq35 != null && focalEq35 > 0 && t > credit / focalEq35
        // Judge by the total light auto exposure wants (ISO x time), not by how it happens to split it:
        // on the S25 a night street was shot at ISO 2343, 1/33 s as one grainy frame, while the live
        // view a moment earlier may have read just under ISO 1600 or just faster than 1/45 s.
        val dim = iso * t >= MIN_ISO * SLOW_SHUTTER_S * 0.9 && t >= 1.0 / 60
        if (!slowForLens && !dim) return null
        // People move: 1/60 s freezes a gesture; still scenes can use 1/50 s. Long lenses need faster.
        // Frames are whole multiples of 10 ms (1/50, 1/100 s), as the stock camera's are, so lights on
        // 50 Hz mains don't band. People: 1/50 s is within a hair of the classic 1/60 s.
        val base = 1.0 / 50
        // Stock S25 keeps 1/33 s from 3x to 5x in dim light (612 measured photos): two stops of OIS credit.
        val lensLimit = focalEq35?.takeIf { it > 0 }?.let { credit / it } ?: base
        val light = iso * t // ISO-seconds auto exposure wanted
        val isoCap = min(isoR.upper, 6400)
        // People seen moving (dancing, a party): the merge keeps them from one frame, so that frame has to be
        // sharp by itself. 1/100 s, unless it is so dark that they would need more than a stop of gain.
        val dance = people && moving && light / (isoCap * 0.01) <= 2.0
        val frameT = flickerSafe(minOf(if (dance) 0.01 else base, lensLimit)).coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val frameIso = (light / frameT).coerceIn(isoR.lower.toDouble(), isoCap.toDouble())
        val gain = if (highlightClip > CLIP_NO_GAIN) 0.0 else log2(light / (frameIso * frameT)).coerceIn(0.0, MAX_GAIN_EV)
        // Each stop of gain doubles the noise; more frames pay it back (noise falls with sqrt(frames)).
        // The frames together also gather at least the light of the one frame they replace.
        val frames = maxOf(when { gain < 0.5 -> 4; gain < 1.25 -> 6; else -> 8 }, kotlin.math.ceil(t / frameT).toInt()).coerceAtMost(MAX_FRAMES)
        return Plan(frames, ExposureEngine.snapIso(frameIso.toInt()).coerceIn(isoR.lower, isoCap), (frameT * 1e9).toLong(), gain)
    }
}
