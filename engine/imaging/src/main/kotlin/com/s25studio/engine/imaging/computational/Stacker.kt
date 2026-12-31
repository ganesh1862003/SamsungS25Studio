package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.Parallel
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
    /** For every merged frame after the first: the share (0..1) of the lit scene that no longer matched the first one. */
    val changed = mutableListOf<Float>()

    /**
     * The lit part of the scene is a different picture in every frame so far (a film on a TV). More frames
     * can't take any noise out of it, and a frame taken now shows something else than the first one did.
     */
    val sceneKeepsChanging: Boolean get() = changed.isNotEmpty() && changed.size + rejected >= 2 && changed.all { it > MOSTLY_CHANGED }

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
        val same = if (isRef || mode != Mode.DENOISE) null else sameness(r, f, o, gain)
        val feather = maxOf(8, fw / FEATHER_DIV)
        // Tight enough that a bright object in a different place (the moon in a shaken frame) is
        // rejected, loose enough that sensor noise still averages out.
        val sigma = (0.03f + 2f * noiseSigma)
        val inv2s2 = 1f / (2f * sigma * sigma)
        Parallel.forRanges(h, minChunk = 32) { from, to -> for (y in from until to) {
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
            if (same != null && w > 0) w = (w * same.at(x, y) + 0.5f).toInt()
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
        } }
    }

    /** Mean colour of the reference in blocks of [side] pixels, kept because every frame is compared with it. */
    private var refBlocks: Blocks? = null

    private class Blocks(val side: Int, val cols: Int, val rows: Int) {
        val mean = FloatArray(cols * rows * 3)
        val valid = BooleanArray(cols * rows)
    }

    /** Weights (0..1) at block centres, read smoothly in between so that no block edge can show. */
    private class BlockWeights(val side: Int, val cols: Int, val rows: Int) {
        val w = FloatArray(cols * rows)
        fun at(x: Int, y: Int): Float {
            val fx = ((x + 0.5f) / side - 0.5f).coerceIn(0f, cols - 1f); val fy = ((y + 0.5f) / side - 0.5f).coerceIn(0f, rows - 1f)
            val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = minOf(x0 + 1, cols - 1); val y1 = minOf(y0 + 1, rows - 1)
            val tx = fx - x0; val ty = fy - y0
            val a = w[y0 * cols + x0] * (1 - tx) + w[y0 * cols + x1] * tx
            val b = w[y1 * cols + x0] * (1 - tx) + w[y1 * cols + x1] * tx
            return a * (1 - ty) + b * ty
        }
    }

    private fun blockMeans(img: ArgbImage, o: Alignment.Offset, gain: FloatArray?): Blocks {
        val w = img.width; val h = img.height
        val side = maxOf(4, minOf(w, h) / BLOCK_DIV)
        val b = Blocks(side, (w + side - 1) / side, (h + side - 1) / side)
        Parallel.forRanges(b.rows, minChunk = 4) { from, to ->
            for (by in from until to) for (bx in 0 until b.cols) {
                var sr = 0; var sg = 0; var sb = 0; var n = 0
                for (y in by * side until minOf(h, (by + 1) * side)) {
                    val sy = y + o.dy; if (sy !in 0 until h) continue
                    for (x in bx * side until minOf(w, (bx + 1) * side)) {
                        val sx = x + o.dx; if (sx !in 0 until w) continue
                        val p = img.pixels[sy * w + sx]; sr += Px.r(p); sg += Px.g(p); sb += Px.b(p); n++
                    }
                }
                val i = by * b.cols + bx
                // A block the shifted frame covers only in part can't be compared; the pixel test and the feather handle it.
                b.valid[i] = n == (minOf(h, (by + 1) * side) - by * side) * (minOf(w, (bx + 1) * side) - bx * side)
                if (n > 0) {
                    b.mean[i * 3] = sr * Px.INV255 / n * (gain?.get(0) ?: 1f)
                    b.mean[i * 3 + 1] = sg * Px.INV255 / n * (gain?.get(1) ?: 1f)
                    b.mean[i * 3 + 2] = sb * Px.INV255 / n * (gain?.get(2) ?: 1f)
                }
            }
        }
        return b
    }

    /**
     * How far frame [f] still shows the reference's picture, block by block. Single pixels are noisy, so
     * their test has to allow differences that are large in the dark, and a dark coat, a dim door or the
     * room behind a TV came through from other frames as faint outlines (S25, preview.48). The mean of a
     * block has hardly any noise, so it can be judged strictly, and in colour. Next to an edge a small rest
     * of hand movement or rotation is allowed: about one pixel of the step between neighbouring blocks.
     */
    private fun sameness(r: ArgbImage, f: ArgbImage, o: Alignment.Offset, gain: FloatArray): BlockWeights {
        val a = refBlocks ?: blockMeans(r, Alignment.Offset(0, 0), null).also { refBlocks = it }
        val b = blockMeans(f, o, gain)
        val cols = a.cols; val rows = a.rows
        val diff = FloatArray(cols * rows); val lit = BooleanArray(cols * rows)
        val litDiffs = ArrayList<Float>()
        for (i in diff.indices) {
            if (!b.valid[i]) continue
            var d = 0f; var top = 0f
            for (k in 0..2) { d = maxOf(d, abs(a.mean[i * 3 + k] - b.mean[i * 3 + k])); top = maxOf(top, a.mean[i * 3 + k]) }
            val x = i % cols; val y = i / cols
            var step = 0f
            for (k in 0..2) {
                val c = a.mean[i * 3 + k]
                if (x > 0) step = maxOf(step, abs(c - a.mean[(i - 1) * 3 + k])); if (x < cols - 1) step = maxOf(step, abs(c - a.mean[(i + 1) * 3 + k]))
                if (y > 0) step = maxOf(step, abs(c - a.mean[(i - cols) * 3 + k])); if (y < rows - 1) step = maxOf(step, abs(c - a.mean[(i + cols) * 3 + k]))
            }
            diff[i] = (d - minOf(step / a.side, MAX_EDGE_ALLOWANCE)).coerceAtLeast(0f)
            lit[i] = top > LIT
            if (lit[i]) litDiffs += diff[i]
        }
        // What the still part of the scene differs by is this photo's own noise (blotches at high ISO).
        litDiffs.sort()
        val own = if (litDiffs.isEmpty()) 0f else litDiffs[litDiffs.size / 4]
        // More than that is no noise but another picture, which must not earn a looser limit.
        val sigma = if (own * 2.5f > MAX_BLOCK_SIGMA) MIN_BLOCK_SIGMA else maxOf(own * 2.5f, MIN_BLOCK_SIGMA)
        val out = BlockWeights(a.side, cols, rows)
        var off = 0
        for (i in diff.indices) {
            val q = diff[i] / sigma
            out.w[i] = if (!b.valid[i]) 1f else exp(-0.5f * q * q)
            if (lit[i] && out.w[i] < 0.5f) off++
        }
        if (litDiffs.isNotEmpty()) changed += off.toFloat() / litDiffs.size
        return out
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

    /**
     * The merged photo, brightened by [gainEv] stops (see [Gain]). The average of several frames is finer than 8 bits;
     * brightening it before it is rounded keeps smooth dark walls from showing steps.
     */
    fun result(gainEv: Double = 0.0): ArgbImage {
        val r = ref ?: error("No frames added")
        if (mode == Mode.LIGHTEN) return ArgbImage(r.width, r.height, maxImg!!.copyOf()).also { Gain.apply(it, gainEv) }
        val sr = sumR!!; val sg = sumG!!; val sb = sumB!!; val ws = wsum!!
        val out = ArgbImage(r.width, r.height)
        val m = if (mode == Mode.TRAILS) maxImg else null
        if (m == null) {
            val plain = gainEv < 0.05
            val lut = if (plain) IntArray(0) else Gain.lut(gainEv, FINE)
            Parallel.forRanges(out.pixels.size, minChunk = 65_536) { from, to -> for (i in from until to) {
                val w = ws[i].code.coerceAtLeast(1)
                out.pixels[i] = if (plain) Px.pack(255, (sr[i].code + w / 2) / w, (sg[i].code + w / 2) / w, (sb[i].code + w / 2) / w)
                    else Px.pack(255, lut[(sr[i].code * FINE + w / 2) / w], lut[(sg[i].code * FINE + w / 2) / w], lut[(sb[i].code * FINE + w / 2) / w])
            } }
            return out
        }
        Parallel.forRanges(out.pixels.size, minChunk = 65_536) { from, to -> for (i in from until to) {
            val w = ws[i].code.coerceAtLeast(1)
            var cr = (sr[i].code + w / 2) / w; var cg = (sg[i].code + w / 2) / w; var cb = (sb[i].code + w / 2) / w
            run {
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
        } }
        Gain.apply(out, gainEv)
        return out
    }

    /** Expected noise reduction factor for the frames stacked so far. */
    val expectedNoiseReduction: Float get() = sqrt((frames - rejected).coerceAtLeast(1).toFloat())

    companion object {
        const val MAX_SUPPORTED_FRAMES = 32
        /** Levels kept per 8-bit step while a merged photo is brightened. */
        private const val FINE = 16
        /** Most a frame's colour channel is corrected towards the reference (a drift, not a different scene). */
        const val MAX_GAIN_STEP = 0.15f
        /** A shifted frame fades in over width / this many pixels from its uncovered side (about 50 px at 4080). */
        const val FEATHER_DIV = 80
        private fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
        /** Largest shift accepted, as a fraction of the frame size. */
        const val MAX_SHIFT = 0.06f
        /** Mean brightness difference above which an aligned frame is treated as not matching. */
        const val MAX_MISMATCH = 0.12f
        /** Blocks compared between frames are the short side / this many pixels (12 for a 12 MP photo). */
        const val BLOCK_DIV = 256
        /** Difference between block means (0..1) at which a frame counts for 60%: strictest, and for the noisiest photos. */
        const val MIN_BLOCK_SIGMA = 0.010f
        const val MAX_BLOCK_SIGMA = 0.030f
        /** Most a block's difference is excused because it lies next to an edge. */
        const val MAX_EDGE_ALLOWANCE = 0.015f
        /** A block brighter than this (0..1) counts as lit. */
        const val LIT = 0.05f
        /** Share of the lit scene that must differ for the picture to count as another one. */
        const val MOSTLY_CHANGED = 0.5f
    }
}
