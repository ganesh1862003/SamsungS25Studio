package com.s25studio.engine.exposure

import com.s25studio.core.model.LensInfo

/**
 * The frames of an HDR photo, all short enough to hold by hand. HDR mode used to take -2, 0 and +2 stops with the shutter alone:
 * at a street food stall at night (S25, 28 Dec, ISO 1140, 1/33 s) the bright frame took about 1/8 s, and the lit shops were
 * white in the darkest frame too.
 */
object HdrPlan {
    /**
     * [iso] and [shutterNs]: the normal exposure. [normalFrames] of it are merged first, against noise and in place of a slow bright
     * frame, then lifted by [gainEv]. [evs]: the exposures in stops from it, darkest first.
     */
    data class Plan(val iso: Int, val shutterNs: Long, val evs: List<Float>, val normalFrames: Int = 1, val gainEv: Double = 0.0) {
        val note: String get() = "normal exposure ISO $iso, 1/${(1e9 / shutterNs).toInt()} s" + if (normalFrames > 1) ", merged from $normalFrames frames" else ""
    }

    /** More of the darkest frame than this still white: worth one more, [DARKER] stops down. A few lamps are less. */
    const val STILL_WHITE = 0.003f
    const val DARKER = 2f
    /** Darker than this below the normal frame there is little but noise left. */
    const val DARKEST = -4f

    /** [night]: the low-light merge a normal photo would get here. [people]: the faster exposure for faces. [steady]: on a tripod. */
    fun plan(autoIso: Int, autoShutterNs: Long, lens: LensInfo, focalEq35: Double?, night: HandheldNight.Plan? = null,
             people: PeopleShutter.Plan? = null, steady: Boolean = false): Plan {
        if (night != null) return Plan(night.iso, night.shutterNs, listOf(-2f, 0f), minOf(night.frames, NIGHT_FRAMES), night.gainEv)
        val iso = people?.iso ?: autoIso; val t = people?.shutterNs ?: autoShutterNs
        // The bright frame opens up the shadows, but only when the hand can hold it.
        val credit = if (lens.opticalStabilization) 4.0 else 2.0
        val limit = if (steady) lens.exposureTimeRangeNs?.upper?.div(1e9) ?: 0.25 else minOf(1.0 / 50, focalEq35?.takeIf { it > 0 }?.let { credit / it } ?: 1.0)
        return Plan(iso, t, if (t / 1e9 * 4 <= limit * 1.01 && people == null) listOf(-2f, 0f, 2f) else listOf(-2f, 0f))
    }
    private const val NIGHT_FRAMES = 4

    /** The extra, darker exposure to take when [white] of the darkest frame of [evs] is still washed out, or null. */
    fun darker(evs: List<Float>, white: Float, baseShutterNs: Long, lens: LensInfo): Float? {
        val ev = (evs.minOrNull() ?: return null) - DARKER
        return ev.takeIf { white > STILL_WHITE && it >= DARKEST && it in ExposureEngine.distinctBracket(baseShutterNs, listOf(it) + evs, lens) }
    }
}
