package com.s25studio.engine.exposure

import com.s25studio.core.model.IntRangeS
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max

/**
 * Plan for a long exposure the sensor cannot do natively (the Galaxy S25 tops out at 1/4 s on
 * the main lens and 1/7 s through the logical camera). The motion blur of a [requestedNs]
 * exposure is approximated by averaging [frames] frames, each exposed as long as the sensor
 * allows, with ISO lowered so each frame keeps the metered brightness.
 *
 * Honest limits: frames are captured one after another, so there are short gaps between them
 * (moving lights can look dotted).
 *
 * In bright light (a waterfall in daylight) the longest shutter would blow every frame out even at
 * base ISO; pros use an ND filter there. Instead, each frame gets a shorter, correct exposure and
 * the frames are still spread over the time it takes to capture them, so moving water still
 * averages into a silky blur. [overexposureEv] stays above 0 only if even the sensor's shortest
 * shutter is too long.
 */
data class LongExposurePlan(
    val frames: Int,
    val perFrameNs: Long,
    val iso: Int?,
    /** Total sensor time covered by the frames (excluding gaps between them). */
    val coveredNs: Long,
    /** Stops by which each frame is brighter than metered because ISO hit its floor; 0 if fine. */
    val overexposureEv: Float,
    val native: Boolean,
)

object LongExposurePlanner {
    const val MAX_FRAMES = 32
    const val MIN_FRAMES = 4

    fun plan(requestedNs: Long, maxSensorNs: Long, aeIso: Int?, aeShutterNs: Long?, isoRange: IntRangeS?, minSensorNs: Long = 1L): LongExposurePlan {
        require(requestedNs > 0 && maxSensorNs > 0)
        if (requestedNs <= maxSensorNs) {
            return LongExposurePlan(1, requestedNs, aeIso?.let { iso -> scaledIso(iso, aeShutterNs, requestedNs, isoRange).first }, requestedNs,
                aeIso?.let { scaledIso(it, aeShutterNs, requestedNs, isoRange).second } ?: 0f, native = true)
        }
        val frames = ceil(requestedNs.toDouble() / maxSensorNs).toInt().coerceIn(MIN_FRAMES, MAX_FRAMES)
        val (iso, over) = if (aeIso != null && aeShutterNs != null) scaledIso(aeIso, aeShutterNs, maxSensorNs, isoRange) else null to 0f
        if (iso != null && over > 0f) {
            // Too bright at base ISO: shorten each frame to a correct exposure instead of clipping it.
            val per = maxOf(minSensorNs, (maxSensorNs / Math.pow(2.0, over.toDouble())).toLong())
            val left = (ln(maxSensorNs.toDouble() / Math.pow(2.0, over.toDouble()) / per) / ln(2.0)).toFloat().coerceAtLeast(0f)
            return LongExposurePlan(frames, per, iso, frames * per, left, native = false)
        }
        return LongExposurePlan(frames, maxSensorNs, iso, frames * maxSensorNs, over, native = false)
    }

    /** ISO that keeps AE's exposure (iso × time) at the new shutter time, clamped to the sensor's range. */
    private fun scaledIso(aeIso: Int, aeShutterNs: Long?, shutterNs: Long, range: IntRangeS?): Pair<Int, Float> {
        if (aeShutterNs == null) return aeIso to 0f
        val ideal = aeIso.toDouble() * aeShutterNs / shutterNs
        val lo = range?.lower ?: 1; val hi = range?.upper ?: Int.MAX_VALUE
        val iso = ideal.coerceIn(lo.toDouble(), hi.toDouble())
        val over = if (ideal < lo) (ln(lo / ideal) / ln(2.0)).toFloat() else 0f
        return max(1, Math.round(iso).toInt()) to over
    }
}
