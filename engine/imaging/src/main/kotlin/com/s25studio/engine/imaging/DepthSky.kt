package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath
import com.s25studio.engine.color.Parallel
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/**
 * Relight: changes light by distance, using the on-device depth map (Depth Anything V2).
 * [near] and [far] are exposure changes in stops for the nearest and farthest parts of the scene.
 */
@Serializable
data class Relight(
    val near: Float = 0f,     // -1..1 EV
    val far: Float = 0f,      // -1..1 EV
    val warmth: Float = 0f,   // -1..1: colour of the light on near things (warm/cool)
) {
    val isNeutral: Boolean get() = near == 0f && far == 0f && warmth == 0f
}

/** Built-in skies for sky replacement, drawn by the app (no stock photos). */
@Serializable
enum class SkyStyle(val label: String) {
    NONE("Original"), CLEAR_BLUE("Clear blue"), SOFT_CLOUDS("Soft clouds"), SUNSET("Sunset"), DRAMATIC("Dramatic"), BLUE_HOUR("Blue hour")
}

@Serializable
data class SkyReplace(
    val style: SkyStyle = SkyStyle.NONE,
    val amount: Float = 1f,        // 0..1 blend of the new sky
    val relightScene: Float = 0.5f, // 0..1 tints the land towards the new sky's light
    val cloudSeed: Int = 7,
) {
    val active: Boolean get() = style != SkyStyle.NONE && amount > 0.001f
}

object DepthSky {
    /** Relight in place. [depth] is 0 (far) .. 1 (near), in this image's coordinates (any size). */
    fun relight(img: ArgbImage, depth: FloatPlane, r: Relight) {
        if (r.isNeutral) return
        val w = img.width; val h = img.height; val px = img.pixels
        val warm = r.warmth.coerceIn(-1f, 1f)
        Parallel.forRanges(h, minChunk = 32) { y0, y1 ->
            for (y in y0 until y1) {
                val dy = (y + 0.5f) / h * depth.height - 0.5f
                for (x in 0 until w) {
                    val d = depth.sample((x + 0.5f) / w * depth.width - 0.5f, dy).coerceIn(0f, 1f)
                    val ev = r.near * d + r.far * (1f - d)
                    val gain = 2f.pow(ev)
                    val i = y * w + x; val p = px[i]
                    var lr = Px.SRGB_TO_LINEAR[Px.r(p)] * gain; var lg = Px.SRGB_TO_LINEAR[Px.g(p)] * gain; var lb = Px.SRGB_TO_LINEAR[Px.b(p)] * gain
                    if (warm != 0f) { val k = 0.12f * warm * d; lr *= 1f + k; lb *= 1f - k }
                    px[i] = Px.pack(Px.a(p), Px.linearToSrgb8(lr), Px.linearToSrgb8(lg), Px.linearToSrgb8(lb))
                }
            }
        }
    }

    /** Sharpness (1 = keep sharp) for depth-based lens blur: things at the depth under ([cx], [cy]) stay sharp. */
    fun depthFocus(w: Int, h: Int, depth: FloatPlane, cx: Float, cy: Float, size: Float, transition: Float): FloatPlane {
        val focus = depth.sample(cx * depth.width - 0.5f, cy * depth.height - 0.5f)
        val tol = 0.04f + 0.3f * size.coerceIn(0.05f, 0.8f)
        val feather = 0.02f + 0.4f * transition.coerceIn(0f, 1f)
        val out = FloatPlane(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val d = depth.sample((x + 0.5f) / w * depth.width - 0.5f, (y + 0.5f) / h * depth.height - 0.5f)
            out.data[y * w + x] = 1f - ColorMath.smoothstep(tol, tol + feather, abs(d - focus))
        }
        return out
    }

    /** Sky probability (0..1) with a firmer edge than the model's soft output. */
    fun skyWeight(mask: FloatPlane, xn: Float, yn: Float): Float =
        ColorMath.smoothstep(0.3f, 0.7f, mask.sample(xn * mask.width - 0.5f, yn * mask.height - 0.5f))

    /** Replaces the sky in place using [mask] (sky probability, any size). */
    fun replaceSky(img: ArgbImage, mask: FloatPlane, s: SkyReplace) {
        if (!s.active) return
        val w = img.width; val h = img.height
        // The sky's lowest extent, so the new sky's horizon sits on the real one.
        var horizon = 0f
        for (yy in mask.height - 1 downTo 0) { var any = false; for (xx in 0 until mask.width) if (mask[xx, yy] > 0.5f) { any = true; break }; if (any) { horizon = (yy + 1f) / mask.height; break } }
        if (horizon < 0.05f) return // no sky in this photo
        // The real sky's colour just above the horizon: the haze the new sky fades into, so it sits in the scene.
        var hr = 0f; var hg = 0f; var hb = 0f; var hn = 0f
        val y0h = ((horizon - 0.15f).coerceAtLeast(0f) * h).toInt(); val y1h = (horizon * h).toInt().coerceAtMost(h)
        for (y in y0h until y1h step 2) for (x in 0 until w step 4) {
            val m = skyWeight(mask, (x + 0.5f) / w, (y + 0.5f) / h); if (m < 0.8f) continue
            val p = img.pixels[y * w + x]; hr += Px.r(p); hg += Px.g(p); hb += Px.b(p); hn += 1f
        }
        val haze = if (hn > 0f) floatArrayOf(hr / hn / 255f, hg / hn / 255f, hb / hn / 255f) else null
        val sky = drawSky(maxOf(1, w / 4), maxOf(1, h / 4), s.style, horizon, s.cloudSeed, haze)
        val hz = skyColour(s.style, 1f) // colour near the horizon: the light the land should take on
        val amt = s.amount.coerceIn(0f, 1f); val rl = s.relightScene.coerceIn(0f, 1f) * amt
        val px = img.pixels
        Parallel.forRanges(h, minChunk = 32) { y0, y1 ->
            for (y in y0 until y1) {
                val yn = (y + 0.5f) / h
                for (x in 0 until w) {
                    val xn = (x + 0.5f) / w
                    val m = skyWeight(mask, xn, yn) * amt
                    val i = y * w + x; val p = px[i]
                    var r = Px.r(p) * Px.INV255; var g = Px.g(p) * Px.INV255; var b = Px.b(p) * Px.INV255
                    if (rl > 0f && m < 0.99f) {
                        // Land: pull its colour balance a little towards the new sky's light.
                        val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                        val t = 0.25f * rl * (1f - m)
                        r += (l * hz[0] / 0.6f - r) * t * 0.5f; g += (l * hz[1] / 0.6f - g) * t * 0.5f; b += (l * hz[2] / 0.6f - b) * t * 0.5f
                    }
                    if (m > 0.001f) {
                        val sp = Px.sampleBilinear(sky, xn * sky.width - 0.5f, yn * sky.height - 0.5f)
                        r += (Px.r(sp) * Px.INV255 - r) * m; g += (Px.g(sp) * Px.INV255 - g) * m; b += (Px.b(sp) * Px.INV255 - b) * m
                    }
                    px[i] = Px.packF(Px.a(p), r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
                }
            }
        }
    }

    /** Sky colour from zenith (t=0) to horizon (t=1) for [style], sRGB 0..1. */
    fun skyColour(style: SkyStyle, t: Float): FloatArray {
        val (top, mid, low) = when (style) {
            SkyStyle.CLEAR_BLUE, SkyStyle.NONE -> Triple(floatArrayOf(0.22f, 0.42f, 0.76f), floatArrayOf(0.42f, 0.62f, 0.87f), floatArrayOf(0.74f, 0.84f, 0.93f))
            SkyStyle.SOFT_CLOUDS -> Triple(floatArrayOf(0.30f, 0.50f, 0.80f), floatArrayOf(0.52f, 0.68f, 0.88f), floatArrayOf(0.80f, 0.86f, 0.92f))
            SkyStyle.SUNSET -> Triple(floatArrayOf(0.22f, 0.24f, 0.48f), floatArrayOf(0.86f, 0.46f, 0.36f), floatArrayOf(1.00f, 0.74f, 0.40f))
            SkyStyle.DRAMATIC -> Triple(floatArrayOf(0.14f, 0.18f, 0.26f), floatArrayOf(0.34f, 0.40f, 0.50f), floatArrayOf(0.66f, 0.68f, 0.70f))
            SkyStyle.BLUE_HOUR -> Triple(floatArrayOf(0.05f, 0.08f, 0.25f), floatArrayOf(0.16f, 0.24f, 0.52f), floatArrayOf(0.48f, 0.46f, 0.66f))
        }
        val tt = t.coerceIn(0f, 1f)
        return if (tt < 0.6f) lerp3(top, mid, tt / 0.6f) else lerp3(mid, low, (tt - 0.6f) / 0.4f)
    }

    private fun lerp3(a: FloatArray, b: FloatArray, t: Float) = floatArrayOf(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t)

    /** Draws a sky of [w]x[h]: gradient down to [horizon] (fraction of the height) plus procedural clouds. */
    fun drawSky(w: Int, h: Int, style: SkyStyle, horizon: Float, seed: Int, haze: FloatArray? = null): ArgbImage {
        val out = ArgbImage(w, h)
        val (cover, darkness) = when (style) {
            SkyStyle.CLEAR_BLUE -> 0.12f to 0f
            SkyStyle.SOFT_CLOUDS -> 0.45f to 0.05f
            SkyStyle.SUNSET -> 0.35f to 0.1f
            SkyStyle.DRAMATIC -> 0.6f to 0.3f
            SkyStyle.BLUE_HOUR -> 0.2f to 0.2f
            SkyStyle.NONE -> 0f to 0f
        }
        for (y in 0 until h) {
            val t = ((y + 0.5f) / h / horizon).coerceIn(0f, 1f)
            val base = skyColour(style, t)
            if (haze != null) {
                // Atmospheric haze: the lowest part of the sky takes on the real horizon's colour.
                val k = 0.55f * ColorMath.smoothstep(0.55f, 1f, t)
                for (c in 0..2) base[c] += (haze[c] - base[c]) * k
            }
            for (x in 0 until w) {
                // Clouds flatten towards the horizon (perspective): stretch x as t grows.
                val sx = x.toFloat() / w * 9f / (1f + t); val sy = t * t * 4f + y.toFloat() / h * 2f
                val n = fbm(sx, sy * 2.6f, seed)
                val c = ColorMath.smoothstep(1f - cover - 0.1f, 1f - cover + 0.3f, n) * (0.35f + 0.5f * t)
                val lit = if (style == SkyStyle.SUNSET) floatArrayOf(1f, 0.78f, 0.62f) else floatArrayOf(0.95f, 0.95f, 0.97f)
                val shade = 1f - darkness * ColorMath.smoothstep(0.5f, 1f, n)
                val r = base[0] + (lit[0] * shade - base[0]) * c
                val g = base[1] + (lit[1] * shade - base[1]) * c
                val b = base[2] + (lit[2] * shade - base[2]) * c
                out.pixels[y * w + x] = Px.packF(255, r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
            }
        }
        return out
    }

    private fun hash(x: Int, y: Int, s: Int): Float {
        var n = x * 374761393 + y * 668265263 + s * 982451653
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 65535f
    }

    private fun noise(x: Float, y: Float, s: Int): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val fx = x - xi; val fy = y - yi
        val u = fx * fx * (3 - 2 * fx); val v = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi, s); val b = hash(xi + 1, yi, s); val c = hash(xi, yi + 1, s); val d = hash(xi + 1, yi + 1, s)
        return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v
    }

    private fun fbm(x: Float, y: Float, s: Int): Float {
        var sum = 0f; var amp = 0.5f; var f = 1f
        for (o in 0 until 5) { sum += noise(x * f, y * f, s + o * 17) * amp; f *= 2.03f; amp *= 0.5f }
        return sum / 0.97f
    }
}
