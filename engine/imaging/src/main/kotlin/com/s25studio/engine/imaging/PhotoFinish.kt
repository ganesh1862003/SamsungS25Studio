package com.s25studio.engine.imaging

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LookId
import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.Parallel
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * What every new photo gets before its look, each part as strong as this photo needs (measured from its
 * pixels, never from its settings or its scene name) and nothing where it needs none. Part of the photo's
 * edits, so the editor can turn either down or off.
 */
@Serializable
data class PhotoFinish(
    /** Grain and colour speckle, 0..1 (see [NoiseCleaner]). */
    val clean: Float = 0f,
    /** Dark parts opened up and bright parts held, each with its own contrast kept, 0..1 (see [LocalLight]). */
    val light: Float = 0f,
) {
    val isNeutral get() = clean <= 0f && light <= 0f

    /** For the photo's record: what was done, or null if nothing. */
    fun note(): String? = listOfNotNull(
        if (clean >= 0.01f) "grain cleaning up to ${(clean * 100).toInt()}% where it shows" else null,
        if (light >= 0.01f) "light balanced ${(light * 100).toInt()}%" else null,
    ).takeIf { it.isNotEmpty() }?.joinToString(", ")
}

/** Decided at the press: which parts of [PhotoFinish] this photo may get. How much of the cleaning is known only once the frames are there. */
data class FinishPlan(val clean: Boolean = false, val light: Float = 0f) {

    /** [iso] as the camera used it, [frames] merged and then brightened by [gainEv]; [faceLight]: a backlit face is being lifted already. */
    fun finish(look: LookId, digitalZoom: Float, iso: Int?, frames: Int = 1, gainEv: Double = 0.0, faceLight: Boolean = false): PhotoFinish =
        // Without a look the photo is meant to stay as the camera made it.
        if (look == LookId.NONE) PhotoFinish() else PhotoFinish(
            clean = if (clean && digitalZoom < 2f) NoiseCleaner.amountFor(iso, frames, gainEv) else 0f,
            light = if (faceLight) light * 0.5f else light)

    companion object {
        val NONE = FinishPlan()

        /** Presets whose point is that the dark stays dark. */
        private val DARK_ON_PURPOSE = setOf("creative.lowkey")

        /**
         * [handSet]: exposure or brightness locked or set by hand, which the light balance must not undo.
         * [sunset]: the dark land in front is half the picture.
         */
        fun plan(enabled: Boolean, mode: CameraMode, drive: DriveMode, presetId: String?, handSet: Boolean, sceneEv100: Double?, sunset: Boolean): FinishPlan {
            // The stars are grain to any measurement, and a series has to look the same from frame to frame.
            if (!enabled || mode == CameraMode.ASTRO || drive == DriveMode.INTERVAL) return NONE
            val asTaken = handSet || mode == CameraMode.PRO_MANUAL || mode == CameraMode.NIGHT || presetId in DARK_ON_PURPOSE ||
                drive == DriveMode.BRACKET || drive == DriveMode.NIGHT_STACK || drive == DriveMode.LONG_EXPOSURE_STACK
            // An HDR merge and a sunset have had part of it.
            return FinishPlan(true, if (asTaken) 0f else LocalLight.amountFor(sceneEv100) * if (sunset || drive == DriveMode.HDR_STACK) 0.5f else 1f)
        }
    }
}

/**
 * Takes out as much grain as the photo has. The phone cleans some photos and not others: two portraits a
 * minute apart (S25, 30 Dec) came out clean at ISO 3368 and full of blue and red speckle at ISO 1684, so the
 * ISO says little and the photo itself is measured.
 */
object NoiseCleaner {
    /** Grain by brightness: standard deviations (0..1) in [BINS] steps from black to white. */
    class Noise(val luma: FloatArray, val chroma: FloatArray) {
        private fun at(a: FloatArray, l: Float): Float {
            val f = (l * BINS - 0.5f).coerceIn(0f, BINS - 1f); val i = f.toInt().coerceAtMost(BINS - 2)
            return a[i] + (a[i + 1] - a[i]) * (f - i)
        }
        fun lumaAt(l: Float) = at(luma, l)
        fun chromaAt(l: Float) = at(chroma, l)
        val worstLuma get() = luma.max()
        val worstChroma get() = chroma.max()
        /** Below this nobody sees it, and the photo is left exactly as it is. */
        val visible get() = worstLuma > LUMA_SEEN || worstChroma > CHROMA_SEEN
    }

    const val BINS = 8
    const val LUMA_SEEN = 0.012f
    const val CHROMA_SEEN = 0.007f
    private const val BLOCK = 16

    /**
     * Small blocks are sorted by brightness; the smoothest of each brightness are plain surfaces, and what still
     * varies in them is grain. Neighbours two pixels apart are compared (six for colour, whose speckle is blotchy), because
     * the phone's own processing has already evened out direct neighbours.
     */
    fun measure(img: ArgbImage): Noise {
        val w = img.width; val h = img.height
        val lum = Array(BINS) { ArrayList<Float>() }; val chr = Array(BINS) { ArrayList<Float>() }
        val step = max(BLOCK, sqrt(w.toFloat() * h / 12_000f).toInt())
        val l = FloatArray(BLOCK * BLOCK); val r = FloatArray(BLOCK * BLOCK); val b = FloatArray(BLOCK * BLOCK)
        fun sigma(v: FloatArray, d: Int): Float {
            // Second differences cancel a gradient of light across the block.
            var s = 0f; var n = 0
            for (y in 0 until BLOCK) for (x in d until BLOCK - d) {
                val i = y * BLOCK + x
                val j = x * BLOCK + y
                s += abs(v[i - d] - 2 * v[i] + v[i + d]) + abs(v[j - d * BLOCK] - 2 * v[j] + v[j + d * BLOCK]); n += 2
            }
            return s / n * 1.2533f / sqrt(6f)
        }
        var y0 = 0
        while (y0 + BLOCK <= h) {
            var x0 = 0
            while (x0 + BLOCK <= w) {
                var m = 0f; var clipped = 0
                for (y in 0 until BLOCK) for (x in 0 until BLOCK) {
                    val p = img.pixels[(y0 + y) * w + x0 + x]; val i = y * BLOCK + x
                    l[i] = Px.luma(p); r[i] = Px.r(p) * Px.INV255 - l[i]; b[i] = Px.b(p) * Px.INV255 - l[i]
                    m += l[i]
                    if (max(Px.r(p), max(Px.g(p), Px.b(p))) >= 253 || max(Px.r(p), max(Px.g(p), Px.b(p))) <= 2) clipped++
                }
                if (clipped < BLOCK * BLOCK / 2) {
                    val k = (m / (BLOCK * BLOCK) * BINS).toInt().coerceIn(0, BINS - 1)
                    lum[k] += sigma(l, 2); chr[k] += max(sigma(r, 6), sigma(b, 6))
                }
                x0 += step
            }
            y0 += step
        }
        fun pick(a: Array<ArrayList<Float>>, share: Float): FloatArray {
            val v = FloatArray(BINS) { k -> if (a[k].size < 24) -1f else a[k].sorted()[(a[k].size * share).toInt()] }
            // Too few blocks of a brightness: take the nearest measured one.
            return FloatArray(BINS) { k -> if (v[k] >= 0f) v[k] else (0 until BINS).filter { v[it] >= 0f }.minByOrNull { abs(it - k) }?.let { v[it] } ?: 0f }
        }
        return Noise(pick(lum, 0.1f), pick(chr, 0.15f))
    }

    /**
     * How much of [apply] a photo taken at [iso] may get, when [frames] were merged and then brightened by [gainEv]:
     * leaves, hair and gravel look like grain to any measurement, and in good light there is no grain to take out.
     */
    fun amountFor(iso: Int?, frames: Int = 1, gainEv: Double = 0.0): Float {
        val i = (iso ?: return 0f) * 2.0.pow(gainEv) / sqrt(max(1, frames).toDouble())
        return ColorMath.smoothstep(log2(250f), log2(1200f), log2(max(1.0, i)).toFloat())
    }

    /** A new image, or [img] itself when there is nothing to clean. */
    fun apply(img: ArgbImage, amount: Float, noise: Noise = measure(img)): ArgbImage {
        if (amount <= 0f || !noise.visible) return img
        val w = img.width; val h = img.height
        val scale = max(1f, max(w, h) / 4000f)
        val rl = (3f * scale).toInt().coerceAtLeast(1)
        // Colour speckle comes in blotches much wider than the grain; the eye sees colour coarsely, so it can be cleaned widely.
        val rc = (10f * scale).toInt().coerceAtLeast(2)
        val margin = 2 * rc + 2
        val out = ArgbImage(w, h)
        val bandH = 256
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        val threads = (free / 2 / (w.toLong() * (bandH + 2 * margin) * 4L * 16L)).toInt().coerceIn(1, Parallel.cores)
        Parallel.forEach((h + bandH - 1) / bandH, threads) { band ->
            val y0 = band * bandH; val y1 = min(h, y0 + bandH)
            val a0 = max(0, y0 - margin); val bh = min(h, y1 + margin) - a0
            val n = w * bh
            val l = Px.lumaPlane(img, a0, a0 + bh)
            val cr = FloatPlane(w, bh); val cb = FloatPlane(w, bh)
            for (i in 0 until n) { val p = img.pixels[a0 * w + i]; cr.data[i] = Px.r(p) * Px.INV255 - l.data[i]; cb.data[i] = Px.b(p) * Px.INV255 - l.data[i] }
            val smooth = Blur.box(l, rl)
            val clean = selfGuided(l, rl, 1.5f) { m -> noise.lumaAt(m) }
            val crS = selfGuided(cr, rc, 2.2f, l) { m -> noise.chromaAt(m) }
            val cbS = selfGuided(cb, rc, 2.2f, l) { m -> noise.chromaAt(m) }
            for (y in y0 until y1) for (x in 0 until w) {
                val i = (y - a0) * w + x
                // Grain below what anyone sees stays, and a little of the rest: skin without any looks like plastic.
                val sl = noise.lumaAt(smooth.data[i]); val sc = noise.chromaAt(smooth.data[i])
                val kl = amount * 0.8f * ColorMath.smoothstep(LUMA_SEEN * 0.5f, LUMA_SEEN * 2f, sl)
                val kc = amount * ColorMath.smoothstep(CHROMA_SEEN * 0.5f, CHROMA_SEEN * 1.5f, sc)
                val p = img.pixels[y * w + x]
                if (kl <= 0f && kc <= 0f) { out.pixels[y * w + x] = p; continue }
                val lv = l.data[i] + (clean.data[i] - l.data[i]) * kl
                val r = lv + cr.data[i] + (crS.data[i] - cr.data[i]) * kc
                val b = lv + cb.data[i] + (cbS.data[i] - cb.data[i]) * kc
                val g = (lv - 0.2126f * r - 0.0722f * b) / 0.7152f
                out.pixels[y * w + x] = Px.packF(Px.a(p), r, g, b)
            }
        }
        return out
    }

    /**
     * Guided filter whose tolerance follows the grain at each spot: variation as small as the grain goes, edges
     * and texture above it stay. [bright]: the brightness that [sigma] is looked up by, when it isn't [p] itself.
     */
    private fun selfGuided(p: FloatPlane, r: Int, reach: Float, bright: FloatPlane? = null, sigma: (Float) -> Float): FloatPlane {
        val n = p.data.size
        val mean = Blur.box(p, r)
        val level = if (bright != null) Blur.box(bright, r) else mean
        val sq = Blur.box(FloatPlane(p.width, p.height, FloatArray(n) { p.data[it] * p.data[it] }), r)
        val a = FloatPlane(p.width, p.height); val b = FloatPlane(p.width, p.height)
        for (i in 0 until n) {
            val s = sigma(level.data[i]) * reach; val v = max(0f, sq.data[i] - mean.data[i] * mean.data[i])
            // What is left after taking the grain's own share out is the picture's.
            val real = max(0f, v - s * s)
            a.data[i] = real / (real + s * s + 1e-9f); b.data[i] = mean.data[i] * (1f - a.data[i])
        }
        val ma = Blur.box(a, r); val mb = Blur.box(b, r)
        return FloatPlane(p.width, p.height, FloatArray(n) { ma.data[it] * p.data[it] + mb.data[it] })
    }
}

/**
 * Light by area, as in a darkroom: a dark foreground is opened up and a bright sky is held back, while the
 * contrast inside each stays as it was. A curve over the whole photo can only trade one for the other.
 */
object LocalLight {
    /** Most each part does, in stops. */
    private const val MAX_OPEN = 0.8f
    private const val MAX_HOLD = 0.3f

    /** [open], [hold]: stops for the darkest and brightest areas. [black]: haze taken off the darkest tone (0..1). */
    data class Plan(val open: Float, val hold: Float, val black: Float) { val isNeutral get() = open < 0.05f && hold < 0.05f && black < 0.004f }

    fun plan(img: ArgbImage): Plan {
        val step = max(1, max(img.width, img.height) / 400)
        val v = ArrayList<Float>()
        for (y in 0 until img.height step step) for (x in 0 until img.width step step) v += Px.luma(img.pixels[y * img.width + x])
        v.sort()
        fun pct(p: Float) = v[((v.size - 1) * p).toInt()]
        val mid = pct(0.5f); val low = pct(0.15f); val high = pct(0.9f)
        // Dark and bright areas in one photo: the light there is more than one exposure shows well. Without bright
        // areas (a night street, a dark room, a black wall) the dark is the picture and stays.
        val range = log2(lin(high) / lin(max(low, 0.02f)))
        val contrasty = ColorMath.smoothstep(2.2f, 5f, range) * ColorMath.smoothstep(0.45f, 0.65f, high)
        // Mostly black with a few bright things: a night scene with lamps, a stage, the moon.
        val night = 1f - ColorMath.smoothstep(0.10f, 0.24f, mid)
        val open = MAX_OPEN * contrasty * (1f - night) * (1f - 0.6f * ColorMath.smoothstep(0.5f, 0.75f, mid))
        val hold = MAX_HOLD * ColorMath.smoothstep(0.75f, 0.92f, high) * (1f - night)
        // Haze lifts even the darkest things off black. With nothing dark at all (a wall, a page, snow) it isn't haze.
        val floor = pct(0.003f)
        val black = if (night > 0.5f) 0f else (0.6f * (floor - 0.04f)).coerceIn(0f, 0.06f) * (1f - ColorMath.smoothstep(0.25f, 0.4f, floor))
        return Plan(open, hold, black)
    }

    /** How much of [apply] a photo gets for how bright the scene is: in dim light the dark is part of the mood, and lifting it shows grain. */
    fun amountFor(sceneEv100: Double?): Float = if (sceneEv100 == null) 0.5f else ColorMath.smoothstep(4f, 7f, sceneEv100.toFloat())

    private fun lin(v: Float) = ColorMath.srgbToLinear(v).coerceAtLeast(1e-4f)

    fun apply(img: ArgbImage, amount: Float, plan: Plan = plan(img)) {
        if (amount <= 0f || plan.isNeutral) return
        val w = img.width; val h = img.height
        val small = Pxs.fit(img, 384)
        val pw = small.width; val ph = small.height
        val l = Px.lumaPlane(small)
        // The light on each area, following the outlines of things so no glow shows along a roof or a face.
        val r = max(4, max(pw, ph) / 16)
        val mean = Blur.box(l, r)
        val sq = Blur.box(FloatPlane(pw, ph, FloatArray(pw * ph) { l.data[it] * l.data[it] }), r)
        val a = FloatPlane(pw, ph); val b = FloatPlane(pw, ph)
        for (i in a.data.indices) {
            val vv = max(0f, sq.data[i] - mean.data[i] * mean.data[i])
            a.data[i] = vv / (vv + 0.006f); b.data[i] = mean.data[i] * (1f - a.data[i])
        }
        val ma = Blur.box(a, r); val mb = Blur.box(b, r)
        val black = plan.black * amount
        val stops = FloatArray(257) { i ->
            val x = i / 256f
            val dark = 1f - ColorMath.smoothstep(0.12f, 0.55f, x)
            // Real black stays black: lifting it shows only grain.
            val open = plan.open * dark * ColorMath.smoothstep(0.0f, 0.10f, x)
            // White things (a plate, a shirt) stay white: only what is bright and still has tone is held.
            amount * (open - plan.hold * ColorMath.smoothstep(0.6f, 0.82f, x) * (1f - ColorMath.smoothstep(0.86f, 0.98f, x)))
        }
        val gain = FloatArray(257) { 2f.pow(stops[it]) }
        Parallel.forRanges(h, minChunk = 16) { ya, yb ->
            for (y in ya until yb) {
                val fy = (y + 0.5f) / h * ph - 0.5f
                for (x in 0 until w) {
                    val i = y * w + x; val p = img.pixels[i]
                    val fx = (x + 0.5f) / w * pw - 0.5f
                    val lv = Px.luma(p)
                    val area = (ma.sample(fx, fy) * lv + mb.sample(fx, fy)).coerceIn(0f, 1f) * 256f
                    val k = area.toInt().coerceAtMost(255)
                    var g = gain[k] + (gain[k + 1] - gain[k]) * (area - k)
                    // What is black inside a dark area (hair, a coat, a gap) stays nearly black, or opening the area up turns it grey.
                    if (g > 1f) g = 1f + (g - 1f) * (0.25f + 0.75f * ColorMath.smoothstep(0.25f, 0.9f, lv / (area / 256f + 0.01f)))
                    fun ch(c: Int): Float {
                        var v = c * Px.INV255
                        if (black > 0f) v = (v - black * (1f - v)).coerceAtLeast(v * 0.35f)
                        return ColorMath.srgbToLinear(v) * g
                    }
                    var rr = ch(Px.r(p)); var gg = ch(Px.g(p)); var bb = ch(Px.b(p))
                    val top = max(rr, max(gg, bb))
                    // A bright detail inside a dark area is not pushed into white.
                    if (g > 1f && top > 0.7f) {
                        val was = top / g; val soft = 0.7f + 0.3f * (1f - 1f / (1f + (top - 0.7f) / 0.3f))
                        val s = max(soft, min(was, 1f)) / top; rr *= s; gg *= s; bb *= s
                    }
                    img.pixels[i] = Px.pack(Px.a(p), Px.linearToSrgb8(rr), Px.linearToSrgb8(gg), Px.linearToSrgb8(bb))
                }
            }
        }
    }
}
