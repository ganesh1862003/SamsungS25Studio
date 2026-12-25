package com.s25studio.engine.exposure

import com.s25studio.core.model.LensInfo
import kotlin.math.max
import kotlin.math.min

/**
 * People in decent light, but auto exposure has gone slow with ISO to spare (S25 front camera in a
 * bright food court: ISO 47 at 1/33 s, with the card warning of shake). A portrait photographer
 * would raise ISO for a faster shutter: 1/125 s freezes hand shake and small movements, and ISO 180
 * in good light costs almost nothing. Same exposure, sharper faces.
 *
 * Dim scenes are left to [HandheldNight] (several short frames merged), which handles them better.
 */
object PeopleShutter {
    data class Plan(val iso: Int, val shutterNs: Long, val forScreen: Boolean = false) {
        val note: String get() = if (forScreen) "screen: 1/${(1e9 / shutterNs).toInt()} s at ISO $iso, one frame, so the moving picture doesn't smear"
            else "faces: 1/${(1e9 / shutterNs).toInt()} s at ISO $iso to keep them sharp"
    }

    /** A projected or displayed picture: about one projector flash cycle (24 fps shown at 48 Hz). */
    const val SCREEN_S = 1.0 / 50
    /** A screen is the bright part of a dark room, so ISO may go higher than for faces. */
    const val SCREEN_MAX_ISO = 1600

    /**
     * A cinema screen, TV or monitor in a dark room (S25 in a cinema: AE chose 1/33 s and the card offered
     * Night mode, whose merge would smear the moving picture). Take one frame at about 1/50 s: fast enough
     * for the picture and hand shake, and no faster, so a projector's or screen's flicker doesn't band.
     */
    fun screen(autoIso: Int?, autoExposureNs: Long?, lens: LensInfo): Plan? {
        if (!lens.supportsManualSensor) return null
        val iso = autoIso ?: return null
        val t = (autoExposureNs ?: return null) / 1e9
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        if (t <= SCREEN_S * 1.1) return null
        val light = iso * t
        val cap = min(SCREEN_MAX_ISO, isoR.upper)
        val newIso = min(light / SCREEN_S, cap.toDouble())
        // Not enough ISO for 1/50 s: keep the brightness and accept the slower shutter, up to 1/30 s.
        val newT = (light / newIso).coerceAtMost(1.0 / 30).coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val snapped = ExposureEngine.snapIso(max(isoR.lower.toDouble(), newIso).toInt()).coerceIn(isoR.lower, cap)
        return Plan(snapped, (newT * 1e9).toLong(), forScreen = true)
    }

    /** Fast enough for a hand-held portrait. */
    /** 1/100 s: a whole 50 Hz flicker cycle (as the stock camera uses), and it freezes hand shake and small movements. */
    const val TARGET_S = 1.0 / 100
    /** Slower than this is worth speeding up when people are in the frame. */
    const val SLOW_S = 1.0 / 70
    /** Highest ISO this trade may use; past it, noise costs more than the blur it saves. */
    const val MAX_ISO = 800

    fun plan(autoIso: Int?, autoExposureNs: Long?, lens: LensInfo, people: Boolean, focalEq35: Double? = null): Plan? {
        if (!people || !lens.supportsManualSensor) return null
        val iso = autoIso ?: return null
        val t = (autoExposureNs ?: return null) / 1e9
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        if (t <= SLOW_S) return null
        val light = iso * t
        // Long lenses magnify shake: at least 1/(2 x focal length).
        val target = min(TARGET_S, focalEq35?.takeIf { it > 0 }?.let { 0.5 / it } ?: TARGET_S)
        val cap = min(MAX_ISO, isoR.upper)
        var newT = target
        var newIso = light / newT
        if (newIso > cap) { newIso = cap.toDouble(); newT = light / cap }
        if (newT > SLOW_S * 0.95) return null // not enough light to gain anything; HandheldNight's job
        newT = newT.coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val snapped = ExposureEngine.snapIso(max(isoR.lower.toDouble(), newIso).toInt()).coerceIn(isoR.lower, cap)
        return Plan(snapped, (newT * 1e9).toLong())
    }
}
