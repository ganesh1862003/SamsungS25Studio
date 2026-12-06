package com.s25studio.engine.preset

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.EnvironmentProfile
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LensRole
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.LookId
import com.s25studio.core.model.MeteringMode
import com.s25studio.core.model.Requirement
import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.imaging.Detail
import com.s25studio.engine.imaging.Effects
import com.s25studio.engine.imaging.ExportOptions
import kotlinx.serialization.Serializable

@Serializable
enum class PresetCategory(val title: String) {
    PORTRAIT("Portrait & People"),
    WEDDING("Wedding & Events"),
    FASHION("Fashion & Beauty"),
    FOOD("Food & Beverage"),
    PRODUCT("Product & Commercial"),
    TRAVEL_LANDSCAPE("Travel & Landscape"),
    WILDLIFE("Wildlife & Nature"),
    SPORTS("Sports & Action"),
    STREET("Street & Documentary"),
    ARCHITECTURE("Architecture & Interiors"),
    NIGHT_ASTRO("Night & Astrophotography"),
    MACRO_CREATIVE("Macro & Creative"),
}

@Serializable
data class LensRecommendation(
    val role: LensRole = LensRole.WIDE,
    /** Preferred 35mm-equivalent focal range; resolved to a lens + zoom ratio at runtime. */
    val minEquivMm: Float = 24f,
    val maxEquivMm: Float = 28f,
    val rationale: String = "",
)

/**
 * Capture intent: policies rather than fixed numbers, so the Exposure Engine can produce real
 * values for the current light and the actual lens limits.
 */
@Serializable
data class CapturePolicy(
    /** Longest acceptable shutter for the subject (s); null = no motion constraint. */
    val maxShutterS: Double? = null,
    /** Shutter floor for deliberate blur (e.g. panning, water), seconds. */
    val minShutterS: Double? = null,
    val maxIso: Int = 1600,
    val evBias: Float = 0f,
    /** Null = auto white balance. */
    val whiteBalanceK: Int? = null,
    val focus: FocusStrategy = FocusStrategy.Continuous,
    val metering: MeteringMode = MeteringMode.MATRIX,
    val format: ImageFormat = ImageFormat.JPEG_MAX,
    val drive: DriveMode = DriveMode.SINGLE,
    val tripod: Boolean = false,
    val flash: Boolean = false,
)

/** Development (post-capture) instructions: what the editor applies by default. */
@Serializable
data class Development(
    val grade: GlobalGrade = GlobalGrade.NEUTRAL,
    val detail: Detail = Detail(),
    val effects: Effects = Effects(),
    val notes: String = "",
)

@Serializable
data class OutputRecommendation(
    val export: ExportOptions = ExportOptions(),
    val notes: String = "",
)

/**
 * How the preset changes under a lighting condition. All fields are deltas or overrides applied on
 * top of the preset's base values.
 */
@Serializable
data class Adaptation(
    val evBiasDelta: Float = 0f,
    val whiteBalanceK: Int? = null,
    val maxIsoOverride: Int? = null,
    val lookIntensityScale: Float = 1f,
    val lookOverride: LookId? = null,
    val gradeDelta: GlobalGrade = GlobalGrade.NEUTRAL,
    val meteringOverride: MeteringMode? = null,
    val driveOverride: DriveMode? = null,
    val modeOverride: CameraMode? = null,
    val advice: String = "",
)

@Serializable
data class Preset(
    val id: String,
    val name: String,
    val category: PresetCategory,
    val subject: SubjectType,
    val lighting: LightingProfile,
    val environment: EnvironmentProfile,
    val mode: CameraMode,
    val lens: LensRecommendation,
    val capture: CapturePolicy,
    val look: LookId,
    val lookIntensity: Float = 1f,
    /** Colour profile: grade layered on top of the look. */
    val colour: GlobalGrade = GlobalGrade.NEUTRAL,
    val development: Development = Development(),
    val output: OutputRecommendation = OutputRecommendation(),
    /** Overall strength of the preset's creative decisions (0..1.5). */
    val intensity: Float = 1f,
    val requirements: Set<Requirement> = emptySet(),
    val adaptations: Map<LightingProfile, Adaptation> = emptyMap(),
    val description: String = "",
    val tags: List<String> = emptyList(),
    // ---- user library metadata ----
    val builtIn: Boolean = true,
    val favourite: Boolean = false,
    val parentId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** Portable bundle for import/export. */
@Serializable
data class PresetBundle(val schema: Int = SCHEMA_VERSION, val app: String = "S25 Camera Studio", val presets: List<Preset>) {
    companion object { const val SCHEMA_VERSION = 1 }
}
