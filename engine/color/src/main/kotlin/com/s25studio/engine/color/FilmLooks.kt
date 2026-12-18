package com.s25studio.engine.color

import com.s25studio.core.model.LookId

/**
 * Film-inspired looks. Each one combines a tone curve (toe and shoulder), a colour response,
 * grain and, where the film style calls for it, halation and bloom. They use the same pipeline
 * as the signature looks, so intensity, skin protection and the live preview all work the same.
 */
object FilmLooks {
    private fun c(vararg p: Pair<Float, Float>) = ToneCurve.pts(*p)

    val PORTRAIT = LookDefinition(
        LookId.FILM_PORTRAIT,
        "Warm Portrait 400: soft contrast, creamy highlights, warm flattering skin, gently muted greens and fine grain.",
        GlobalGrade(
            contrast = -0.05f, highlights = -0.25f, shadows = 0.1f, saturation = -0.06f, vibrance = 0.05f, temperature = 6f,
            hsl = mapOf(
                HueBand.GREEN to HslAdjust(hueShiftDeg = 8f, saturation = -0.2f),
                HueBand.ORANGE to HslAdjust(saturation = 0.04f, luminance = 0.05f),
                HueBand.BLUE to HslAdjust(hueShiftDeg = -4f, saturation = -0.1f),
            ),
            highlightsWheel = GradeWheel(hueDeg = 70f, strength = 0.15f),
            highlightRolloff = 0.7f, blackLift = 0.02f, skinProtection = 1f, highlightDesaturation = 0.45f,
            curve = ToneCurve(master = c(0f to 0.03f, 0.25f to 0.25f, 0.6f to 0.63f, 1f to 0.97f)),
        ),
        LocalFinish(grain = 0.18f, grainSize = 1.1f, halation = 0.12f, noiseReduction = 0.1f),
    )

    val GOLD = LookDefinition(
        LookId.FILM_GOLD,
        "Golden Hour 200: warm yellow-orange cast, punchy midtones and a sunny, nostalgic feel.",
        GlobalGrade(
            contrast = 0.12f, highlights = -0.15f, vibrance = 0.12f, temperature = 14f, tint = 2f,
            hsl = mapOf(
                HueBand.YELLOW to HslAdjust(hueShiftDeg = -5f, saturation = 0.12f),
                HueBand.ORANGE to HslAdjust(saturation = 0.08f),
                HueBand.GREEN to HslAdjust(hueShiftDeg = -6f, saturation = -0.1f),
                HueBand.BLUE to HslAdjust(saturation = -0.12f, luminance = 0.04f),
            ),
            shadowsWheel = GradeWheel(hueDeg = 60f, strength = 0.15f),
            highlightRolloff = 0.6f, skinProtection = 0.9f, highlightDesaturation = 0.35f,
            curve = ToneCurve(master = c(0f to 0.02f, 0.25f to 0.22f, 0.75f to 0.8f, 1f to 0.98f)),
        ),
        LocalFinish(grain = 0.22f, grainSize = 1.3f, halation = 0.15f, vignette = 0.1f),
    )

    val SLIDE = LookDefinition(
        LookId.FILM_SLIDE,
        "Cool Slide 100: deep blacks, saturated cool blues and greens, crisp contrast like slide film.",
        GlobalGrade(
            contrast = 0.25f, highlights = -0.1f, blacks = -0.12f, saturation = 0.1f, vibrance = 0.08f, temperature = -6f,
            hsl = mapOf(
                HueBand.BLUE to HslAdjust(hueShiftDeg = -4f, saturation = 0.15f, luminance = -0.08f),
                HueBand.AQUA to HslAdjust(saturation = 0.12f),
                HueBand.GREEN to HslAdjust(hueShiftDeg = 6f, saturation = 0.05f, luminance = -0.05f),
                HueBand.RED to HslAdjust(saturation = 0.06f),
            ),
            highlightRolloff = 0.4f, skinProtection = 0.9f, highlightDesaturation = 0.2f,
            curve = ToneCurve(master = c(0f to 0f, 0.2f to 0.15f, 0.5f to 0.5f, 0.8f to 0.85f, 1f to 1f)),
        ),
        LocalFinish(grain = 0.08f, grainSize = 0.8f, sharpenAmount = 0.1f),
    )

    val STREET = LookDefinition(
        LookId.FILM_STREET,
        "Night Street 800: cinematic tungsten-balanced colour, strong halation around lights, visible grain.",
        GlobalGrade(
            contrast = 0.1f, highlights = -0.3f, shadows = 0.05f, saturation = -0.05f, temperature = -8f,
            hsl = mapOf(
                HueBand.ORANGE to HslAdjust(hueShiftDeg = -4f, saturation = 0.05f),
                HueBand.AQUA to HslAdjust(hueShiftDeg = 6f, saturation = 0.1f),
                HueBand.GREEN to HslAdjust(hueShiftDeg = 15f, saturation = -0.2f),
            ),
            shadowsWheel = GradeWheel(hueDeg = 210f, strength = 0.35f),
            highlightsWheel = GradeWheel(hueDeg = 50f, strength = 0.2f),
            highlightRolloff = 0.8f, blackLift = 0.02f, skinProtection = 0.95f, highlightDesaturation = 0.4f,
            curve = ToneCurve(master = c(0f to 0.02f, 0.3f to 0.27f, 0.7f to 0.74f, 1f to 0.97f)),
        ),
        LocalFinish(grain = 0.35f, grainSize = 1.6f, halation = 0.45f, bloom = 0.2f, noiseReduction = 0.15f),
    )

    val INSTANT = LookDefinition(
        LookId.FILM_INSTANT,
        "Faded Instant: lifted blacks, soft highlights, pastel colours with a slight green-cyan shadow cast.",
        GlobalGrade(
            contrast = -0.15f, highlights = -0.2f, shadows = 0.15f, saturation = -0.18f, temperature = 4f,
            shadowsWheel = GradeWheel(hueDeg = 180f, strength = 0.3f),
            highlightsWheel = GradeWheel(hueDeg = 80f, strength = 0.2f),
            highlightRolloff = 0.6f, skinProtection = 0.9f, highlightDesaturation = 0.5f,
            curve = ToneCurve(master = c(0f to 0.12f, 0.3f to 0.33f, 0.7f to 0.72f, 1f to 0.93f)),
        ),
        LocalFinish(grain = 0.15f, grainSize = 1.2f, vignette = 0.2f, bloom = 0.1f),
    )

    val MONO = LookDefinition(
        LookId.FILM_MONO,
        "Classic Mono 400: rich black and white with a gentle S-curve, a red-filter sky and natural grain.",
        GlobalGrade(
            contrast = 0.15f, highlights = -0.15f, saturation = -1f,
            // Before the colour is removed, darken blues and lift reds, like a red filter on B&W film.
            hsl = mapOf(
                HueBand.BLUE to HslAdjust(luminance = -0.6f), HueBand.AQUA to HslAdjust(luminance = -0.4f),
                HueBand.RED to HslAdjust(luminance = 0.3f), HueBand.ORANGE to HslAdjust(luminance = 0.25f),
            ),
            highlightRolloff = 0.5f, skinProtection = 0f, highlightDesaturation = 0f,
            curve = ToneCurve(master = c(0f to 0.01f, 0.25f to 0.21f, 0.75f to 0.79f, 1f to 0.99f)),
        ),
        LocalFinish(grain = 0.3f, grainSize = 1.4f, sharpenAmount = 0.1f),
    )

    val all: List<LookDefinition> = listOf(PORTRAIT, GOLD, SLIDE, STREET, INSTANT, MONO)

    fun of(id: LookId): LookDefinition = all.firstOrNull { it.id == id } ?: SignatureLooks.STANDARD
}
