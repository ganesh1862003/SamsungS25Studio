package com.s25studio.engine.preset

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LightingProfile.*
import com.s25studio.core.model.LookId
import com.s25studio.core.model.MeteringMode
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.GradeWheel

/**
 * Category-level lighting adaptations. Every preset inherits its category's table and may override
 * individual entries. This is what makes presets adaptive: the same "Classic Portrait" behaves
 * differently in harsh sun, golden hour, shade, tungsten, low light, backlight or mixed light.
 */
object Adaptations {
    private val g = GlobalGrade.NEUTRAL

    /** Shared baseline: physically motivated corrections that apply to any genre. */
    private val base: Map<LightingProfile, Adaptation> = mapOf(
        BRIGHT_SUN to Adaptation(evBiasDelta = -0.3f, gradeDelta = g.copy(highlights = -0.25f, shadows = 0.15f),
            advice = "Hard light: protect highlights and open shadows."),
        GOLDEN_HOUR to Adaptation(gradeDelta = g.copy(highlights = -0.1f), lookIntensityScale = 0.9f,
            advice = "Golden hour: keep the warmth, avoid over-correcting white balance."),
        BLUE_HOUR to Adaptation(maxIsoOverride = 1600, gradeDelta = g.copy(shadows = 0.1f),
            advice = "Blue hour: keep the cool ambient tone; brace the phone."),
        SHADE to Adaptation(whiteBalanceK = 7000, gradeDelta = g.copy(temperature = 6f),
            advice = "Open shade is blue: warm the white balance slightly."),
        OVERCAST to Adaptation(gradeDelta = g.copy(contrast = 0.08f, vibrance = 0.08f),
            advice = "Soft overcast light: add a little contrast and colour."),
        INDOOR_WARM to Adaptation(whiteBalanceK = 3200, maxIsoOverride = 1600, gradeDelta = g.copy(temperature = -4f),
            advice = "Tungsten light: neutralise most of the orange, keep a hint of warmth."),
        INDOOR_COOL to Adaptation(whiteBalanceK = 4300, gradeDelta = g.copy(tint = 4f),
            advice = "Fluorescent/LED light: correct the green tint."),
        LOW_LIGHT to Adaptation(maxIsoOverride = 3200, evBiasDelta = -0.3f, gradeDelta = g.copy(shadows = 0.1f, blacks = -0.05f),
            advice = "Low light: hold the phone steady; noise reduction raised."),
        NIGHT to Adaptation(maxIsoOverride = 3200, evBiasDelta = -0.7f, driveOverride = DriveMode.NIGHT_STACK,
            gradeDelta = g.copy(highlights = -0.3f, blacks = -0.1f), advice = "Night: multi-frame stacking recommended; keep lights from clipping."),
        BACKLIT to Adaptation(evBiasDelta = 0.7f, meteringOverride = MeteringMode.SPOT,
            gradeDelta = g.copy(shadows = 0.3f, highlights = -0.35f), advice = "Backlit: meter on the subject, lift shadows, consider HDR."),
        MIXED to Adaptation(gradeDelta = g.copy(saturation = -0.05f), advice = "Mixed light sources: white balance on the main subject."),
        STUDIO to Adaptation(maxIsoOverride = 200, advice = "Controlled light: lowest ISO for maximum detail."),
    )

    private val portraitLike: Map<LightingProfile, Adaptation> = mapOf(
        BRIGHT_SUN to Adaptation(evBiasDelta = -0.3f, meteringOverride = MeteringMode.CENTER_WEIGHTED, lookIntensityScale = 0.85f,
            gradeDelta = g.copy(highlights = -0.35f, shadows = 0.25f, contrast = -0.08f),
            advice = "Harsh sun on faces: open the shade side, soften contrast; move subject into shade if possible."),
        GOLDEN_HOUR to Adaptation(evBiasDelta = 0.3f, lookIntensityScale = 1.0f,
            gradeDelta = g.copy(highlightsWheel = GradeWheel(65f, 0.2f), highlights = -0.15f),
            advice = "Golden hour: expose for skin, let the rim light glow."),
        SHADE to Adaptation(whiteBalanceK = 6800, evBiasDelta = 0.3f, gradeDelta = g.copy(temperature = 8f),
            advice = "Shade: flattering light, warm it back to natural skin."),
        INDOOR_WARM to Adaptation(whiteBalanceK = 3300, maxIsoOverride = 1600, gradeDelta = g.copy(temperature = -3f, skinProtection = 1f),
            advice = "Indoor tungsten: neutral skin, keep ambient warmth."),
        LOW_LIGHT to Adaptation(maxIsoOverride = 3200, evBiasDelta = 0f, lookOverride = LookId.NAT,
            gradeDelta = g.copy(shadows = 0.15f), advice = "Low light portrait: use the main lens (widest aperture), keep subject still."),
        NIGHT to Adaptation(maxIsoOverride = 3200, driveOverride = DriveMode.NIGHT_STACK, lookOverride = LookId.NAT,
            gradeDelta = g.copy(shadows = 0.15f, highlights = -0.2f), advice = "Portrait at night: several frames are merged; ask them to keep still."),
        BACKLIT to Adaptation(evBiasDelta = 1.0f, meteringOverride = MeteringMode.SPOT, modeOverride = CameraMode.HDR,
            gradeDelta = g.copy(shadows = 0.35f, highlights = -0.4f), advice = "Backlit portrait: spot-meter the face; HDR keeps the sky."),
        MIXED to Adaptation(lookOverride = LookId.NAT, gradeDelta = g.copy(saturation = -0.08f),
            advice = "Mixed light on skin: white balance on the face, reduce saturation to hide colour casts."),
    )

    private val foodProduct: Map<LightingProfile, Adaptation> = mapOf(
        INDOOR_WARM to Adaptation(whiteBalanceK = 3400, gradeDelta = g.copy(temperature = 2f), advice = "Keep food warm but whites neutral."),
        INDOOR_COOL to Adaptation(whiteBalanceK = 4500, gradeDelta = g.copy(temperature = 6f, tint = 4f), advice = "Cool light makes food look stale: warm it."),
        LOW_LIGHT to Adaptation(maxIsoOverride = 1600, evBiasDelta = 0.3f, advice = "Dim restaurant: brace on the table, move to window light if possible."),
        // The general night setting darkens by 0.7 EV to keep lamps in the picture from burning out. A plate has none (S25, 29 Dec).
        NIGHT to Adaptation(maxIsoOverride = 3200, driveOverride = DriveMode.NIGHT_STACK, gradeDelta = g.copy(shadows = 0.1f),
            advice = "Very dark: several frames are merged and brightened; rest your hands on the table."),
        BRIGHT_SUN to Adaptation(evBiasDelta = -0.3f, gradeDelta = g.copy(highlights = -0.4f), advice = "Direct sun on food: protect specular highlights."),
    )

    private val actionLike: Map<LightingProfile, Adaptation> = mapOf(
        LOW_LIGHT to Adaptation(maxIsoOverride = 6400, advice = "Low light action: higher ISO accepted to freeze motion."),
        INDOOR_WARM to Adaptation(maxIsoOverride = 6400, whiteBalanceK = 3600, advice = "Indoor sports: fast shutter beats low noise."),
        NIGHT to Adaptation(maxIsoOverride = 6400, driveOverride = DriveMode.BURST, advice = "Night action: stacking would ghost; burst at high ISO instead."),
    )

    private val landscapeLike: Map<LightingProfile, Adaptation> = mapOf(
        BRIGHT_SUN to Adaptation(evBiasDelta = -0.3f, gradeDelta = g.copy(highlights = -0.4f, shadows = 0.2f, vibrance = 0.05f),
            advice = "Midday: protect the sky, consider HDR or a polarising angle."),
        GOLDEN_HOUR to Adaptation(evBiasDelta = -0.3f, lookIntensityScale = 1.1f, gradeDelta = g.copy(highlights = -0.25f, vibrance = 0.1f),
            advice = "Golden hour: expose for the sky glow."),
        BLUE_HOUR to Adaptation(driveOverride = DriveMode.NIGHT_STACK, gradeDelta = g.copy(shadows = 0.15f),
            advice = "Blue hour: stack frames or use a tripod."),
        BACKLIT to Adaptation(modeOverride = CameraMode.HDR, gradeDelta = g.copy(highlights = -0.5f, shadows = 0.35f),
            advice = "Shooting into the sun: HDR bracketing recommended."),
        OVERCAST to Adaptation(gradeDelta = g.copy(contrast = 0.12f, vibrance = 0.12f, highlights = -0.2f),
            advice = "Flat light: add contrast; exclude the white sky from the frame."),
    )

    fun forCategory(cat: PresetCategory): Map<LightingProfile, Adaptation> {
        val specific = when (cat) {
            PresetCategory.PORTRAIT, PresetCategory.WEDDING, PresetCategory.FASHION -> portraitLike
            PresetCategory.FOOD, PresetCategory.PRODUCT, PresetCategory.MACRO_CREATIVE -> foodProduct
            PresetCategory.SPORTS, PresetCategory.WILDLIFE -> actionLike
            PresetCategory.TRAVEL_LANDSCAPE, PresetCategory.ARCHITECTURE -> landscapeLike
            PresetCategory.STREET, PresetCategory.NIGHT_ASTRO -> emptyMap()
        }
        return base + specific
    }
}
