package com.s25studio.engine.imaging

import com.s25studio.engine.color.ColorMath

/** 8-bit sRGB image stored as packed ARGB ints (same layout as android.graphics.Bitmap ARGB_8888 getPixels). */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init { require(pixels.size == width * height) { "pixel array size ${pixels.size} != ${width}x$height" } }

    fun copy() = ArgbImage(width, height, pixels.copyOf())
    operator fun get(x: Int, y: Int) = pixels[y * width + x]
    operator fun set(x: Int, y: Int, v: Int) { pixels[y * width + x] = v }

    companion object {
        fun filled(w: Int, h: Int, argb: Int) = ArgbImage(w, h, IntArray(w * h) { argb })
    }
}

/** Single-channel float plane. */
class FloatPlane(val width: Int, val height: Int, val data: FloatArray = FloatArray(width * height)) {
    operator fun get(x: Int, y: Int) = data[y * width + x]
    operator fun set(x: Int, y: Int, v: Float) { data[y * width + x] = v }
    fun copy() = FloatPlane(width, height, data.copyOf())

    /** Bilinear sample at continuous coordinates (edge clamped). */
    fun sample(x: Float, y: Float): Float {
        val fx = x.coerceIn(0f, (width - 1).toFloat()); val fy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val x1 = minOf(x0 + 1, width - 1); val y1 = minOf(y0 + 1, height - 1)
        val dx = fx - x0; val dy = fy - y0
        val a = data[y0 * width + x0]; val b = data[y0 * width + x1]
        val c = data[y1 * width + x0]; val d = data[y1 * width + x1]
        return (a * (1 - dx) + b * dx) * (1 - dy) + (c * (1 - dx) + d * dx) * dy
    }
}

object Px {
    const val INV255 = 1f / 255f
    fun r(p: Int) = (p shr 16) and 0xFF
    fun g(p: Int) = (p shr 8) and 0xFF
    fun b(p: Int) = p and 0xFF
    fun a(p: Int) = (p ushr 24) and 0xFF
    fun pack(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    fun packF(a: Int, r: Float, g: Float, b: Float) = pack(a, (r * 255f + 0.5f).toInt(), (g * 255f + 0.5f).toInt(), (b * 255f + 0.5f).toInt())

    /** Rec.709 luma on gamma-encoded values (fast perceptual proxy), 0..1. */
    fun luma(p: Int): Float = (0.2126f * r(p) + 0.7152f * g(p) + 0.0722f * b(p)) * INV255

    fun lumaPlane(img: ArgbImage, y0: Int = 0, y1: Int = img.height): FloatPlane {
        val h = y1 - y0
        val out = FloatPlane(img.width, h)
        for (y in 0 until h) {
            val row = (y + y0) * img.width
            for (x in 0 until img.width) out.data[y * img.width + x] = luma(img.pixels[row + x])
        }
        return out
    }

    /** Linear-light luminance of an sRGB pixel. */
    fun linearLuminance(p: Int): Float = ColorMath.luminance(
        ColorMath.srgbToLinear(r(p) * INV255), ColorMath.srgbToLinear(g(p) * INV255), ColorMath.srgbToLinear(b(p) * INV255),
    )

    /** Precomputed sRGB->linear table for 8-bit values. */
    val SRGB_TO_LINEAR: FloatArray = FloatArray(256) { ColorMath.srgbToLinear(it / 255f) }

    /** Linear -> sRGB 8-bit via 4096-entry table. */
    private val LINEAR_TO_SRGB8: IntArray = IntArray(4097) { (ColorMath.linearToSrgb(it / 4096f) * 255f + 0.5f).toInt().coerceIn(0, 255) }
    fun linearToSrgb8(v: Float): Int = LINEAR_TO_SRGB8[(v.coerceIn(0f, 1f) * 4096f).toInt()]

    /** Nearest-neighbour + box downscale by an integer factor (for proxies and analysis). */
    fun downscale(img: ArgbImage, factor: Int): ArgbImage {
        if (factor <= 1) return img.copy()
        val w = img.width / factor; val h = img.height / factor
        val out = ArgbImage(w, h)
        val n = factor * factor
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (dy in 0 until factor) {
                val row = (y * factor + dy) * img.width + x * factor
                for (dx in 0 until factor) { val p = img.pixels[row + dx]; sr += r(p); sg += g(p); sb += b(p) }
            }
            out.pixels[y * w + x] = pack(255, sr / n, sg / n, sb / n)
        }
        return out
    }

    /** Bilinear resize to an exact size. */
    fun resize(img: ArgbImage, w: Int, h: Int): ArgbImage {
        val out = ArgbImage(w, h)
        val sx = img.width.toFloat() / w; val sy = img.height.toFloat() / h
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, img.height - 1f)
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, img.width - 1f)
                out.pixels[y * w + x] = sampleBilinear(img, fx, fy)
            }
        }
        return out
    }

    fun sampleBilinear(img: ArgbImage, fx: Float, fy: Float): Int {
        if (fx < -0.5f || fy < -0.5f || fx > img.width - 0.5f || fy > img.height - 0.5f) return 0
        val cx = fx.coerceIn(0f, img.width - 1f); val cy = fy.coerceIn(0f, img.height - 1f)
        val x0 = cx.toInt(); val y0 = cy.toInt()
        val x1 = minOf(x0 + 1, img.width - 1); val y1 = minOf(y0 + 1, img.height - 1)
        val dx = cx - x0; val dy = cy - y0
        val p00 = img.pixels[y0 * img.width + x0]; val p10 = img.pixels[y0 * img.width + x1]
        val p01 = img.pixels[y1 * img.width + x0]; val p11 = img.pixels[y1 * img.width + x1]
        fun ch(s: Int): Int {
            val a = (p00 shr s) and 0xFF; val b = (p10 shr s) and 0xFF; val c = (p01 shr s) and 0xFF; val d = (p11 shr s) and 0xFF
            return ((a * (1 - dx) + b * dx) * (1 - dy) + (c * (1 - dx) + d * dx) * dy + 0.5f).toInt()
        }
        return pack(255, ch(16), ch(8), ch(0))
    }
}
