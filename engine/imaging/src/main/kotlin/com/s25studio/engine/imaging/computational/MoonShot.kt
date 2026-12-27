package com.s25studio.engine.imaging.computational

import com.s25studio.engine.imaging.ArgbImage
import com.s25studio.engine.imaging.Blur
import com.s25studio.engine.imaging.FloatPlane
import com.s25studio.engine.imaging.Px
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.tan

/**
 * The moon, exposed for itself. The night exposure that shows a dark sky is about 11 stops too bright
 * for it, so it came out as a white disc at every zoom, with or without the one short frame that
 * [HighlightRecovery] blends in (simulated S25 frames, FavouritePhotosTest). A photographer takes
 * several short frames of the moon alone and merges those. A low moon in haze is another case: orange, up to
 * 10 stops dimmer, and lost in noise and blur rather than white (S25, 27 Dec, 10x at ISO 3200).
 *
 * It isn't trusted to a label: the moon is always half a degree wide, so a frame exposed for sunlit
 * rock must show one compact bright shape of just that size, on black. A street lamp or a window
 * doesn't, and the shot then carries on as a normal night photo.
 */
object MoonShot {
    /** Where the moon is in a frame exposed for it: centre and size in pixels, and how bright its bright parts are (sRGB 0..1). */
    data class Found(val cx: Float, val cy: Float, val size: Float, val level: Float, val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    const val FRAMES = 6
    /** Brightness the moon's bright parts should have in its own frames: detail everywhere, nothing clipped. */
    const val TARGET_LEVEL = 0.78f

    /** Width of the moon in pixels, in a frame [longEdge] pixels long taken at [focalEq35] mm. */
    fun expectedSize(longEdge: Int, focalEq35: Double): Double = longEdge * focalEq35 * tan(Math.toRadians(0.52)) / LONG_EDGE_MM

    /** Long edge of a 4:3 picture with the diagonal of 35 mm film. */
    private const val LONG_EDGE_MM = 34.6

    /** What a frame shows where the moon should be. [dark]: nothing at all, so a longer exposure may still show it. */
    data class Look(val moon: Found?, val dark: Boolean)

    fun find(frame: ArgbImage, focalEq35: Double, near: Pair<Float, Float>? = null): Found? = look(frame, focalEq35, near).moon

    /**
     * Looks for the moon in [frame], taken at an exposure for it. [near]: where the live view showed it (0..1). Then
     * only that part is searched and other lights there don't matter: a street under the moon is full of them.
     */
    fun look(frame: ArgbImage, focalEq35: Double, near: Pair<Float, Float>? = null): Look {
        val w = frame.width; val h = frame.height
        val want = expectedSize(maxOf(w, h), focalEq35)
        if (want < MIN_PIXELS) return Look(null, false)
        // The hand moves on between the live view and the frame.
        val half = maxOf(want * 2.5, maxOf(w, h) * 0.12).toInt()
        val wx0 = if (near == null) 0 else (near.first * w).toInt().minus(half).coerceIn(0, w - 1); val wx1 = if (near == null) w else (near.first * w).toInt().plus(half).coerceIn(wx0 + 1, w)
        val wy0 = if (near == null) 0 else (near.second * h).toInt().minus(half).coerceIn(0, h - 1); val wy1 = if (near == null) h else (near.second * h).toInt().plus(half).coerceIn(wy0 + 1, h)
        // Average over cells, so noise can't pass for a bright shape: about 10 cells across the moon.
        val cell = maxOf(1, (want / 10).toInt())
        val cw = (wx1 - wx0) / cell; val ch = (wy1 - wy0) / cell
        if (cw < 3 || ch < 3) return Look(null, false)
        val v = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            var s = 0f; var n = 0
            val st = maxOf(1, cell / 4)
            var yy = wy0 + y * cell
            while (yy < wy0 + (y + 1) * cell) { var xx = wx0 + x * cell; while (xx < wx0 + (x + 1) * cell) { s += Px.luma(frame.pixels[yy * w + xx]); n++; xx += st }; yy += st }
            v[y * cw + x] = s / n
        }
        val peak = v.max(); val sky = v.sortedArray()[v.size / 2]
        // A moon in haze needs an exposure at which the sky glows too: judge by the step above the sky.
        if (peak - sky < 0.12f) return Look(null, true)
        val thr = sky + (peak - sky) * 0.4f
        val seen = BooleanArray(v.size); val stack = IntArray(v.size)
        val shapes = ArrayList<IntArray>()
        for (i0 in v.indices) if (!seen[i0] && v[i0] >= thr) {
            var sp = 0; stack[sp++] = i0; seen[i0] = true
            var n = 0; var x0 = cw; var x1 = -1; var y0 = ch; var y1 = -1
            while (sp > 0) {
                val i = stack[--sp]; val x = i % cw; val y = i / cw
                n++; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                for (oy in -1..1) for (ox in -1..1) {
                    val nx = x + ox; val ny = y + oy
                    if (nx in 0 until cw && ny in 0 until ch) { val j = ny * cw + nx; if (!seen[j] && v[j] >= thr) { seen[j] = true; stack[sp++] = j } }
                }
            }
            shapes += intArrayOf(x0, y0, x1, y1, n)
        }
        fun moonLike(b: IntArray): Boolean {
            val bw = (b[2] - b[0] + 1) * cell; val bh = (b[3] - b[1] + 1) * cell; val size = maxOf(bw, bh)
            // A thin crescent is still a moon's diameter long. Cells round the size up by up to two.
            if (size < want * 0.65 || size > want * 1.35 + 2 * cell || minOf(bw, bh) < size * 0.2f) return false
            // Cut off by the edge: no size to go by.
            return b[0] > 0 && b[1] > 0 && b[2] < cw - 1 && b[3] < ch - 1
        }
        val b = if (near == null) {
            // Anywhere in the picture: it must be alone at its brightness, or this is a lit street or a screen.
            val best = shapes.maxBy { it[4] }
            if (shapes.sumOf { it[4] } - best[4] > best[4] * 0.25f) return Look(null, false)
            best.takeIf(::moonLike)
        } else {
            val mx = (near.first * w - wx0) / cell; val my = (near.second * h - wy0) / cell
            shapes.filter(::moonLike).minByOrNull { kotlin.math.hypot((it[0] + it[2]) / 2f - mx, (it[1] + it[3]) / 2f - my) }
        } ?: return Look(null, false)
        val size = maxOf(b[2] - b[0] + 1, b[3] - b[1] + 1) * cell.toFloat()
        val px0 = maxOf(0, wx0 + (b[0] - 1) * cell); val py0 = maxOf(0, wy0 + (b[1] - 1) * cell)
        val px1 = minOf(w, wx0 + (b[2] + 2) * cell); val py1 = minOf(h, wy0 + (b[3] + 2) * cell)
        val lit = ArrayList<Float>(); var sx = 0.0; var sy = 0.0; var sw = 0.0
        for (y in py0 until py1) for (x in px0 until px1) {
            val p = frame.pixels[y * w + x]; val l = Px.luma(p); if (l < thr) continue
            // Weights capped at half: the centre must be the same in a frame where the disc is washed out.
            // The strongest colour, not the luma: a low orange moon loses its red long before it looks bright.
            lit += maxOf(Px.r(p), Px.g(p), Px.b(p)) * Px.INV255; val k = minOf(l - sky, (peak - sky) * 0.5f).toDouble(); sx += x * k; sy += y * k; sw += k
        }
        if (lit.size < 9) return Look(null, false)
        lit.sort()
        return Look(Found((sx / sw).toFloat(), (sy / sw).toFloat(), size, lit[(lit.size * 0.9f).toInt().coerceAtMost(lit.size - 1)], px0, py0, px1, py1), false)
    }

    /** Smallest moon worth its own frames: at 1x in a 12 MP photo it is 24 pixels wide. */
    private const val MIN_PIXELS = 12.0

    /** Stops to add to the exposure so that the moon's bright parts land on [TARGET_LEVEL] (a low moon is dimmer, haze dims it more). */
    fun correctionEv(f: Found): Double {
        if (f.level > 0.97f) return -1.5
        return log2(linear(TARGET_LEVEL) / linear(f.level)).toDouble().coerceIn(-1.5, 4.0)
    }

    private fun linear(s: Float): Float = if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)

    /** Merges the moon frames into a clean, sharp patch: brightness 0..1 per channel around the moon. */
    class Patch(val size: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray, /** 1 on the lit moon, 0 on the sky. */ val lit: FloatPlane,
        /** How much of each pixel the moon covers: at its edge, part moon and part sky. */ val cover: FloatPlane)

    /** Just the moon and the sky around it, so that several full-size frames needn't stay in memory. */
    fun crop(img: ArgbImage, f: Found): Pair<ArgbImage, Found> {
        val half = (f.size * 1.7f).toInt() + 12
        val x0 = (f.cx.toInt() - half).coerceIn(0, img.width - 1); val y0 = (f.cy.toInt() - half).coerceIn(0, img.height - 1)
        val x1 = (f.cx.toInt() + half).coerceIn(x0 + 1, img.width); val y1 = (f.cy.toInt() + half).coerceIn(y0 + 1, img.height)
        val out = ArgbImage(x1 - x0, y1 - y0)
        for (y in y0 until y1) System.arraycopy(img.pixels, y * img.width + x0, out.pixels, (y - y0) * out.width, out.width)
        return out to f.copy(cx = f.cx - x0, cy = f.cy - y0, x0 = f.x0 - x0, y0 = f.y0 - y0, x1 = f.x1 - x0, y1 = f.y1 - y0)
    }

    fun merge(frames: List<Pair<ArgbImage, Found>>): Patch {
        require(frames.isNotEmpty())
        val d = frames[0].second.size
        val n = ((d * 3f).toInt() / 2 * 2 + 1).coerceAtLeast(17)
        val r = FloatArray(n * n); val g = FloatArray(n * n); val b = FloatArray(n * n)
        for ((img, f) in frames) {
            val ox = f.cx - n / 2; val oy = f.cy - n / 2
            for (y in 0 until n) for (x in 0 until n) {
                // The frames are lined up on the moon itself, to a fraction of a pixel.
                val fx = x + ox; val fy = y + oy
                val x0 = kotlin.math.floor(fx).toInt(); val y0 = kotlin.math.floor(fy).toInt(); val u = fx - x0; val v = fy - y0
                val i = y * n + x
                for (k in 0..3) {
                    val xx = (x0 + (k and 1)).coerceIn(0, img.width - 1); val yy = (y0 + (k shr 1)).coerceIn(0, img.height - 1)
                    val wt = (if (k and 1 == 1) u else 1 - u) * (if (k shr 1 == 1) v else 1 - v)
                    val p = img.pixels[yy * img.width + xx]
                    r[i] += Px.r(p) * wt; g[i] += Px.g(p) * wt; b[i] += Px.b(p) * wt
                }
            }
        }
        val inv = 1f / (255f * frames.size)
        for (i in r.indices) { r[i] *= inv; g[i] *= inv; b[i] *= inv }
        // The sky around the moon, from the patch's border: black for a high moon, a grey glow for one in haze.
        val sky = FloatArray(3)
        for ((c, ch) in listOf(r, g, b).withIndex()) { val rim = ArrayList<Float>(); for (i in 0 until n) { rim += ch[i]; rim += ch[(n - 1) * n + i]; rim += ch[i * n]; rim += ch[i * n + n - 1] }; rim.sort(); sky[c] = rim[rim.size / 2] }
        val skyL = 0.2126f * sky[0] + 0.7152f * sky[1] + 0.0722f * sky[2]
        val luma = FloatPlane(n, n, FloatArray(n * n) { 0.2126f * r[it] + 0.7152f * g[it] + 0.0722f * b[it] })
        val sorted = luma.data.sortedArray(); val onMoon = sorted.count { it > skyL + (sorted.last() - skyL) * 0.4f }
        // The brightest highlands, measured on the disc only (the patch is mostly sky).
        val peak = sorted[sorted.size - 1 - (onMoon * 0.01f).toInt()].coerceAtLeast(skyL + 0.05f)
        // The same for the strongest colour: an orange moon stays orange instead of its red running into the limit.
        val top = FloatArray(n * n) { maxOf(r[it], g[it], b[it]) }.also { it.sort() }.let { it[it.size - 1 - (onMoon * 0.01f).toInt()] }.coerceAtLeast(peak)
        fun share(l: Float) = (l - skyL) / (peak - skyL)
        val lit = FloatPlane(n, n, FloatArray(n * n) { smooth(0.12f, 0.35f, share(luma.data[it])) })
        // Merging took the noise down, so the seas and craters can be sharpened at two sizes. Only inside
        // the disc: at its edge the same step would draw a dark ring.
        val fine = Blur.gaussianApprox(luma, maxOf(0.8f, d * 0.012f)); val broad = Blur.gaussianApprox(luma, maxOf(1.5f, d * 0.05f))
        val inside = Blur.minFilter(lit, maxOf(1, (d * 0.05f).toInt()))
        val near = Blur.maxFilter(luma, maxOf(2, (d * 0.04f).toInt()))
        val cover = FloatPlane(n, n, FloatArray(n * n) { if (lit.data[it] <= 0f) 0f else maxOf(inside.data[it], ((luma.data[it] - skyL) / (near.data[it] - skyL).coerceAtLeast(0.01f)).coerceIn(0f, 1f)) })
        for (i in r.indices) {
            val l = luma.data[i]
            val add = ((l - fine.data[i]) * 0.7f + (l - broad.data[i]) * 0.45f) * inside.data[i]
            // The bright parts to 95% of white, so the moon stays the brightest thing in the picture.
            val k = 0.95f / top * (if (l > 0.01f) (l + add).coerceIn(0f, peak) / l else 1f)
            // Edge pixels are part sky; only the moon's own light is kept.
            val s = 1f - cover.data[i]
            r[i] = ((r[i] - sky[0] * s) * k).coerceIn(0f, 1f); g[i] = ((g[i] - sky[1] * s) * k).coerceIn(0f, 1f); b[i] = ((b[i] - sky[2] * s) * k).coerceIn(0f, 1f)
        }
        return Patch(n, r, g, b, lit, cover)
    }

    /** The photo when there is nothing but sky around the moon: the moon's own frame, with the merged moon in it. */
    fun alone(frame: ArgbImage, at: Found, moon: Patch): ArgbImage {
        val out = ArgbImage(frame.width, frame.height, frame.pixels.copyOf())
        place(out, at.cx, at.cy, moon, moon.lit, 0f) { p, _ -> p }
        return out
    }

    /**
     * Puts the merged moon where the night photo [night] has its white disc. [near] is where the moon was in
     * its own frames; the hand moved since. Returns false, leaving the photo alone, if no white disc is there.
     */
    fun into(night: ArgbImage, near: Found, moon: Patch, focalEq35: Double, dim: Boolean = false): Boolean {
        if (dim) return intoDim(night, near, moon, focalEq35)
        val w = night.width; val h = night.height; val reach = (w * Stacker.MAX_SHIFT + near.size).toInt()
        // The white area closest to the expected place, then its middle.
        var bi = -1; var bd = Double.MAX_VALUE
        for (y in maxOf(0, near.cy.toInt() - reach) until minOf(h, near.cy.toInt() + reach)) for (x in maxOf(0, near.cx.toInt() - reach) until minOf(w, near.cx.toInt() + reach)) {
            if (Px.luma(night.pixels[y * w + x]) < WHITE) continue
            val d = (x - near.cx).toDouble().pow(2) + (y - near.cy).toDouble().pow(2)
            if (d < bd) { bd = d; bi = y * w + x }
        }
        if (bi < 0) return false
        val box = (near.size * 2.5f).toInt(); val bx = bi % w; val by = bi / w
        val seen = HashSet<Int>(); val q = ArrayDeque<Int>(); q += bi; seen += bi
        var sx = 0.0; var sy = 0.0; var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
        while (q.isNotEmpty()) {
            val i = q.removeFirst(); val x = i % w; val y = i / w
            sx += x; sy += y; x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
            for (k in 0..3) {
                val nx = x + intArrayOf(1, -1, 0, 0)[k]; val ny = y + intArrayOf(0, 0, 1, -1)[k]
                if (nx !in 0 until w || ny !in 0 until h || abs(nx - bx) > box || abs(ny - by) > box) continue
                val j = ny * w + nx
                if (j !in seen && Px.luma(night.pixels[j]) >= WHITE) { seen += j; q += j }
            }
        }
        // Glare makes the disc bigger, never several times bigger or smaller than the moon itself.
        val got = maxOf(x1 - x0 + 1, y1 - y0 + 1)
        if (got < near.size * 0.4f || got > near.size * 2.5f) return false
        val glare = Blur.gaussianApprox(moon.lit, near.size * 0.25f)
        // The glare around the disc was blown white too: bring it down to a glow that fades into the sky.
        place(night, (sx / seen.size).toFloat(), (sy / seen.size).toFloat(), moon, moon.cover, 1f) { p, i ->
            val cap = 1f - 0.5f * (glare.data[i] * 2f).coerceIn(0f, 1f)
            val l = maxOf(Px.r(p), Px.g(p), Px.b(p)) * Px.INV255
            if (l <= cap) p else { val k = cap / l; Px.packF(255, Px.r(p) * Px.INV255 * k, Px.g(p) * Px.INV255 * k, Px.b(p) * Px.INV255 * k) }
        }
        return true
    }

    /** The same for a moon in haze, which the night photo shows as a disc of its own colour, not a white one. */
    private fun intoDim(night: ArgbImage, near: Found, moon: Patch, focalEq35: Double): Boolean {
        val at = find(night, focalEq35, near.cx / night.width to near.cy / night.height) ?: return false
        val rim = ArrayList<Float>(); val r = (near.size * 1.2f).toInt()
        for (a in 0 until 64) { val x = (at.cx + r * kotlin.math.cos(a * 0.0982)).toInt(); val y = (at.cy + r * kotlin.math.sin(a * 0.0982)).toInt()
            if (x in 0 until night.width && y in 0 until night.height) rim += Px.luma(night.pixels[y * night.width + x]) }
        if (rim.isEmpty()) return false
        rim.sort(); val sky = rim[rim.size / 2]
        val glow = Blur.gaussianApprox(moon.cover, maxOf(1f, near.size * 0.08f))
        // The night photo's own, blurrier edge of the moon would show as a rim around the new one: down to the sky's level.
        place(night, at.cx, at.cy, moon, moon.cover, 1f) { p, i ->
            val cap = (1f - (1f - sky * 1.15f) * smooth(0.01f, 0.12f, glow.data[i])).coerceIn(0.02f, 1f)
            val l = maxOf(Px.r(p), Px.g(p), Px.b(p)) * Px.INV255
            if (l <= cap) p else { val k = cap / l; Px.packF(255, Px.r(p) * Px.INV255 * k, Px.g(p) * Px.INV255 * k, Px.b(p) * Px.INV255 * k) }
        }
        return true
    }

    /** Fewer stops than this between the night exposure and the moon's own: the night photo doesn't show a white disc. */
    const val DIM_STOPS = 3.0
    /** From this ISO the moon's own frames are noisy, so more of them are merged and the sky comes from a merge too. */
    const val NOISY_ISO = 400
    fun frames(iso: Int) = if (iso >= NOISY_ISO) FRAMES + 2 else FRAMES

    /** True when the night frame shows something lit besides the moon: roofs, windows, a street worth keeping. */
    fun hasForeground(night: ArgbImage, moon: Found): Boolean {
        val w = night.width; val h = night.height; val step = maxOf(1, w / 400); val away = moon.size * 3f + w * 0.03f
        var lit = 0; var n = 0
        var y = 0
        while (y < h) { var x = 0
            while (x < w) {
                if (kotlin.math.hypot(x - moon.cx, y - moon.cy) > away) { n++; if (Px.luma(night.pixels[y * w + x]) > 0.5f) lit++ }
                x += step }
            y += step }
        return lit > n * 0.002f
    }

    private const val WHITE = 0.93f

    /**
     * Draws the patch over [around]'s sky. [added] 1: the patch's edge pixels already hold only the moon's share
     * of light, so the sky's share is added to them (blending instead drew a dark ring around the moon).
     */
    private inline fun place(out: ArgbImage, cx: Float, cy: Float, m: Patch, alpha: FloatPlane, added: Float, around: (Int, Int) -> Int) {
        val n = m.size; val ox = kotlin.math.round(cx).toInt() - n / 2; val oy = kotlin.math.round(cy).toInt() - n / 2
        for (y in 0 until n) for (x in 0 until n) {
            val px = x + ox; val py = y + oy
            if (px !in 0 until out.width || py !in 0 until out.height) continue
            val i = y * n + x; val at = py * out.width + px
            val sky = around(out.pixels[at], i); val k = alpha.data[i]; val mk = if (added > 0f && k > 0f) 1f else k
            val s = Px.INV255 * (1 - k)
            out.pixels[at] = Px.packF(255, (Px.r(sky) * s + m.r[i] * mk).coerceIn(0f, 1f), (Px.g(sky) * s + m.g[i] * mk).coerceIn(0f, 1f), (Px.b(sky) * s + m.b[i] * mk).coerceIn(0f, 1f))
        }
    }

    private fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
}
