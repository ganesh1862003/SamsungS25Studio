package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.engine.color.GlobalGrade
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Normalised rectangle 0..1 in the (rotated, straightened) image. */
@Serializable
data class NormRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val isFull get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f
    val width get() = right - left
    val height get() = bottom - top
}

@Serializable
data class Geometry(
    /** Quarter turns clockwise (0..3). */
    val quarterTurns: Int = 0,
    /** Fine straighten angle in degrees (-45..45); auto-crops to avoid empty corners. */
    val straightenDeg: Float = 0f,
    /** Keystone: -1..1. Vertical corrects converging verticals (buildings). */
    val perspectiveVertical: Float = 0f,
    val perspectiveHorizontal: Float = 0f,
    val flipHorizontal: Boolean = false,
    val crop: NormRect = NormRect(),
) {
    val isIdentity get() = quarterTurns % 4 == 0 && straightenDeg == 0f && perspectiveVertical == 0f &&
        perspectiveHorizontal == 0f && !flipHorizontal && crop.isFull
}

@Serializable
data class Detail(
    val sharpening: Float = 0f,       // 0..1
    val sharpenRadius: Float = 1f,    // px at 12 MP, scaled with image size
    val sharpenMasking: Float = 0.3f, // 0..1: restrict sharpening to edges
    val noiseReduction: Float = 0f,   // 0..1 luminance
    val colorNoiseReduction: Float = 0f,    // 0..1 chroma
    val texture: Float = 0f,          // -1..1
    val clarity: Float = 0f,          // -1..1
)

@Serializable
data class Effects(
    val dehaze: Float = 0f,          // -1..1
    val vignette: Float = 0f,        // -1..1 (negative darkens)
    val vignetteMidpoint: Float = 0.5f,
    val grain: Float = 0f,           // 0..1
    val grainSize: Float = 1f,       // 0.5..3
    val grainSeed: Int = 1337,
    /** Red-orange glow around bright edges, as on film (0..1). */
    val halation: Float = 0f,
    /** Soft light spreading out of highlights (0..1). */
    val bloom: Float = 0f,
    /** Dreamy soft glow over the whole picture (0..1). */
    val glow: Float = 0f,
)

/** Where the lens blur keeps the picture sharp. */
@Serializable
enum class FocusArea(val label: String) { SUBJECT("Subject"), ELLIPSE("Ellipse"), LINEAR("Band"), DEPTH("Depth") }

/**
 * Synthetic shallow depth of field. With [FocusArea.SUBJECT] the people stay sharp and
 * the background blurs more the farther it is behind them (when a depth map is given); the
 * other areas are a feathered ellipse or a horizontal band (tilt-shift) around [cx], [cy].
 */
@Serializable
data class LensBlur(
    val amount: Float = 0f,        // 0..1
    val transition: Float = 0.5f,  // 0..1 width of the fade between sharp and blurred
    val bokeh: Float = 0f,         // 0..1 makes bright spots bloom into discs
    val focus: FocusArea = FocusArea.SUBJECT,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    val size: Float = 0.3f,        // 0.05..0.8, radius (ellipse) or half-height (band), normalised
) { val active get() = amount > 0.001f }

/** Which part of the picture the motion blur affects. */
@Serializable
enum class BlurTarget(val label: String) { WHOLE("Whole photo"), BACKGROUND("Background"), SUBJECT("Subject") }

@Serializable
data class MotionBlur(
    val amount: Float = 0f,       // 0..1, length up to ~6% of the long edge
    val angleDeg: Float = 0f,     // 0 = horizontal
    val target: BlurTarget = BlurTarget.BACKGROUND,
) { val active get() = amount > 0.001f }

/** An imported 3D LUT (.cube) referenced by id; the app stores the file and supplies the table. */
@Serializable
data class LutRef(val id: String, val name: String, val intensity: Float = 1f)

@Serializable
sealed interface MaskShape {
    /** Linear gradient: full effect at start point, fading to none at end point. Normalised coords. */
    @Serializable @SerialName("linear")
    data class Linear(val x0: Float, val y0: Float, val x1: Float, val y1: Float) : MaskShape

    /** Elliptical radial mask with feather 0..1. */
    @Serializable @SerialName("radial")
    data class Radial(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val feather: Float = 0.5f) : MaskShape

    /** Selects pixels by luminance range (0..1) with smooth edges. */
    @Serializable @SerialName("luminance")
    data class LuminanceRange(val low: Float, val high: Float, val smoothness: Float = 0.1f) : MaskShape

    /** Selects a hue (Oklab degrees) with tolerance. */
    @Serializable @SerialName("color")
    data class ColorRange(val hueDeg: Float, val toleranceDeg: Float = 25f, val minChroma: Float = 0.03f) : MaskShape

    /** Subject segmentation mask supplied by the on-device ML segmenter. */
    @Serializable @SerialName("subject")
    data object Subject : MaskShape

    /** Inverse of subject (background). */
    @Serializable @SerialName("background")
    data object Background : MaskShape

    /** Sky: bright, blue-ish, in the upper part of the frame (heuristic, not ML). */
    @Serializable @SerialName("sky")
    data object Sky : MaskShape
}

@Serializable
data class MaskAdjustment(
    val id: String,
    val name: String,
    val shape: MaskShape,
    val invert: Boolean = false,
    val amount: Float = 1f,
    val grade: GlobalGrade = GlobalGrade.NEUTRAL,
    val clarity: Float = 0f,
    val enabled: Boolean = true,
)

/** Spot healing: replace a circular region with texture from a source offset. */
@Serializable
data class HealSpot(val x: Float, val y: Float, val radius: Float, val sourceX: Float? = null, val sourceY: Float? = null)

/**
 * Non-destructive edit recipe. The original file is never modified; this recipe is stored in the
 * library database and re-applied on demand (preview proxy) or at export (full resolution).
 */
@Serializable
data class EditRecipe(
    val version: Int = 1,
    val look: LookId = LookId.NONE,
    val lookIntensity: Float = 1f,
    /**
     * How much of the photo is digital zoom beyond the optical lens (10x on the S25 = 3.3x crop of
     * the 3x lens). The phone has already upscaled and sharpened such a crop; a look's own
     * sharpening, texture and noise reduction on top turn its detail into a painted smear.
     */
    val digitalZoom: Float = 1f,
    val grade: GlobalGrade = GlobalGrade.NEUTRAL,
    val detail: Detail = Detail(),
    val effects: Effects = Effects(),
    val geometry: Geometry = Geometry(),
    val masks: List<MaskAdjustment> = emptyList(),
    val heals: List<HealSpot> = emptyList(),
    val lensBlur: LensBlur = LensBlur(),
    val motionBlur: MotionBlur = MotionBlur(),
    val lut: LutRef? = null,
    /** Enhance tool: one-tap Enhance, Golden Hour, Foliage and face-safe Structure. */
    val enhance: EnhanceSettings = EnhanceSettings(),
    /** Portrait tool: skin smoothing, shine removal and face light. */
    val portrait: PortraitSettings = PortraitSettings(),
    /** Erase brush strokes (filled from their surroundings). */
    val erases: List<EraseStroke> = emptyList(),
    /** Relight by distance (depth model). */
    val relight: Relight = Relight(),
    /** Sky replacement (sky model). */
    val sky: SkyReplace = SkyReplace(),
    /** Cleaning and light measured from the photo itself; set for new photos, off for older and imported ones. */
    val finish: PhotoFinish = PhotoFinish(),
) {
    /** True when rendering this recipe uses the depth map. */
    val needsDepth: Boolean get() = !relight.isNeutral || (lensBlur.active && (lensBlur.focus == FocusArea.DEPTH || lensBlur.focus == FocusArea.SUBJECT))
    /** True when rendering this recipe uses the person mask. */
    val needsPerson: Boolean get() = (lensBlur.active && lensBlur.focus == FocusArea.SUBJECT) || (motionBlur.active && motionBlur.target != BlurTarget.WHOLE) ||
        !portrait.isNeutral || masks.any { it.enabled && (it.shape is MaskShape.Subject || it.shape is MaskShape.Background) }
    /** True when rendering this recipe treats faces differently: the Portrait tool, or a look that sharpens. */
    val needsFaces: Boolean get() = !portrait.isNeutral || (lensBlur.active && lensBlur.focus == FocusArea.SUBJECT) || look != LookId.NONE
    /** True when rendering this recipe uses the sky mask. */
    val needsSky: Boolean get() = sky.active || masks.any { it.enabled && it.shape is MaskShape.Sky }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; prettyPrint = false }
        fun fromJson(s: String): EditRecipe = json.decodeFromString(serializer(), s)
        val NONE = EditRecipe()
    }
}
