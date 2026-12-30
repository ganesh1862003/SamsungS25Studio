package com.s25studio.engine.imaging.computational

import com.s25studio.engine.color.Parallel
import com.s25studio.engine.imaging.ArgbImage
import kotlin.math.exp
import kotlin.math.pow

/** Brightens an sRGB image by [ev] stops in linear light, rolling highlights off above 60% instead of clipping them. */
object Gain {
    private const val KNEE = 0.6

    /** [steps]: input levels per 8-bit step, for merged frames that know more than 256 levels. */
    fun lut(ev: Double, steps: Int = 1): IntArray {
        val g = 2.0.pow(ev)
        fun shoulder(x: Double) = if (x <= KNEE) x else KNEE + (1 - KNEE) * (1 - exp(-(x - KNEE) / (1 - KNEE)))
        val white = shoulder(g) // input white lands exactly on output white
        return IntArray(255 * steps + 1) { v ->
            val lin = (v / (255.0 * steps)).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            val x = lin * g
            // Straight gain up to KNEE (midtones and faces keep the full gain), then an exponential shoulder to white.
            val y = (shoulder(x) / white).coerceIn(0.0, 1.0)
            val s = if (y <= 0.0031308) y * 12.92 else 1.055 * y.pow(1 / 2.4) - 0.055
            (s * 255 + 0.5).toInt().coerceIn(0, 255)
        }
    }

    fun apply(img: ArgbImage, ev: Double) {
        if (ev < 0.05) return
        val t = lut(ev)
        val p = img.pixels
        Parallel.forRanges(p.size, minChunk = 65_536) { a, b -> for (i in a until b) {
            val c = p[i]
            p[i] = (c and -0x1000000) or (t[(c shr 16) and 255] shl 16) or (t[(c shr 8) and 255] shl 8) or t[c and 255]
        } }
    }
}
