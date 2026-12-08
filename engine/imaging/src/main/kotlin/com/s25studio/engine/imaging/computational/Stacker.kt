package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Px
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Incremental multi-frame stacker used by Night, Astro and Long Exposure modes.
 * Frames are added one at a time (aligned to the first/reference frame), so only the reference
 * frame and compact 16-bit accumulators stay in memory.
 *
 *  - [Mode.DENOISE]: weighted mean with per-pixel ghost rejection (moving subjects keep the
 *    reference frame's content). Averaging N frames reduces noise by ~sqrt(N).
 *  - [Mode.LONG_EXPOSURE]: plain mean, no alignment rejection, so motion turns into blur like a
 *    long shutter (water, traffic, clouds).
 *  - [Mode.LIGHTEN]: per-pixel maximum (star trails, light painting).
 */
class Stacker(
    private val mode: Mode,
    private val align: Boolean = true,
    private val noiseSigma: Float = 0.02f,
    /** Frames beyond this are ignored. Up to 32 fit the 16-bit accumulators. */
    val maxFrames: Int = 16,
) {
    enum class Mode { DENOISE, LONG_EXPOSURE, LIGHTEN }

    private var ref: ArgbImage? = null
    private var sumR: CharArray? = null
    private var sumG: CharArray? = null
    private var sumB: CharArray? = null
    private var wsum: CharArray? = null
    private var maxImg: IntArray? = null
    var frames = 0; private set
    val offsets = mutableListOf<Alignment.Offset>()

    init { require(maxFrames in 1..MAX_SUPPORTED_FRAMES) }

    /** Per-frame weight scale chosen so 255 * scale * maxFrames fits a 16-bit accumulator. */
    private val wScale = (65535 / (255 * maxFrames)).coerceIn(1, 16)

    fun add(frame: ArgbImage) {
        val r = ref
        if (r == null) {
            ref = frame
            val n = frame.width * frame.height
            if (mode == Mode.LIGHTEN) maxImg = frame.pixels.copyOf()
            else { sumR = CharArray(n); sumG = CharArray(n); sumB = CharArray(n); wsum = CharArray(n) }
            accumulate(frame, frame, isRef = true)
            offsets += Alignment.Offset(0, 0)
            frames = 1
            return
        }
        require(frame.width == r.width && frame.height == r.height) { "Frame size mismatch" }
        if (frames >= maxFrames) return
        val aligned = if (align) {
            val o = Alignment.estimate(r, frame)
            offsets += o
            Alignment.shift(frame, o)
        } else { offsets += Alignment.Offset(0, 0); frame }
        accumulate(aligned, r, isRef = false)
        frames++
    }

    private fun accumulate(f: ArgbImage, r: ArgbImage, isRef: Boolean) {
        val n = f.width * f.height
        if (mode == Mode.LIGHTEN) {
            val m = maxImg!!
            for (i in 0 until n) {
                val a = m[i]; val b = f.pixels[i]
                m[i] = Px.pack(255, maxOf(Px.r(a), Px.r(b)), maxOf(Px.g(a), Px.g(b)), maxOf(Px.b(a), Px.b(b)))
            }
            return
        }
        val sr = sumR!!; val sg = sumG!!; val sb = sumB!!; val ws = wsum!!
        val sigma = (0.05f + 3f * noiseSigma)
        val inv2s2 = 1f / (2f * sigma * sigma)
        for (i in 0 until n) {
            val p = f.pixels[i]
            val w = if (isRef || mode == Mode.LONG_EXPOSURE) wScale else {
                val d = abs(Px.luma(p) - Px.luma(r.pixels[i]))
                (wScale * exp(-d * d * inv2s2)).toInt()
            }
            if (w == 0) continue
            sr[i] = (sr[i].code + Px.r(p) * w).toChar()
            sg[i] = (sg[i].code + Px.g(p) * w).toChar()
            sb[i] = (sb[i].code + Px.b(p) * w).toChar()
            ws[i] = (ws[i].code + w).toChar()
        }
    }

    fun result(): ArgbImage {
        val r = ref ?: error("No frames added")
        if (mode == Mode.LIGHTEN) return ArgbImage(r.width, r.height, maxImg!!.copyOf())
        val sr = sumR!!; val sg = sumG!!; val sb = sumB!!; val ws = wsum!!
        val out = ArgbImage(r.width, r.height)
        for (i in out.pixels.indices) {
            val w = ws[i].code.coerceAtLeast(1)
            out.pixels[i] = Px.pack(255, (sr[i].code + w / 2) / w, (sg[i].code + w / 2) / w, (sb[i].code + w / 2) / w)
        }
        return out
    }

    /** Expected noise reduction factor for the frames stacked so far. */
    val expectedNoiseReduction: Float get() = sqrt(frames.toFloat())

    companion object { const val MAX_SUPPORTED_FRAMES = 32 }
}
