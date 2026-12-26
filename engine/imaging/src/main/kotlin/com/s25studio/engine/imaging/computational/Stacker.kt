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
 *  - [Mode.TRAILS]: fireworks and traffic trails. A real long exposure adds light up, so a burst
 *    or a headlight that crosses a point draws a bright line. Averaging clipped frames would keep
 *    only 1/N of it (faint trails), so the scene is averaged (low noise) and moving lights take
 *    their brightest value.
 */
class Stacker(
    private val mode: Mode,
    private val align: Boolean = true,
    private val noiseSigma: Float = 0.02f,
    /** Frames beyond this are ignored. Up to 32 fit the 16-bit accumulators. */
    val maxFrames: Int = 16,
) {
    enum class Mode { DENOISE, LONG_EXPOSURE, LIGHTEN, TRAILS }

    private var ref: ArgbImage? = null
    private var sumR: CharArray? = null
    private var sumG: CharArray? = null
    private var sumB: CharArray? = null
    private var wsum: CharArray? = null
    private var maxImg: IntArray? = null
    var frames = 0; private set
    /** Frames left out because they could not be lined up with the first one (a big jolt). */
    var rejected = 0; private set
    val offsets = mutableListOf<Alignment.Offset>()

    init { require(maxFrames in 1..MAX_SUPPORTED_FRAMES) }

    /** Per-frame weight scale chosen so 255 * scale * maxFrames fits a 16-bit accumulator. */
    private val wScale = (65535 / (255 * maxFrames)).coerceIn(1, 16)

    fun add(frame: ArgbImage) {
        val r = ref
        if (r == null) {
            ref = frame
            val n = frame.width * frame.height
            if (mode == Mode.LIGHTEN || mode == Mode.TRAILS) maxImg = frame.pixels.copyOf()
            if (mode != Mode.LIGHTEN) { sumR = CharArray(n); sumG = CharArray(n); sumB = CharArray(n); wsum = CharArray(n) }
            accumulate(frame, frame, isRef = true, o = Alignment.Offset(0, 0))
            offsets += Alignment.Offset(0, 0)
            frames = 1
            return
        }
        require(frame.width == r.width && frame.height == r.height) { "Frame size mismatch" }
        if (frames >= maxFrames) return
        val o = if (align) Alignment.estimate(r, frame) else Alignment.Offset(0, 0)
        // A frame that is far off, or still doesn't match after alignment, would only add smears.
        if (align && mode != Mode.LIGHTEN && (abs(o.dx) > r.width * MAX_SHIFT || abs(o.dy) > r.height * MAX_SHIFT || mismatch(r, frame, o) > MAX_MISMATCH)) {
            rejected++; frames++; return
        }
        offsets += o
        accumulate(frame, r, isRef = false, o = o)
        frames++
    }

    /** Mean brightness difference to the reference on a coarse grid, after shifting by [o]. */
    private fun mismatch(r: ArgbImage, f: ArgbImage, o: Alignment.Offset): Float {
        val w = r.width; val h = r.height; val step = maxOf(1, maxOf(w, h) / 160)
        var s = 0f; var n = 0
        var y = 0
        while (y < h) {
            val sy = y + o.dy
            if (sy in 0 until h) {
                var x = 0
                while (x < w) {
                    val sx = x + o.dx
                    if (sx in 0 until w) { s += abs(Px.luma(r.pixels[y * w + x]) - Px.luma(f.pixels[sy * w + sx])); n++ }
                    x += step
                }
            }
            y += step
        }
        return if (n == 0) 1f else s / n
    }

    /**
     * Adds frame [f], shifted by [o] onto the reference. Pixels the shifted frame doesn't cover are
     * left out (the reference fills them), instead of repeating the frame's edge, which drew
     * coloured streaks along the borders.
     */
    private fun accumulate(f: ArgbImage, r: ArgbImage, isRef: Boolean, o: Alignment.Offset) {
        val fw = f.width; val h = f.height
        if (mode == Mode.LIGHTEN || (mode == Mode.TRAILS && !isRef)) {
            val m = maxImg!!
            for (y in 0 until h) { val sy = y + o.dy; if (sy !in 0 until h) continue
                for (x in 0 until fw) { val sx = x + o.dx; if (sx !in 0 until fw) continue
                    val i = y * fw + x; val a = m[i]; val b = f.pixels[sy * fw + sx]
                    m[i] = Px.pack(255, maxOf(Px.r(a), Px.r(b)), maxOf(Px.g(a), Px.g(b)), maxOf(Px.b(a), Px.b(b)))
                } }
            if (mode == Mode.LIGHTEN) return
        }
        val sr = sumR!!; val sg = sumG!!; val sb = sumB!!; val ws = wsum!!
        // Each frame's colour and brightness matched to the reference first: a frame whose white balance
        // or exposure drifted made the strip only the reference covers (where the hand moved the frames
        // off) a different colour, a straight seam 100 px in from the edge (S25, preview.41).
        val gain = if (isRef || mode == Mode.TRAILS) floatArrayOf(1f, 1f, 1f) else channelGains(r, f, o)
        val gR = gain[0]; val gG = gain[1]; val gB = gain[2]
        val feather = maxOf(8, fw / FEATHER_DIV)
        // Tight enough that a bright object in a different place (the moon in a shaken frame) is
        // rejected, loose enough that sensor noise still averages out.
        val sigma = (0.03f + 2f * noiseSigma)
        val inv2s2 = 1f / (2f * sigma * sigma)
        for (y in 0 until h) {
          val sy = y + o.dy
          if (sy !in 0 until h) continue
          for (x in 0 until fw) {
            val sx = x + o.dx
            if (sx !in 0 until fw) continue
            val i = y * fw + x
            val p0 = f.pixels[sy * fw + sx]
            val p = if (gR == 1f && gG == 1f && gB == 1f) p0 else
                Px.pack(255, (Px.r(p0) * gR + 0.5f).toInt().coerceIn(0, 255), (Px.g(p0) * gG + 0.5f).toInt().coerceIn(0, 255), (Px.b(p0) * gB + 0.5f).toInt().coerceIn(0, 255))
            var w = if (isRef || mode == Mode.LONG_EXPOSURE || mode == Mode.TRAILS) wScale else {
                val d = abs(Px.luma(p) - Px.luma(r.pixels[i]))
                (wScale * exp(-d * d * inv2s2)).toInt()
            }
            // Fade a shifted frame in over [feather] pixels from the side it doesn't cover, so the
            // reference-only strip blends in instead of ending at a hard line.
            if (!isRef && w > 0 && (o.dx != 0 || o.dy != 0)) {
                val ex = when { o.dx > 0 -> fw - 1 - sx; o.dx < 0 -> sx; else -> Int.MAX_VALUE }
                val ey = when { o.dy > 0 -> h - 1 - sy; o.dy < 0 -> sy; else -> Int.MAX_VALUE }
                val e = minOf(ex, ey)
                if (e < feather) w = w * (e + 1) / (feather + 1)
            }
            if (w == 0) continue
            sr[i] = (sr[i].code + Px.r(p) * w).toChar()
            sg[i] = (sg[i].code + Px.g(p) * w).toChar()
            sb[i] = (sb[i].code + Px.b(p) * w).toChar()
            ws[i] = (ws[i].code + w).toChar()
          }
        }
    }

    /** Per-channel gains that bring frame [f] (shifted by [o]) to the reference's colour, from a coarse grid of mid-tones. */
    private fun channelGains(r: ArgbImage, f: ArgbImage, o: Alignment.Offset): FloatArray {
        val w = r.width; val h = r.height; val step = maxOf(1, maxOf(w, h) / 200)
        var rr = 0.0; var rg = 0.0; var rb = 0.0; var fr = 0.0; var fg = 0.0; var fb = 0.0
        var y = 0
        while (y < h) {
            val sy = y + o.dy
            if (sy in 0 until h) {
                var x = 0
                while (x < w) {
                    val sx = x + o.dx
                    if (sx in 0 until w) {
                        val a = r.pixels[y * w + x]; val b = f.pixels[sy * w + sx]
                        val la = Px.luma(a)
                        if (la in 0.03f..0.95f && Px.luma(b) < 0.97f) {
                            rr += Px.r(a); rg += Px.g(a); rb += Px.b(a); fr += Px.r(b); fg += Px.g(b); fb += Px.b(b)
                        }
                    }
                    x += step
                }
            }
            y += step
        }
        fun g(ref: Double, fr0: Double) = if (fr0 < 1.0) 1f else (ref / fr0).toFloat().coerceIn(1f - MAX_GAIN_STEP, 1f + MAX_GAIN_STEP)
        return floatArrayOf(g(rr, fr), g(rg, fg), g(rb, fb))
    }

    fun result(): ArgbImage {
        val r = ref ?: error("No frames added")
        if (mode == Mode.LIGHTEN) return ArgbImage(r.width, r.height, maxImg!!.copyOf())
        val sr = sumR!!; val sg = sumG!!; val sb = sumB!!; val ws = wsum!!
        val out = ArgbImage(r.width, r.height)
        val m = if (mode == Mode.TRAILS) maxImg else null
        for (i in out.pixels.indices) {
            val w = ws[i].code.coerceAtLeast(1)
            var cr = (sr[i].code + w / 2) / w; var cg = (sg[i].code + w / 2) / w; var cb = (sb[i].code + w / 2) / w
            if (m != null) {
                // Only where a bright light passed (its maximum is bright and well above the average);
                // static parts and noise keep the clean average.
                val mx = m[i]
                val lm = (0.299f * Px.r(mx) + 0.587f * Px.g(mx) + 0.114f * Px.b(mx)) / 255f
                val la = (0.299f * cr + 0.587f * cg + 0.114f * cb) / 255f
                val t = smooth(0.35f, 0.75f, lm) * smooth(0.06f, 0.2f, lm - la)
                if (t > 0f) {
                    cr = (cr + (Px.r(mx) - cr) * t).toInt(); cg = (cg + (Px.g(mx) - cg) * t).toInt(); cb = (cb + (Px.b(mx) - cb) * t).toInt()
                }
            }
            out.pixels[i] = Px.pack(255, cr, cg, cb)
        }
        return out
    }

    /** Expected noise reduction factor for the frames stacked so far. */
    val expectedNoiseReduction: Float get() = sqrt((frames - rejected).coerceAtLeast(1).toFloat())

    companion object {
        const val MAX_SUPPORTED_FRAMES = 32
        /** Most a frame's colour channel is corrected towards the reference (a drift, not a different scene). */
        const val MAX_GAIN_STEP = 0.15f
        /** A shifted frame fades in over width / this many pixels from its uncovered side (about 50 px at 4080). */
        const val FEATHER_DIV = 80
        private fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
        /** Largest shift accepted, as a fraction of the frame size. */
        const val MAX_SHIFT = 0.06f
        /** Mean brightness difference above which an aligned frame is treated as not matching. */
        const val MAX_MISMATCH = 0.12f
    }
}
