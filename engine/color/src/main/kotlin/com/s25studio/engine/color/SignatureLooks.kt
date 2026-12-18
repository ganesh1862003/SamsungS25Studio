package com.s25studio.engine.color

import com.s25studio.core.model.LookId
import kotlinx.serialization.Serializable

/** Spatial (neighbourhood) parts of a look, applied by the imaging engine after the global grade. */
@Serializable
data class LocalFinish(
    val clarity: Float = 0f,
    val texture: Float = 0f,
    val sharpenAmount: Float = 0f,
    val sharpenRadius: Float = 1f,
    val grain: Float = 0f,
    val grainSize: Float = 1f,
    val vignette: Float = 0f,
    val noiseReduction: Float = 0f,
    /** Red-orange glow around bright edges, as on real film (0..1). */
    val halation: Float = 0f,
    /** Soft light spreading from highlights (0..1). */
    val bloom: Float = 0f,
)

@Serializable
data class LookDefinition(
    val id: LookId,
    val description: String,
    val grade: GlobalGrade,
    val finish: LocalFinish,
)

/**
 * The four signature looks. Each one is a coherent set of tone, colour and finishing decisions
 * expressed in the shared pipeline (not a saturation/contrast filter). Intensity interpolates in
 * parameter space between the neutral pipeline and the look.
 *
 * Oklab hue reference: red 29°, orange 58°, yellow 105°, green 142°, aqua 195°, blue 258°.
 */
object SignatureLooks {

    val NATURAL = LookDefinition(
        id = LookId.NAT,
        description = "Natural DSLR: faithful skin, realistic white balance, balanced contrast, " +
            "gentle highlight shoulder, true greens and blues, restrained sharpening.",
        grade = GlobalGrade(
            contrast = 0.06f,
            highlights = -0.15f,
            shadows = 0.08f,
            vibrance = 0.06f,
            hsl = mapOf(
                // Phone pipelines push greens toward yellow-cyan neon; pull them back toward foliage green.
                HueBand.GREEN to HslAdjust(hueShiftDeg = 3f, saturation = -0.08f, luminance = -0.05f),
                HueBand.YELLOW to HslAdjust(saturation = -0.04f),
                // Skies: slightly deeper, not electric.
                HueBand.BLUE to HslAdjust(hueShiftDeg = -2f, saturation = -0.03f, luminance = -0.06f),
                HueBand.AQUA to HslAdjust(saturation = -0.05f),
            ),
            highlightRolloff = 0.35f,
            skinProtection = 0.9f,
            highlightDesaturation = 0.35f,
        ),
        finish = LocalFinish(sharpenAmount = 0.15f, sharpenRadius = 0.8f, noiseReduction = 0.1f),
    )

    val CINEMATIC = LookDefinition(
        id = LookId.CIN,
        description = "Cinematic: film-style S-curve with soft shoulder, rich lifted-toe shadows, " +
            "warm/cool colour separation that keeps skin natural.",
        grade = GlobalGrade(
            contrast = 0.22f,
            highlights = -0.35f,
            shadows = -0.05f,
            blacks = -0.1f,
            saturation = -0.08f,
            vibrance = 0.05f,
            hsl = mapOf(
                HueBand.GREEN to HslAdjust(hueShiftDeg = 18f, saturation = -0.25f, luminance = -0.08f),
                HueBand.YELLOW to HslAdjust(hueShiftDeg = -6f, saturation = -0.15f),
                HueBand.AQUA to HslAdjust(hueShiftDeg = 6f, saturation = 0.08f, luminance = -0.06f),
                HueBand.BLUE to HslAdjust(hueShiftDeg = -10f, saturation = -0.05f, luminance = -0.1f),
                HueBand.ORANGE to HslAdjust(saturation = 0.05f),
                HueBand.MAGENTA to HslAdjust(saturation = -0.2f),
                HueBand.PURPLE to HslAdjust(saturation = -0.2f),
            ),
            // Teal shadows, warm highlights.
            shadowsWheel = GradeWheel(hueDeg = 215f, strength = 0.55f),
            highlightsWheel = GradeWheel(hueDeg = 65f, strength = 0.35f),
            midtonesWheel = GradeWheel(hueDeg = 60f, strength = 0.08f),
            gradeBalance = -0.1f,
            highlightRolloff = 0.75f,
            blackLift = 0.035f,
            skinProtection = 0.95f,
            highlightDesaturation = 0.5f,
        ),
        finish = LocalFinish(clarity = -0.05f, sharpenAmount = 0.08f, grain = 0.12f, grainSize = 1.3f, vignette = 0.18f, noiseReduction = 0.15f),
    )

    val VIBRANT = LookDefinition(
        id = LookId.VIB,
        description = "Vibrant Professional: rich but controlled colour, strong separation between " +
            "hue families, crisp clarity, skin held natural.",
        grade = GlobalGrade(
            contrast = 0.15f,
            highlights = -0.2f,
            shadows = 0.12f,
            whites = 0.08f,
            vibrance = 0.3f,
            saturation = 0.06f,
            hsl = mapOf(
                HueBand.BLUE to HslAdjust(hueShiftDeg = -3f, saturation = 0.12f, luminance = -0.1f),
                HueBand.AQUA to HslAdjust(saturation = 0.1f),
                HueBand.GREEN to HslAdjust(hueShiftDeg = 4f, saturation = 0.05f),
                HueBand.YELLOW to HslAdjust(saturation = 0.05f, luminance = 0.04f),
                HueBand.RED to HslAdjust(saturation = 0.05f),
                HueBand.MAGENTA to HslAdjust(saturation = 0.05f),
            ),
            highlightRolloff = 0.4f,
            skinProtection = 0.9f,
            highlightDesaturation = 0.25f,
        ),
        finish = LocalFinish(clarity = 0.18f, texture = 0.1f, sharpenAmount = 0.25f, sharpenRadius = 1f, noiseReduction = 0.1f),
    )

    val LUXURY = LookDefinition(
        id = LookId.LUX,
        description = "Luxury Editorial: refined low-contrast tonality, creamy highlights, elegant " +
            "muted palette with deep blues and greens, warm-neutral blacks, true skin texture.",
        // Tuned on an S25 backlit window portrait (2026-12-17): the earlier matte curve (blacks lifted to
        // 8%, whites capped at 92%, extra shadow lift and negative clarity) washed out photos that were
        // already flat from window glare. Blacks now stay near black and whites reach ~97%.
        grade = GlobalGrade(
            contrast = 0.04f,
            highlights = -0.2f,
            shadows = 0.06f,
            whites = -0.05f,
            saturation = -0.14f,
            vibrance = 0.08f,
            temperature = 4f,
            hsl = mapOf(
                HueBand.GREEN to HslAdjust(hueShiftDeg = 10f, saturation = -0.3f, luminance = -0.12f),
                HueBand.BLUE to HslAdjust(hueShiftDeg = -6f, saturation = -0.1f, luminance = -0.14f),
                HueBand.AQUA to HslAdjust(saturation = -0.2f, luminance = -0.08f),
                HueBand.YELLOW to HslAdjust(saturation = -0.2f),
                HueBand.ORANGE to HslAdjust(luminance = 0.04f),
                HueBand.RED to HslAdjust(saturation = -0.05f),
                HueBand.MAGENTA to HslAdjust(saturation = -0.25f),
            ),
            highlightsWheel = GradeWheel(hueDeg = 75f, strength = 0.18f, luminance = 0.05f),
            shadowsWheel = GradeWheel(hueDeg = 50f, strength = 0.12f),
            highlightRolloff = 0.5f,
            blackLift = 0.008f,
            skinProtection = 1f,
            highlightDesaturation = 0.4f,
        ),
        finish = LocalFinish(clarity = 0f, texture = 0.05f, sharpenAmount = 0.1f, vignette = 0.1f, noiseReduction = 0.12f),
    )

    val STANDARD = LookDefinition(LookId.NONE, "Unmodified camera rendering.", GlobalGrade.NEUTRAL, LocalFinish())

    val all: List<LookDefinition> = listOf(NATURAL, CINEMATIC, VIBRANT, LUXURY)

    /** Signature looks followed by the film-inspired looks. */
    val everything: List<LookDefinition> get() = all + FilmLooks.all

    fun of(id: LookId): LookDefinition = when (id) {
        LookId.NONE -> STANDARD
        LookId.NAT -> NATURAL
        LookId.CIN -> CINEMATIC
        LookId.VIB -> VIBRANT
        LookId.LUX -> LUXURY
        else -> FilmLooks.of(id)
    }

    /** Grade at a given intensity (0 = neutral, 1 = full look, up to 1.5 for exaggerated). */
    fun gradeAt(id: LookId, intensity: Float): GlobalGrade =
        GlobalGrade.lerp(GlobalGrade.NEUTRAL, of(id).grade, intensity.coerceIn(0f, 1.5f))

    fun finishAt(id: LookId, intensity: Float): LocalFinish {
        val f = of(id).finish
        val t = intensity.coerceIn(0f, 1.5f)
        return LocalFinish(
            clarity = f.clarity * t, texture = f.texture * t, sharpenAmount = f.sharpenAmount * t,
            sharpenRadius = f.sharpenRadius, grain = f.grain * t, grainSize = f.grainSize,
            vignette = f.vignette * t, noiseReduction = f.noiseReduction * t,
            halation = f.halation * t, bloom = f.bloom * t,
        )
    }
}
