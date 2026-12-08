package com.s25studio.camera.quality

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import kotlin.math.pow
import kotlin.math.sqrt

/** WCAG 2.2 and colour-vision helpers for the UI quality suite. */
object ColorMath {
    private fun lin(c: Float): Double = if (c <= 0.04045f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    fun luminance(c: Color): Double = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)

    /** WCAG contrast ratio; translucent foregrounds are composited over [bg] first. */
    fun contrast(fg: Color, bg: Color): Double {
        val f = if (fg.alpha < 1f) fg.compositeOver(bg) else fg
        val a = luminance(f); val b = luminance(bg)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    /** What a translucent scrim looks like over a given scene colour (the camera preview). */
    fun scrimOver(scrim: Color, scene: Color): Color = scrim.compositeOver(scene)

    enum class Cvd { PROTANOPIA, DEUTERANOPIA, TRITANOPIA }

    // Machado, Oliveira & Fernandes (2009), severity 1.0, applied in linear RGB.
    private val matrices = mapOf(
        Cvd.PROTANOPIA to doubleArrayOf(0.152286, 1.052583, -0.204868, 0.114503, 0.786281, 0.099216, -0.003882, -0.048116, 1.051998),
        Cvd.DEUTERANOPIA to doubleArrayOf(0.367322, 0.860646, -0.227968, 0.280085, 0.672501, 0.047413, -0.011820, 0.042940, 0.968881),
        Cvd.TRITANOPIA to doubleArrayOf(1.255528, -0.076749, -0.178779, -0.078411, 0.930809, 0.147602, 0.004733, 0.691367, 0.303900),
    )

    private fun linRgb(c: Color) = doubleArrayOf(lin(c.red), lin(c.green), lin(c.blue))

    private fun simulateLinear(c: Color, cvd: Cvd?): DoubleArray {
        val v = linRgb(c)
        if (cvd == null) return v
        val m = matrices.getValue(cvd)
        return DoubleArray(3) { i -> (m[i * 3] * v[0] + m[i * 3 + 1] * v[1] + m[i * 3 + 2] * v[2]).coerceIn(0.0, 1.0) }
    }

    private fun lab(v: DoubleArray): DoubleArray {
        val x = (0.4124 * v[0] + 0.3576 * v[1] + 0.1805 * v[2]) / 0.95047
        val y = 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2]
        val z = (0.0193 * v[0] + 0.1192 * v[1] + 0.9505 * v[2]) / 1.08883
        fun f(t: Double) = if (t > 0.008856) t.pow(1.0 / 3) else 7.787 * t + 16.0 / 116
        return doubleArrayOf(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
    }

    /** CIE76 colour difference as seen with the given colour-vision deficiency (null = typical vision). */
    fun deltaE(a: Color, b: Color, cvd: Cvd? = null): Double {
        val la = lab(simulateLinear(a, cvd)); val lb = lab(simulateLinear(b, cvd))
        return sqrt((la[0] - lb[0]).pow(2) + (la[1] - lb[1]).pow(2) + (la[2] - lb[2]).pow(2))
    }
}
