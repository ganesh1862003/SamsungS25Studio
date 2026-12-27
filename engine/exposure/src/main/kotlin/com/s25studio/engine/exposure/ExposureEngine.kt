package com.s25studio.engine.exposure

import com.s25studio.core.model.LensInfo
import com.s25studio.core.model.LightSpot
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/** Constraints that shape an exposure solution. */
data class ExposureIntent(
    /** Longest shutter allowed by subject motion (s); null = no subject-motion limit. */
    val maxShutterForSubjectS: Double? = null,
    /** Highest ISO the user/preset tolerates. */
    val maxIso: Int = 3200,
    /** Prefer lowest ISO even at slower shutter (e.g. tripod). */
    val tripod: Boolean = false,
    /** Exposure compensation applied on top of the metered value. */
    val compensationEv: Double = 0.0,
    /** Handheld stability multiplier: 1.0 = classic 1/focal rule; OIS gives ~3 stops (8x). */
    val stabilizationFactor: Double = 1.0,
)

data class ExposureSolution(
    val iso: Int,
    val shutterNs: Long,
    val ev100: Double,
    /** Positive = solution is darker than metered target by this many EV (limits hit). */
    val underexposureEv: Double,
    val limitedBy: Set<Limit>,
) {
    enum class Limit { MAX_ISO, MIN_ISO, MAX_SHUTTER_HARDWARE, MIN_SHUTTER_HARDWARE, SUBJECT_MOTION, HANDHELD }
}

/**
 * Exposure Engine: photographic exposure maths (EV100, reciprocity, handheld limits,
 * astro rules) clamped to the capabilities reported by the camera.
 */
object ExposureEngine {
    const val NS_PER_S = 1_000_000_000.0
    /** Ordinary hand shake when holding a phone still (rad/s); walking and vehicles are far higher. */
    const val TYPICAL_HAND_SHAKE_RAD_S = 0.03
    /** Shake blur a handheld shutter may leave, in pixels across a 4000 px wide photo. */
    const val MAX_HANDHELD_BLUR_PX = 2.5

    /** EV at ISO 100 for aperture N and time t. EV100 = log2(N^2/t) - log2(ISO/100). */
    fun ev100(aperture: Double, shutterS: Double, iso: Int): Double =
        log2(aperture * aperture / shutterS) - log2(iso / 100.0)

    /** Scene EV100 implied by the auto-exposure result the camera reports. */
    fun sceneEv100FromReadout(aperture: Float, exposureNs: Long, iso: Int): Double =
        ev100(aperture.toDouble(), exposureNs / NS_PER_S, iso)

    /** Approximate illuminance (lux) from EV100, using the incident-meter constant C=250. */
    fun luxFromEv100(ev100: Double): Double = 2.5 * 2.0.pow(ev100)

    /** Classic handheld limit: 1/(equivalent focal length), extended by stabilisation. */
    fun handheldLimitS(lens: LensInfo, zoomRatio: Float, stabilizationFactor: Double): Double {
        val eq = max(lens.equivalentFocalLength35mm * zoomRatio, 10f).toDouble()
        // The classic rule, capped by the blur model for ordinary hand shake, which is stricter at long
        // focal lengths (at 10x the rule allowed 1/60 s, which smears ~3 px at 0.03 rad/s).
        val perSecond = shakeBlurPixels(TYPICAL_HAND_SHAKE_RAD_S, 1.0, lens, zoomRatio, 4000) / stabilizationFactor
        val byModel = if (perSecond > 0) MAX_HANDHELD_BLUR_PX / perSecond else Double.MAX_VALUE
        return min(stabilizationFactor / eq, byModel)
    }

    /**
     * "500 rule" for star trails, refined by pixel pitch (simplified NPF rule).
     * Returns maximum shutter in seconds before stars visibly trail.
     */
    fun astroMaxShutterS(lens: LensInfo, zoomRatio: Float = 1f): Double {
        val f = lens.primaryFocalLengthMm.toDouble() * zoomRatio
        val n = (lens.apertures.firstOrNull() ?: 1.8f).toDouble()
        val eq = lens.equivalentFocalLength35mm * zoomRatio
        val rule500 = if (eq > 0) 500.0 / eq else 20.0
        if (lens.pixelArray.width <= 0 || lens.sensorWidthMm <= 0f || f <= 0.0) return rule500
        val pitchUm = lens.sensorWidthMm * 1000.0 / lens.pixelArray.width
        // NPF rule (Frédéric Michaud): t = (35N + 30p) / f  with p in microns, f in mm.
        val npf = (35.0 * n + 30.0 * pitchUm) / f
        return min(rule500, npf).coerceAtLeast(0.5)
    }

    /**
     * Solve ISO and shutter for a target scene EV100 given lens limits and intent.
     * Aperture on phones is fixed, so only ISO and time trade against each other.
     */
    fun solve(
        sceneEv100: Double,
        lens: LensInfo,
        zoomRatio: Float,
        intent: ExposureIntent,
    ): ExposureSolution {
        val n = (lens.apertures.firstOrNull() ?: 1.8f).toDouble()
        val isoRange = lens.isoRange ?: com.s25studio.core.model.IntRangeS(50, 3200)
        val tRange = lens.exposureTimeRangeNs ?: com.s25studio.core.model.LongRange(100_000L, 250_000_000L)
        val tMinS = tRange.lower / NS_PER_S
        val tMaxS = tRange.upper / NS_PER_S
        val targetEv = sceneEv100 - intent.compensationEv
        // Exposure at ISO 100 needed: t100 = N^2 / 2^EV
        val t100 = n * n / 2.0.pow(targetEv)
        val limits = mutableSetOf<ExposureSolution.Limit>()

        var shutterCap = tMaxS
        if (!intent.tripod) {
            val hh = handheldLimitS(lens, zoomRatio, intent.stabilizationFactor)
            if (hh < shutterCap) { shutterCap = hh; limits += ExposureSolution.Limit.HANDHELD }
        }
        intent.maxShutterForSubjectS?.let {
            if (it < shutterCap) { shutterCap = it; limits.remove(ExposureSolution.Limit.HANDHELD); limits += ExposureSolution.Limit.SUBJECT_MOTION }
        }
        val isoMax = min(intent.maxIso, isoRange.upper).coerceAtLeast(isoRange.lower)
        var iso = isoRange.lower.toDouble()
        var t = t100 * 100.0 / iso
        if (t > shutterCap) {
            t = shutterCap
            iso = t100 * 100.0 / t
            if (iso > isoMax) { iso = isoMax.toDouble(); limits += ExposureSolution.Limit.MAX_ISO }
        } else {
            limits.clear()
        }
        if (t < tMinS) {
            t = tMinS; limits += ExposureSolution.Limit.MIN_SHUTTER_HARDWARE
            iso = (t100 * 100.0 / t).coerceAtLeast(isoRange.lower.toDouble())
            if (iso <= isoRange.lower) limits += ExposureSolution.Limit.MIN_ISO
        }
        t = t.coerceIn(tMinS, tMaxS)
        val isoSnapped = snapIso(iso.toInt().coerceIn(isoRange.lower, isoRange.upper)).coerceIn(isoRange.lower, isoRange.upper)
        val tSnapped = snapShutterS(t).coerceIn(tMinS, tMaxS)
        val achievedEv = ev100(n, tSnapped, isoSnapped)
        val under = achievedEv - targetEv
        return ExposureSolution(
            iso = isoSnapped,
            shutterNs = (tSnapped * NS_PER_S).toLong(),
            ev100 = achievedEv,
            underexposureEv = if (abs(under) < 0.17) 0.0 else under,
            limitedBy = limits,
        )
    }

    private val ISO_STOPS = listOf(25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000,
        1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 25600, 51200)

    /** Snap to the nearest 1/3-stop ISO value. */
    /**
     * Manual ISO and shutter that expose a scene of [sceneEv100] correctly, starting from the
     * current shutter. In the dark the shutter slows down to the handheld limit (default 1/30 s)
     * before ISO goes above 800; in bright light ISO drops first, then the shutter speeds up.
     */
    fun matchManual(sceneEv100: Double, lens: LensInfo, currentShutterNs: Long?, handheldLimitS: Double = 1.0 / 30): Pair<Int, Long>? {
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        val n = (lens.apertures.firstOrNull() ?: return null).toDouble()
        val k = n * n * 100.0 / 2.0.pow(sceneEv100) // = ISO * t for a correct exposure
        val maxT = min(handheldLimitS, tR.upper / 1e9)
        var t = (currentShutterNs ?: 8_000_000L) / 1e9
        if (k / t > 800.0 && t < maxT) t = min(maxT, k / 800.0)
        if (k / t < isoR.lower) t = k / isoR.lower
        t = t.coerceIn(tR.lower / 1e9, tR.upper / 1e9)
        val iso = isoR.clamp(snapIso(isoR.clamp((k / t).roundToIntSafe())))
        return iso to (snapShutterS(t) * 1e9).toLong().coerceIn(tR.lower, tR.upper)
    }

    /**
     * Exposure for the moon (or another small, sunlit-bright subject in a dark sky): the "Looney 11"
     * rule (f/11 at 1/ISO s) scaled to this lens' aperture, one stop brighter for haze and a phone's
     * smaller highlight headroom. Base ISO and a fast shutter, so hand shake doesn't matter.
     */
    fun moonExposure(lens: LensInfo): Pair<Int, Long>? {
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        val n = (lens.apertures.firstOrNull() ?: return null).toDouble()
        val iso = isoR.clamp(100)
        val t = 2.0 * (n / 11.0) * (n / 11.0) / iso
        return iso to (snapShutterS(t) * 1e9).toLong().coerceIn(tR.lower, tR.upper)
    }

    /**
     * One frame for the moon that gathers [light] ISO-seconds. A high moon needs base ISO and a very fast shutter;
     * a low one in haze up to 10 stops more, and then the ISO rises, because past 1/100 s the hand blurs it. Only when
     * the ISO runs out (an eclipse) the shutter goes to what a stabilised lens of [focalEq35] mm can hold, 1/50 s at most.
     */
    fun moonFrame(lens: LensInfo, light: Double, focalEq35: Double = 230.0): Pair<Int, Long>? {
        val isoR = lens.isoRange ?: return null
        val tR = lens.exposureTimeRangeNs ?: return null
        val base = isoR.clamp(100)
        val slowest = (light / 3200).coerceIn(MOON_MAX_SHUTTER_S, (4.0 / focalEq35).coerceIn(MOON_MAX_SHUTTER_S, 0.02))
        val t = (light / base).coerceIn(tR.lower / 1e9, minOf(slowest, tR.upper / 1e9))
        val iso = kotlin.math.round(light / t).toInt().coerceIn(base, maxOf(base, minOf(isoR.upper, 6400)))
        return iso to (t * 1e9).toLong()
    }

    /** One look for the moon: the light its frame gathers (ISO-seconds), and which spot in the view it is for (null: anywhere). */
    data class MoonLook(val light: Double, val spot: LightSpot?)

    /**
     * What to try, in order, to find the moon. A spot that isn't blown out in the live view ([liveLight] ISO-seconds)
     * says itself how much light it needs. For a blown-out one the frame for a high moon comes first, then longer
     * ones, for haze.
     */
    fun moonLooks(lens: LensInfo, spots: List<LightSpot>, liveLight: Double?): List<MoonLook> {
        val high = moonExposure(lens)?.let { it.first * it.second / 1e9 } ?: return emptyList()
        fun ladder(s: LightSpot?) = listOf(high, high * 16, high * 256).filter { it == high || liveLight == null || it < liveLight }.map { MoonLook(it, s) }
        if (spots.isEmpty()) return ladder(null)
        return spots.flatMap { s ->
            if (s.peak < 0.95f && liveLight != null) listOf(MoonLook(maxOf(high, liveLight * linear(0.65) / linear(s.peak.toDouble())), s)) else ladder(s)
        }
    }

    private fun linear(s: Double) = if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)

    /** Slowest shutter for a frame of the moon: at 10x (230 mm) with stabilisation this is about the limit by hand. */
    private const val MOON_MAX_SHUTTER_S = 0.01

    private fun Double.roundToIntSafe(): Int = if (this > Int.MAX_VALUE) Int.MAX_VALUE else kotlin.math.round(this).toInt()

    fun snapIso(iso: Int): Int = ISO_STOPS.minBy { abs(log2(it.toDouble()) - log2(iso.coerceAtLeast(1).toDouble())) }

    /** Standard third-stop shutter speeds in seconds. */
    val SHUTTER_STOPS_S: List<Double> = buildList {
        val fast = listOf(8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000, 800, 640, 500, 400, 320, 250, 200,
            160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4, 3)
        fast.forEach { add(1.0 / it) }
        addAll(listOf(0.4, 0.5, 0.6, 0.8, 1.0, 1.3, 1.6, 2.0, 2.5, 3.2, 4.0, 5.0, 6.0, 8.0, 10.0, 13.0, 15.0, 20.0, 25.0, 30.0))
    }

    fun snapShutterS(s: Double): Double = SHUTTER_STOPS_S.minBy { abs(log2(it) - log2(s)) }

    /** Shutter stops available on this lens (for the manual dial), clamped to hardware. */
    fun shutterStopsFor(lens: LensInfo): List<Long> {
        val r = lens.exposureTimeRangeNs ?: return emptyList()
        return SHUTTER_STOPS_S.map { (it * NS_PER_S).toLong() }.filter { it in r.lower..r.upper }
    }

    fun isoStopsFor(lens: LensInfo): List<Int> {
        val r = lens.isoRange ?: return emptyList()
        return ISO_STOPS.filter { it in r.lower..r.upper }
    }

    /** Exposure-compensation steps available on the lens, in EV. */
    fun evStopsFor(lens: LensInfo): List<Float> {
        val r = lens.exposureCompensationRange
        return (r.lower..r.upper).map { it * lens.exposureCompensationStep }
    }

    /** Convert an EV offset into the HAL's integer compensation index. */
    fun evToCompensationIndex(ev: Float, lens: LensInfo): Int =
        lens.exposureCompensationRange.clamp(round(ev / lens.exposureCompensationStep).toInt())

    /**
     * Expected camera-shake blur in pixels for a given shutter, angular velocity (rad/s)
     * and focal length in pixels.
     */
    fun shakeBlurPixels(angularVelocityRadS: Double, shutterS: Double, lens: LensInfo, zoomRatio: Float, imageWidthPx: Int): Double {
        if (lens.sensorWidthMm <= 0f) return 0.0
        val focalPx = lens.primaryFocalLengthMm * zoomRatio / lens.sensorWidthMm * imageWidthPx
        return angularVelocityRadS * shutterS * focalPx
    }

    /** Bracket exposures (ns) around a base exposure, keeping ISO fixed, clamped to hardware. */
    fun bracketShutters(baseNs: Long, evSteps: List<Float>, lens: LensInfo): List<Long> {
        val r = lens.exposureTimeRangeNs
        return evSteps.map { ev ->
            val t = (baseNs * 2.0.pow(ev.toDouble())).toLong()
            r?.clamp(t) ?: t
        }
    }

    /** [evSteps] (darkest first) without those the lens can't tell apart: past its fastest shutter they would all be the same frame. */
    fun distinctBracket(baseNs: Long, evSteps: List<Float>, lens: LensInfo): List<Float> {
        val t = bracketShutters(baseNs, evSteps, lens)
        return evSteps.filterIndexed { i, ev -> ev == 0f || t.indices.none { j -> j != i && (j > i || evSteps[j] == 0f) && abs(log2(t[j].toDouble() / t[i])) < 0.3 } }
    }
}
