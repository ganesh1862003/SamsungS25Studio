package com.s25studio.engine.color

/**
 * 3D colour lookup table baked from a [ColorPipeline]. The preview renders through this LUT on
 * the GPU (GLES 3D texture) and exports use [apply] on the CPU, so preview and output match.
 *
 * Data layout: RGB float triples, red varies fastest (the .cube convention).
 */
class Lut3D(val size: Int, val data: FloatArray) {
    init { require(data.size == size * size * size * 3) { "LUT data size mismatch" } }

    private fun idx(r: Int, g: Int, b: Int) = ((b * size + g) * size + r) * 3

    /** Tetrahedral interpolation (higher fidelity than trilinear on neutral axes). */
    fun apply(r: Float, g: Float, b: Float, out: Rgb): Rgb {
        val n = size - 1
        val fr = r.coerceIn(0f, 1f) * n
        val fg = g.coerceIn(0f, 1f) * n
        val fb = b.coerceIn(0f, 1f) * n
        val r0 = fr.toInt().coerceAtMost(n - 1); val g0 = fg.toInt().coerceAtMost(n - 1); val b0 = fb.toInt().coerceAtMost(n - 1)
        val dr = fr - r0; val dg = fg - g0; val db = fb - b0
        val c000 = idx(r0, g0, b0); val c111 = idx(r0 + 1, g0 + 1, b0 + 1)
        // Tetrahedron weights and corner indices; no allocation per pixel (exports run this ~50M times).
        val w0: Float; val w1: Float; val w2: Float; val w3: Float; val i1: Int; val i2: Int
        if (dr > dg) {
            if (dg > db) { // r > g > b
                w0 = 1 - dr; w1 = dr - dg; i1 = idx(r0 + 1, g0, b0); w2 = dg - db; i2 = idx(r0 + 1, g0 + 1, b0); w3 = db
            } else if (dr > db) { // r > b >= g
                w0 = 1 - dr; w1 = dr - db; i1 = idx(r0 + 1, g0, b0); w2 = db - dg; i2 = idx(r0 + 1, g0, b0 + 1); w3 = dg
            } else { // b >= r > g
                w0 = 1 - db; w1 = db - dr; i1 = idx(r0, g0, b0 + 1); w2 = dr - dg; i2 = idx(r0 + 1, g0, b0 + 1); w3 = dg
            }
        } else {
            if (db > dg) { // b > g >= r
                w0 = 1 - db; w1 = db - dg; i1 = idx(r0, g0, b0 + 1); w2 = dg - dr; i2 = idx(r0, g0 + 1, b0 + 1); w3 = dr
            } else if (db > dr) { // g >= b > r
                w0 = 1 - dg; w1 = dg - db; i1 = idx(r0, g0 + 1, b0); w2 = db - dr; i2 = idx(r0, g0 + 1, b0 + 1); w3 = dr
            } else { // g >= r >= b
                w0 = 1 - dg; w1 = dg - dr; i1 = idx(r0, g0 + 1, b0); w2 = dr - db; i2 = idx(r0 + 1, g0 + 1, b0); w3 = db
            }
        }
        val d = data
        return out.set(
            w0 * d[c000] + w1 * d[i1] + w2 * d[i2] + w3 * d[c111],
            w0 * d[c000 + 1] + w1 * d[i1 + 1] + w2 * d[i2 + 1] + w3 * d[c111 + 1],
            w0 * d[c000 + 2] + w1 * d[i1 + 2] + w2 * d[i2 + 2] + w3 * d[c111 + 2],
        )
    }

    /** Apply to packed ARGB pixels in place (alpha preserved), split across the CPU cores. */
    fun applyArgb(pixels: IntArray, offset: Int = 0, count: Int = pixels.size - offset) {
        val inv = 1f / 255f
        Parallel.forRanges(count, minChunk = 65_536) { from, to ->
            val out = Rgb()
            for (i in offset + from until offset + to) {
                val p = pixels[i]
                apply(((p shr 16) and 0xFF) * inv, ((p shr 8) and 0xFF) * inv, (p and 0xFF) * inv, out)
                pixels[i] = (p and 0xFF000000.toInt()) or
                    (to8(out.r) shl 16) or (to8(out.g) shl 8) or to8(out.b)
            }
        }
    }

    /** Export as an Adobe/Resolve compatible .cube file. */
    fun toCube(title: String): String = buildString {
        append("TITLE \"").append(title).append("\"\n")
        append("LUT_3D_SIZE ").append(size).append('\n')
        append("DOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n")
        for (i in 0 until size * size * size) {
            append("%.6f %.6f %.6f\n".format(java.util.Locale.ROOT, data[i * 3], data[i * 3 + 1], data[i * 3 + 2]))
        }
    }

    /** RGBA8 bytes for uploading as a GL 3D texture (red fastest). */
    fun toRgba8(): ByteArray {
        val n = size * size * size
        val bytes = ByteArray(n * 4)
        for (i in 0 until n) {
            bytes[i * 4] = to8(data[i * 3]).toByte()
            bytes[i * 4 + 1] = to8(data[i * 3 + 1]).toByte()
            bytes[i * 4 + 2] = to8(data[i * 3 + 2]).toByte()
            bytes[i * 4 + 3] = 0xFF.toByte()
        }
        return bytes
    }

    companion object {
        const val DEFAULT_SIZE = 33

        fun to8(v: Float): Int = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

        fun identity(size: Int = DEFAULT_SIZE): Lut3D {
            val d = FloatArray(size * size * size * 3)
            val n = (size - 1).toFloat()
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                d[i++] = r / n; d[i++] = g / n; d[i++] = b / n
            }
            return Lut3D(size, d)
        }

        /** Bake a pipeline (sRGB in -> sRGB out) into a LUT. */
        fun bake(grade: GlobalGrade, size: Int = DEFAULT_SIZE): Lut3D {
            val pipeline = ColorPipeline(grade)
            val d = FloatArray(size * size * size * 3)
            val n = (size - 1).toFloat()
            val out = Rgb()
            var i = 0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                pipeline.processSrgb(r / n, g / n, b / n, out)
                d[i++] = out.r; d[i++] = out.g; d[i++] = out.b
            }
            return Lut3D(size, d)
        }

        /** Parse a .cube file (3D LUTs only). */
        fun parseCube(text: String): Lut3D {
            var size = 0
            val values = ArrayList<Float>()
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
                when {
                    line.startsWith("LUT_3D_SIZE") -> size = line.split(Regex("\\s+"))[1].toInt()
                    line[0].isDigit() || line[0] == '-' || line[0] == '.' -> line.split(Regex("\\s+")).take(3).forEach { values += it.toFloat() }
                }
            }
            require(size > 1) { "Missing LUT_3D_SIZE" }
            return Lut3D(size, values.toFloatArray())
        }
    }
}
