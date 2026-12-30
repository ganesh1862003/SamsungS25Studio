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
    data class Plan(val frames: Int, val iso: Int, val shutterNs: Long, val gainEv: Double,
                    /** Frames slow enough that the hand may blur some: all are taken first, and the sharpest leads the merge. */
                    val pickSharpest: Boolean = false) {
        val note: String get() = "low-light merge of $frames frames at ISO $iso, 1/${(1e9 / shutterNs).toInt()} s" +
            if (gainEv >= 0.05) ", +%.1f EV".format(gainEv) else ""
    }

    /** Slowest auto shutter that is still kept as a single shot. */
    const val SLOW_SHUTTER_S = 1.0 / 45
    const val MIN_ISO = 1600
    /** Auto shutters faster than this freeze things on purpose. 1/60 s itself is reported as 16,666,666 ns, a hair less than 1/60 (S25, 30 Dec: a portrait at ISO 3182 stayed one grainy frame). */
    const val FAST_SHUTTER_S = 1.0 / 60 - 1e-5
    /** Most gain added after the merge; past this the deep shadows turn to mush even when merged. */
    const val MAX_GAIN_EV = 2.0
    const val MAX_FRAMES = 8
    /** With more of the view than this washed out, the merge adds no brightness. */
    const val CLIP_NO_GAIN = 0.02f

    /** In a still scene, frames get slower than 1/50 s rather than go above this ISO, as far as the hand allows. */
    const val STILL_ISO = 3200
    /** Slowest frame by hand, and with the phone resting still. The stock camera took 1/8 s for a plate on a dark floor (S25, 29 Dec). */
    const val SLOWEST_HAND_S = 0.08
    const val SLOWEST_STEADY_S = 0.12
    /** Hand movement during one frame, in pixels of a 12 MP photo, that still looks sharp. */
    const val MAX_BLUR_PX = 2.0

    /** Brightness (0..1) the brightest twentieth of a normally exposed photo reaches at least. */
    private const val LIT_P95 = 0.6
    private const val MOST_MISSING_EV = 2.5

    /**
     * How many stops darker than a normal photo the live view is, 0 when it isn't. In a very dark room auto
     * exposure stops at its limit (S25: ISO 7227, 1/25 s) and shows a view about two stops too dark, and a merge at
     * that exposure stays as dark. Judged by the brightest parts, so a night street with its lamps, or a lit
     * stage, stays a night scene. A view that is nearly black (a covered lens, open sky) is left alone.
     */
    fun missingEv(p50: Float, p95: Float, highlightClip: Float): Double {
        if (p50 < 0.04f || p95 <= 0f || highlightClip > CLIP_NO_GAIN) return 0.0
        fun lin(v: Double) = if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        val ev = log2(lin(LIT_P95) / lin(p95.toDouble()))
        // A candle or a lamp in view: it is meant to be the brightest thing.
        return if (ev < 0.4) 0.0 else ev.coerceAtMost(if (highlightClip > 0.002f) 1.0 else MOST_MISSING_EV)
    }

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
    fun plan(autoIso: Int?, autoExposureNs: Long?, lens: LensInfo, people: Boolean, focalEq35: Double? = null, highlightClip: Float = 0f, moving: Boolean = false,
             /** From [missingEv]. */
             missingEv: Double = 0.0,
             /** How fast the hand turns the phone (rad/s), or null when unknown: then no frame is slower than 1/50 s. */
             handSpeed: Float? = null,
             /** The phone rests on something. */
             steady: Boolean = false): Plan? {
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
        val dim = iso * t >= MIN_ISO * SLOW_SHUTTER_S * 0.9 && t >= FAST_SHUTTER_S
        if (!slowForLens && !dim) return null
        // People move: 1/60 s freezes a gesture; still scenes can use 1/50 s. Long lenses need faster.
        // Frames are whole multiples of 10 ms (1/50, 1/100 s), as the stock camera's are, so lights on
        // 50 Hz mains don't band. People: 1/50 s is within a hair of the classic 1/60 s.
        val base = 1.0 / 50
        // Stock S25 keeps 1/33 s from 3x to 5x in dim light (612 measured photos): two stops of OIS credit.
        val lensLimit = focalEq35?.takeIf { it > 0 }?.let { credit / it } ?: base
        val light = iso * t * Math.pow(2.0, missingEv) // ISO-seconds the photo needs
        val isoCap = min(isoR.upper, 6400)
        // People seen moving (dancing, a party): the merge keeps them from one frame, so that frame has to be
        // sharp by itself. 1/100 s, unless it is so dark that they would need more than a stop of gain.
        val dance = people && moving && light / (isoCap * 0.01) <= 2.0
        // Nothing moves but the hand: slower frames gather more light, which beats a higher ISO (the phone smears fine
        // detail to hide its noise), as long as the hand is calm enough.
        val slow = if (people || moving || light / base <= STILL_ISO) base else {
            val calm = when {
                steady -> SLOWEST_STEADY_S
                handSpeed == null -> base
                else -> {
                    val perSecond = ExposureEngine.shakeBlurPixels(handSpeed.toDouble(), 1.0, lens, ((focalEq35 ?: 0.0) / lens.equivalentFocalLength35mm).toFloat().coerceAtLeast(1f), 4000) /
                        (if (lens.opticalStabilization) 4.0 else 1.0)
                    minOf(SLOWEST_HAND_S, MAX_BLUR_PX / maxOf(perSecond, 1e-3), lensLimit)
                }
            }
            minOf(light / STILL_ISO, calm).coerceAtLeast(base)
        }
        val frameT = flickerSafe(minOf(if (dance) 0.01 else slow, if (steady) SLOWEST_STEADY_S else lensLimit)).coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val frameIso = (light / frameT).coerceIn(isoR.lower.toDouble(), isoCap.toDouble())
        val gain = if (highlightClip > CLIP_NO_GAIN) 0.0 else log2(light / (frameIso * frameT)).coerceIn(0.0, MAX_GAIN_EV)
        // Each stop of gain doubles the noise; more frames pay it back (noise falls with sqrt(frames)).
        // The frames together also gather at least the light of the one frame they replace.
        val frames = maxOf(when { gain < 0.5 -> 4; gain < 1.25 -> 6; else -> 8 }, kotlin.math.ceil(t / frameT).toInt()).coerceAtMost(MAX_FRAMES)
        return Plan(frames, ExposureEngine.snapIso(frameIso.toInt()).coerceIn(isoR.lower, isoCap), (frameT * 1e9).toLong(), gain, pickSharpest = frameT > base * 1.01 && !steady)
    }
}
