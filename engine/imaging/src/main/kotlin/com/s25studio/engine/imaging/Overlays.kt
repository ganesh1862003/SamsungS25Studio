package com.s25studio.engine.imaging

import kotlin.math.abs

/**
 * Viewfinder assist overlays computed from the analysis frame: zebra stripes for clipping and
 * focus peaking for in-focus edges. Output is a byte mask (0 = none) at the analysis resolution,
 * rendered by the UI as a tinted overlay.
 */
object Overlays {
    /** Zebra: marks pixels at or above [threshold] (0..1) with a diagonal stripe pattern. */
    fun zebra(y: ByteArray, w: Int, h: Int, rowStride: Int, threshold: Float, phase: Int = 0, out: ByteArray = ByteArray(w * h)): ByteArray {
        val t = (threshold * 255).toInt()
        for (yy in 0 until h) for (xx in 0 until w) {
            val v = y[yy * rowStride + xx].toInt() and 0xFF
            out[yy * w + xx] = if (v >= t && ((xx + yy + phase) / 4) % 2 == 0) 1 else 0
        }
        return out
    }

    /**
     * Focus peaking: Laplacian magnitude above an adaptive threshold (a percentile of the frame's own
     * edge energy), so it works in both low- and high-contrast scenes.
     */
    fun focusPeaking(y: ByteArray, w: Int, h: Int, rowStride: Int, sensitivity: Float = 0.5f, out: ByteArray = ByteArray(w * h)): ByteArray {
        val mag = IntArray(w * h)
        val histo = IntArray(1024)
        for (yy in 1 until h - 1) for (xx in 1 until w - 1) {
            val c = y[yy * rowStride + xx].toInt() and 0xFF
            val l = abs(4 * c - (y[yy * rowStride + xx - 1].toInt() and 0xFF) - (y[yy * rowStride + xx + 1].toInt() and 0xFF) -
                (y[(yy - 1) * rowStride + xx].toInt() and 0xFF) - (y[(yy + 1) * rowStride + xx].toInt() and 0xFF))
            mag[yy * w + xx] = l
            histo[l.coerceAtMost(1023)]++
        }
        // Keep the top (2..12)% strongest edges depending on sensitivity.
        val keep = (0.02f + 0.10f * sensitivity.coerceIn(0f, 1f)) * w * h
        var acc = 0; var thr = 1023
        while (thr > 0 && acc + histo[thr] < keep) { acc += histo[thr]; thr-- }
        thr = maxOf(thr, 24)
        for (i in mag.indices) out[i] = if (mag[i] >= thr) 1 else 0
        return out
    }
}
