package com.s25studio.engine.director

import com.s25studio.core.model.SceneModelVote
import com.s25studio.core.model.SubjectType

/** What goes into the app's own scene model and how its answers become one steady vote. */
object SceneModelInput {
    /** The model sees the whole frame squeezed into a square of this size. */
    const val SIZE = 224

    /**
     * Shrinks an upright ARGB frame to [SIZE] x [SIZE] planar RGB (0..1). Every source pixel counts, so sensor
     * noise averages out instead of turning into speckle, which is also how the training photos were shrunk.
     */
    fun planarRgb(argb: IntArray, w: Int, h: Int, size: Int = SIZE): FloatArray {
        require(w > 0 && h > 0 && argb.size >= w * h) { "frame $w x $h does not match ${argb.size} pixels" }
        val plane = size * size
        val out = FloatArray(3 * plane)
        for (oy in 0 until size) {
            val y0 = oy * h / size; val y1 = maxOf(y0 + 1, (oy + 1) * h / size)
            for (ox in 0 until size) {
                val x0 = ox * w / size; val x1 = maxOf(x0 + 1, (ox + 1) * w / size)
                var r = 0; var g = 0; var b = 0
                for (y in y0 until y1) for (x in x0 until x1) { val p = argb[y * w + x]; r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
                val k = 1f / (255f * (y1 - y0) * (x1 - x0)); val i = oy * size + ox
                out[i] = r * k; out[plane + i] = g * k; out[2 * plane + i] = b * k
            }
        }
        return out
    }
}

/**
 * Averages the scene model's answers over the last frames, so that one odd frame can't rename the scene.
 * Recent frames count most; after a pause the average starts again.
 */
class SceneVoteAverager(private val keep: Float = 0.6f, private val maxGapMs: Long = 1500) {
    private var mean: FloatArray? = null
    private var lastMs = 0L

    /** [shares]: one probability per entry of [scenes], as the model returned them. */
    @Synchronized
    fun add(shares: FloatArray, nowMs: Long): SceneModelVote? {
        if (shares.size != scenes.size || shares.any { !it.isFinite() }) return null
        val old = mean?.takeIf { nowMs - lastMs <= maxGapMs }
        val m = if (old == null) shares.copyOf() else FloatArray(shares.size) { old[it] * keep + shares[it] * (1f - keep) }
        mean = m; lastMs = nowMs
        return SceneModelVote(scenes.indices.associate { scenes[it] to m[it] }, nowMs)
    }

    companion object {
        /** The order of the model's outputs (tools/scene-model/train.py). */
        val scenes: List<SubjectType> = ("BIRD PET ANIMAL FOOD DRINK PERSON GROUP EVENT SPORT VEHICLE BUILDING INTERIOR CITYSCAPE STREET LANDSCAPE WATER " +
            "SNOW SKY NIGHT_SKY FIREWORKS PLANT PRODUCT TEXT_DOCUMENT SCREEN GENERAL").split(' ').map { SubjectType.valueOf(it) }
    }
}
