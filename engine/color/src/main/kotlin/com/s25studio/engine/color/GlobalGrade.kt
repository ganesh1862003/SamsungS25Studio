package com.s25studio.engine.color

import kotlinx.serialization.Serializable

/** The eight hue bands used by HSL controls, with their Oklab hue centres (degrees). */
enum class HueBand(val label: String, val centerDeg: Float) {
    RED("Red", 29f), ORANGE("Orange", 58f), YELLOW("Yellow", 105f), GREEN("Green", 142f),
    AQUA("Aqua", 195f), BLUE("Blue", 258f), PURPLE("Purple", 300f), MAGENTA("Magenta", 336f),
}

@Serializable
data class HslAdjust(val hueShiftDeg: Float = 0f, val saturation: Float = 0f, val luminance: Float = 0f) {
    val isNeutral get() = hueShiftDeg == 0f && saturation == 0f && luminance == 0f
}

/** Hue (deg in Oklab) and strength (0..1) of a colour-grading wheel. */
@Serializable
data class GradeWheel(val hueDeg: Float = 0f, val strength: Float = 0f, val luminance: Float = 0f)

/**
 * Every global (per-pixel, position-independent) adjustment in one structure. Signature looks
 * and the editor's Light/Colour/Grading panels are both expressed as a GlobalGrade, so the same
 * pipeline renders the preview LUT, the editor and the final export.
 *
 * Ranges: most sliders are -1..1 with 0 = neutral.
 */
@Serializable
data class GlobalGrade(
    val exposureEv: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    /** Mired shift: +100 = much warmer, -100 = much cooler. */
    val temperature: Float = 0f,
    /** Green(-) / magenta(+) shift, -100..100. */
    val tint: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    val hsl: Map<HueBand, HslAdjust> = emptyMap(),
    val shadowsWheel: GradeWheel = GradeWheel(),
    val midtonesWheel: GradeWheel = GradeWheel(),
    val highlightsWheel: GradeWheel = GradeWheel(),
    /** Moves the split point between shadow and highlight grading, -1..1. */
    val gradeBalance: Float = 0f,
    /** Highlight shoulder softness 0..1 (film-like roll-off of bright values). */
    val highlightRolloff: Float = 0.3f,
    /** Black level lift 0..0.15 (matte / faded blacks). */
    val blackLift: Float = 0f,
    /** Protects skin hues from saturation/hue changes, 0..1. */
    val skinProtection: Float = 0.8f,
    /** Desaturates near-white highlights to avoid colourful clipping, 0..1. */
    val highlightDesaturation: Float = 0.3f,
    /** Display-space tone curve applied last (master, then R, G, B). */
    val curve: ToneCurve = ToneCurve.IDENTITY,
) {
    fun hslFor(b: HueBand) = hsl[b] ?: HslAdjust()

    companion object {
        val NEUTRAL = GlobalGrade(highlightRolloff = 0f, skinProtection = 0f, highlightDesaturation = 0f)

        /** Parameter-space interpolation: t=0 gives [a], t=1 gives [b]. */
        fun lerp(a: GlobalGrade, b: GlobalGrade, t: Float): GlobalGrade {
            fun l(x: Float, y: Float) = x + (y - x) * t
            fun w(x: GradeWheel, y: GradeWheel): GradeWheel {
                // Interpolate the wheel as a vector so hue changes smoothly.
                val ax = x.strength * kotlin.math.cos(Math.toRadians(x.hueDeg.toDouble())).toFloat()
                val ay = x.strength * kotlin.math.sin(Math.toRadians(x.hueDeg.toDouble())).toFloat()
                val bx = y.strength * kotlin.math.cos(Math.toRadians(y.hueDeg.toDouble())).toFloat()
                val by = y.strength * kotlin.math.sin(Math.toRadians(y.hueDeg.toDouble())).toFloat()
                val vx = l(ax, bx); val vy = l(ay, by)
                val s = kotlin.math.sqrt(vx * vx + vy * vy)
                val h = if (s < 1e-6f) y.hueDeg else ColorMath.hueDeg(vx, vy)
                return GradeWheel(h, s, l(x.luminance, y.luminance))
            }
            val bands = HueBand.entries.associateWith { band ->
                val x = a.hslFor(band); val y = b.hslFor(band)
                HslAdjust(l(x.hueShiftDeg, y.hueShiftDeg), l(x.saturation, y.saturation), l(x.luminance, y.luminance))
            }.filterValues { !it.isNeutral }
            return GlobalGrade(
                exposureEv = l(a.exposureEv, b.exposureEv), contrast = l(a.contrast, b.contrast),
                highlights = l(a.highlights, b.highlights), shadows = l(a.shadows, b.shadows),
                whites = l(a.whites, b.whites), blacks = l(a.blacks, b.blacks),
                temperature = l(a.temperature, b.temperature), tint = l(a.tint, b.tint),
                vibrance = l(a.vibrance, b.vibrance), saturation = l(a.saturation, b.saturation),
                hsl = bands,
                shadowsWheel = w(a.shadowsWheel, b.shadowsWheel), midtonesWheel = w(a.midtonesWheel, b.midtonesWheel),
                highlightsWheel = w(a.highlightsWheel, b.highlightsWheel),
                gradeBalance = l(a.gradeBalance, b.gradeBalance), highlightRolloff = l(a.highlightRolloff, b.highlightRolloff),
                blackLift = l(a.blackLift, b.blackLift), skinProtection = l(a.skinProtection, b.skinProtection),
                highlightDesaturation = l(a.highlightDesaturation, b.highlightDesaturation),
                curve = ToneCurve.lerp(a.curve, b.curve, t),
            )
        }

        /**
         * Compose two grades additively (e.g. a look followed by user edits). Additive composition of
         * slider values is how the editor stacks a look underneath manual adjustments.
         */
        fun stack(base: GlobalGrade, top: GlobalGrade): GlobalGrade {
            val bands = HueBand.entries.associateWith { band ->
                val x = base.hslFor(band); val y = top.hslFor(band)
                HslAdjust(x.hueShiftDeg + y.hueShiftDeg, (x.saturation + y.saturation).coerceIn(-1f, 1f), (x.luminance + y.luminance).coerceIn(-1f, 1f))
            }.filterValues { !it.isNeutral }
            fun pick(a: GradeWheel, b: GradeWheel) = if (b.strength > 0f || b.luminance != 0f) b else a
            return GlobalGrade(
                exposureEv = base.exposureEv + top.exposureEv,
                contrast = (base.contrast + top.contrast).coerceIn(-1f, 1f),
                highlights = (base.highlights + top.highlights).coerceIn(-1f, 1f),
                shadows = (base.shadows + top.shadows).coerceIn(-1f, 1f),
                whites = (base.whites + top.whites).coerceIn(-1f, 1f),
                blacks = (base.blacks + top.blacks).coerceIn(-1f, 1f),
                temperature = base.temperature + top.temperature,
                tint = base.tint + top.tint,
                vibrance = (base.vibrance + top.vibrance).coerceIn(-1f, 1f),
                saturation = (base.saturation + top.saturation).coerceIn(-1f, 1f),
                hsl = bands,
                shadowsWheel = pick(base.shadowsWheel, top.shadowsWheel),
                midtonesWheel = pick(base.midtonesWheel, top.midtonesWheel),
                highlightsWheel = pick(base.highlightsWheel, top.highlightsWheel),
                gradeBalance = (base.gradeBalance + top.gradeBalance).coerceIn(-1f, 1f),
                highlightRolloff = maxOf(base.highlightRolloff, top.highlightRolloff),
                blackLift = (base.blackLift + top.blackLift).coerceIn(0f, 0.15f),
                skinProtection = maxOf(base.skinProtection, top.skinProtection),
                highlightDesaturation = maxOf(base.highlightDesaturation, top.highlightDesaturation),
                curve = ToneCurve.compose(base.curve, top.curve),
            )
        }
    }
}
