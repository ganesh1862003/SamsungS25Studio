package com.s25studio.engine.imaging

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One brush stroke of the Erase tool: points as x,y pairs (0..1 of the edited image) and the brush radius (fraction of the short side). */
@Serializable
data class EraseStroke(val points: List<Float>, val radius: Float = 0.03f)

/**
 * Erase brush: fills the brushed area from its surroundings (push-pull inpainting over an image
 * pyramid, then grain matched to the area around it). Runs on the phone; best on wires, signs,
 * small objects and blemishes over fairly plain backgrounds. It does not invent new detail the way
 * generative (online) erase tools do.
 */
object Erase {
    fun apply(img: ArgbImage, strokes: List<EraseStroke>) {
        if (strokes.isEmpty()) return
        val w = img.width; val h = img.height
        val short = min(w, h).toFloat()
        val mask = FloatPlane(w, h)
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (s in strokes) {
            val r = max(1.5f, s.radius * short)
            val pts = s.points.chunked(2).filter { it.size == 2 }.map { it[0] * w to it[1] * h }
            if (pts.isEmpty()) continue
            val segs = if (pts.size == 1) listOf(pts[0] to pts[0]) else pts.zipWithNext()
            for ((a, b) in segs) {
                val bx0 = (min(a.first, b.first) - r - 2).toInt().coerceIn(0, w - 1); val bx1 = (max(a.first, b.first) + r + 2).toInt().coerceIn(0, w - 1)
                val by0 = (min(a.second, b.second) - r - 2).toInt().coerceIn(0, h - 1); val by1 = (max(a.second, b.second) + r + 2).toInt().coerceIn(0, h - 1)
                for (y in by0..by1) for (x in bx0..bx1) {
                    val d = distToSegment(x + 0.5f, y + 0.5f, a.first, a.second, b.first, b.second)
                    // Solid inside the brush, 2 px soft edge.
                    val v = ((r + 1f - d) / 2f).coerceIn(0f, 1f)
                    if (v > mask[x, y]) mask[x, y] = v
                }
                x0 = min(x0, bx0); y0 = min(y0, by0); x1 = max(x1, bx1); y1 = max(y1, by1)
            }
        }
        if (x1 < 0) return
        // Work on the area around the strokes only.
        val margin = (short * 0.06f).toInt() + 8
        val cx0 = (x0 - margin).coerceAtLeast(0); val cy0 = (y0 - margin).coerceAtLeast(0)
        val cx1 = (x1 + margin).coerceAtMost(w - 1); val cy1 = (y1 + margin).coerceAtMost(h - 1)
        val cw = cx1 - cx0 + 1; val ch = cy1 - cy0 + 1
        val r = FloatArray(cw * ch); val g = FloatArray(cw * ch); val b = FloatArray(cw * ch); val wt = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            val p = img[cx0 + x, cy0 + y]; val i = y * cw + x
            val known = 1f - mask[cx0 + x, cy0 + y]
            wt[i] = if (known > 0.999f) 1f else 0f
            r[i] = Px.r(p) * wt[i]; g[i] = Px.g(p) * wt[i]; b[i] = Px.b(p) * wt[i]
        }
        val filled = pushPull(Level(cw, ch, r, g, b, wt))
        // Grain: match the pixel-to-pixel variation of the known area near the strokes.
        val noise = localNoise(img, mask, cx0, cy0, cw, ch)
        var seed = 0x2545F491
        for (y in 0 until ch) for (x in 0 until cw) {
            val m = mask[cx0 + x, cy0 + y]
            if (m <= 0f) continue
            val i = y * cw + x
            seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
            val n = ((seed and 0xFFFF) / 65535f - 0.5f) * 2f * noise
            val p = img[cx0 + x, cy0 + y]
            fun mix(orig: Int, fill: Float) = (orig + ((fill + n) - orig) * m).toInt()
            img[cx0 + x, cy0 + y] = Px.pack(Px.a(p), mix(Px.r(p), filled.r[i]), mix(Px.g(p), filled.g[i]), mix(Px.b(p), filled.b[i]))
        }
    }

    private class Level(val w: Int, val h: Int, val r: FloatArray, val g: FloatArray, val b: FloatArray, val wt: FloatArray)

    /** Weighted pyramid down, then fill holes from the coarser level on the way up. Colours come back normalised (0..255). */
    private fun pushPull(l: Level): Level {
        if (l.w <= 2 || l.h <= 2) {
            val tw = l.wt.sum().coerceAtLeast(1e-6f)
            val mr = l.r.sum() / tw; val mg = l.g.sum() / tw; val mb = l.b.sum() / tw
            return Level(l.w, l.h, FloatArray(l.w * l.h) { mr }, FloatArray(l.w * l.h) { mg }, FloatArray(l.w * l.h) { mb }, FloatArray(l.w * l.h) { 1f })
        }
        val nw = (l.w + 1) / 2; val nh = (l.h + 1) / 2
        val dr = FloatArray(nw * nh); val dg = FloatArray(nw * nh); val db = FloatArray(nw * nh); val dw = FloatArray(nw * nh)
        for (y in 0 until l.h) for (x in 0 until l.w) {
            val i = y * l.w + x; val j = (y / 2) * nw + x / 2
            dr[j] += l.r[i]; dg[j] += l.g[i]; db[j] += l.b[i]; dw[j] += l.wt[i]
        }
        // Keep premultiplied sums, but cap weight at 1 so a fully known coarse pixel counts as known.
        for (j in dw.indices) if (dw[j] > 1f) { val k = 1f / dw[j]; dr[j] *= k; dg[j] *= k; db[j] *= k; dw[j] = 1f }
        val coarse = pushPull(Level(nw, nh, dr, dg, db, dw))
        val or = FloatArray(l.w * l.h); val og = FloatArray(l.w * l.h); val ob = FloatArray(l.w * l.h)
        for (y in 0 until l.h) for (x in 0 until l.w) {
            val i = y * l.w + x
            // Bilinear sample of the coarse level.
            val fx = ((x - 0.5f) / 2f).coerceIn(0f, (nw - 1).toFloat()); val fy = ((y - 0.5f) / 2f).coerceIn(0f, (nh - 1).toFloat())
            val ix = fx.toInt(); val iy = fy.toInt(); val ax = fx - ix; val ay = fy - iy
            val ix1 = min(ix + 1, nw - 1); val iy1 = min(iy + 1, nh - 1)
            fun s(a: FloatArray) = (a[iy * nw + ix] * (1 - ax) + a[iy * nw + ix1] * ax) * (1 - ay) + (a[iy1 * nw + ix] * (1 - ax) + a[iy1 * nw + ix1] * ax) * ay
            val wk = l.wt[i]
            if (wk >= 1f) { or[i] = l.r[i]; og[i] = l.g[i]; ob[i] = l.b[i] }
            else {
                val inv = if (wk > 1e-6f) 1f / wk else 0f
                or[i] = l.r[i] * inv * wk + s(coarse.r) * (1 - wk); og[i] = l.g[i] * inv * wk + s(coarse.g) * (1 - wk); ob[i] = l.b[i] * inv * wk + s(coarse.b) * (1 - wk)
            }
        }
        return Level(l.w, l.h, or, og, ob, FloatArray(l.w * l.h) { 1f })
    }

    private fun localNoise(img: ArgbImage, mask: FloatPlane, cx0: Int, cy0: Int, cw: Int, ch: Int): Float {
        var sum = 0.0; var n = 0
        for (y in 0 until ch - 1) for (x in 0 until cw - 1) {
            val ax = cx0 + x; val ay = cy0 + y
            if (mask[ax, ay] > 0f || mask[ax + 1, ay] > 0f) continue
            val d = Px.luma(img[ax, ay]) - Px.luma(img[ax + 1, ay])
            sum += d * d; n++
        }
        return if (n < 10) 0f else (sqrt(sum / n).toFloat() * 255f / 1.414f).coerceAtMost(12f)
    }

    private fun distToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        val qx = ax + t * dx - px; val qy = ay + t * dy - py
        return sqrt(qx * qx + qy * qy)
    }
}
