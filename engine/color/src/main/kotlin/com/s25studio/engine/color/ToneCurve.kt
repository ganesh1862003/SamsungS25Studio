package com.s25studio.engine.color

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

/** A point on a tone curve, both coordinates 0..1 in display (sRGB) space. */
@Serializable
data class CurvePoint(val x: Float, val y: Float)

/**
 * Tone curve in display space: a master curve applied to all three channels, then optional
 * per-channel curves. Curves are monotone cubic splines (Fritsch-Carlson), so a curve never
 * overshoots between its points and never inverts tones.
 *
 * An empty point list means "identity" for that channel.
 */
@Serializable
data class ToneCurve(
    val master: List<CurvePoint> = emptyList(),
    val red: List<CurvePoint> = emptyList(),
    val green: List<CurvePoint> = emptyList(),
    val blue: List<CurvePoint> = emptyList(),
) {
    val isIdentity: Boolean get() = isLinear(master) && isLinear(red) && isLinear(green) && isLinear(blue)

    /** Compiled lookup tables (1024 entries per channel); build once per pipeline, not per pixel. */
    fun compile(): Compiled = Compiled(table(master), table(red), table(green), table(blue))

    class Compiled internal constructor(private val m: FloatArray?, private val r: FloatArray?, private val g: FloatArray?, private val b: FloatArray?) {
        val isIdentity get() = m == null && r == null && g == null && b == null
        fun apply(c: Rgb): Rgb {
            var rr = c.r; var gg = c.g; var bb = c.b
            if (m != null) { rr = look(m, rr); gg = look(m, gg); bb = look(m, bb) }
            if (r != null) rr = look(r, rr)
            if (g != null) gg = look(g, gg)
            if (b != null) bb = look(b, bb)
            return c.set(rr, gg, bb)
        }
        private fun look(t: FloatArray, v: Float): Float {
            val f = v.coerceIn(0f, 1f) * (t.size - 1)
            val i = f.toInt().coerceAtMost(t.size - 2)
            val d = f - i
            return t[i] + (t[i + 1] - t[i]) * d
        }
    }

    companion object {
        val IDENTITY = ToneCurve()
        private const val N = 1024

        fun isLinear(p: List<CurvePoint>) = p.isEmpty() || p.all { abs(it.x - it.y) < 1e-4f }

        /** Named starting points shown as one-tap presets in the editor. */
        enum class Preset(val label: String, val points: List<CurvePoint>) {
            LINEAR("Linear", emptyList()),
            SOFT("Soft", pts(0f to 0.03f, 0.25f to 0.27f, 0.75f to 0.73f, 1f to 0.97f)),
            PUNCHY("Punchy", pts(0f to 0f, 0.25f to 0.19f, 0.5f to 0.5f, 0.75f to 0.81f, 1f to 1f)),
            FADED("Faded", pts(0f to 0.10f, 0.3f to 0.32f, 0.7f to 0.72f, 1f to 0.94f)),
            MATTE("Matte", pts(0f to 0.07f, 0.2f to 0.2f, 0.5f to 0.52f, 1f to 1f)),
            BRIGHT("Bright", pts(0f to 0f, 0.4f to 0.5f, 1f to 1f)),
            DARK("Moody", pts(0f to 0f, 0.6f to 0.5f, 1f to 0.96f)),
        }

        fun pts(vararg p: Pair<Float, Float>) = p.map { CurvePoint(it.first, it.second) }

        /** Evaluates a monotone cubic through [points] (sorted by x; endpoints added if missing). */
        fun evaluate(points: List<CurvePoint>, x: Float): Float {
            val p = normalise(points)
            if (p.size < 2) return x
            val xs = FloatArray(p.size) { p[it].x }; val ys = FloatArray(p.size) { p[it].y }
            val m = tangents(xs, ys)
            return hermite(xs, ys, m, x.coerceIn(0f, 1f))
        }

        internal fun table(points: List<CurvePoint>): FloatArray? {
            if (isLinear(points)) return null
            val p = normalise(points)
            if (p.size < 2) return null
            val xs = FloatArray(p.size) { p[it].x }; val ys = FloatArray(p.size) { p[it].y }
            val m = tangents(xs, ys)
            return FloatArray(N) { i -> hermite(xs, ys, m, i / (N - 1f)).coerceIn(0f, 1f) }
        }

        /** Sorted, clamped, de-duplicated, with (0, y0) and (1, y1) endpoints present. */
        private fun normalise(points: List<CurvePoint>): List<CurvePoint> {
            if (points.isEmpty()) return emptyList()
            val s = points.map { CurvePoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }.sortedBy { it.x }
            val out = ArrayList<CurvePoint>()
            for (pt in s) if (out.isEmpty() || pt.x - out.last().x > 1e-3f) out += pt else out[out.size - 1] = pt
            if (out.first().x > 0f) out.add(0, CurvePoint(0f, 0f))
            if (out.last().x < 1f) out += CurvePoint(1f, 1f)
            return out
        }

        private fun tangents(xs: FloatArray, ys: FloatArray): FloatArray {
            val n = xs.size
            val d = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
            val m = FloatArray(n)
            m[0] = d[0]; m[n - 1] = d[n - 2]
            for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
            // Fritsch-Carlson: limit tangents so each segment stays monotone.
            for (i in 0 until n - 1) {
                if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
                val a = m[i] / d[i]; val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9f) { val t = 3f / sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i] }
            }
            return m
        }

        private fun hermite(xs: FloatArray, ys: FloatArray, m: FloatArray, x: Float): Float {
            var k = 0
            while (k < xs.size - 2 && x > xs[k + 1]) k++
            val h = xs[k + 1] - xs[k]
            if (h <= 0f) return ys[k]
            val t = ((x - xs[k]) / h).coerceIn(0f, 1f)
            val t2 = t * t; val t3 = t2 * t
            return (2 * t3 - 3 * t2 + 1) * ys[k] + (t3 - 2 * t2 + t) * h * m[k] + (-2 * t3 + 3 * t2) * ys[k + 1] + (t3 - t2) * h * m[k + 1]
        }

        private val SAMPLE_X = FloatArray(9) { it / 8f }

        /** Pulls a curve toward identity: t = 0 gives identity, t = 1 gives [c]. */
        fun scaled(c: ToneCurve, t: Float): ToneCurve {
            fun s(p: List<CurvePoint>) = if (isLinear(p)) emptyList() else p.map { CurvePoint(it.x, it.x + (it.y - it.x) * t) }
            return ToneCurve(s(c.master), s(c.red), s(c.green), s(c.blue))
        }

        fun lerp(a: ToneCurve, b: ToneCurve, t: Float): ToneCurve = when {
            a.isIdentity && b.isIdentity -> IDENTITY
            a.isIdentity -> scaled(b, t)
            b.isIdentity -> scaled(a, 1f - t)
            else -> sampledChannels(a, b) { x, ya, yb -> ya + (yb - ya) * t }
        }

        /** Applies [base] then [top] (sampled at 9 points per channel, re-fitted as a monotone spline). */
        fun compose(base: ToneCurve, top: ToneCurve): ToneCurve = when {
            top.isIdentity -> base
            base.isIdentity -> top
            else -> ToneCurve(
                master = SAMPLE_X.map { x -> CurvePoint(x, evaluate(top.master, evaluate(base.master, x))) },
                red = composeCh(base.red, top.red), green = composeCh(base.green, top.green), blue = composeCh(base.blue, top.blue),
            )
        }

        private fun composeCh(a: List<CurvePoint>, b: List<CurvePoint>) = when {
            isLinear(a) && isLinear(b) -> emptyList()
            isLinear(a) -> b
            isLinear(b) -> a
            else -> SAMPLE_X.map { x -> CurvePoint(x, evaluate(b, evaluate(a, x))) }
        }

        private fun sampledChannels(a: ToneCurve, b: ToneCurve, f: (Float, Float, Float) -> Float): ToneCurve {
            fun ch(pa: List<CurvePoint>, pb: List<CurvePoint>) = if (isLinear(pa) && isLinear(pb)) emptyList()
                else SAMPLE_X.map { x -> CurvePoint(x, f(x, evaluate(pa, x), evaluate(pb, x))) }
            return ToneCurve(ch(a.master, b.master), ch(a.red, b.red), ch(a.green, b.green), ch(a.blue, b.blue))
        }
    }
}
