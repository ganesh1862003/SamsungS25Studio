package com.s25studio.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SubjectType(val label: String) {
    PERSON("Person"), GROUP("Group of people"), FOOD("Food"), DRINK("Drink"), PRODUCT("Product / object"),
    ANIMAL("Animal"), PET("Pet"), BIRD("Bird"), BUILDING("Architecture"), INTERIOR("Interior"),
    LANDSCAPE("Landscape"), CITYSCAPE("Cityscape"), SKY("Sky"), NIGHT_SKY("Night sky"), PLANT("Plant / flower"),
    VEHICLE("Vehicle"), SPORT("Sport / action"), TEXT_DOCUMENT("Document / text"), STREET("Street scene"),
    WATER("Water / beach"), SNOW("Snow"), FIREWORKS("Fireworks"), EVENT("Event / celebration"),
    /** A cinema screen, TV or monitor showing a picture: its people are not in the room, and the picture moves. */
    SCREEN("Screen / projection"), GENERAL("General");
}

@Serializable
enum class LightingProfile(val label: String) {
    BRIGHT_SUN("Bright sunlight"), GOLDEN_HOUR("Golden hour"), BLUE_HOUR("Blue hour"), SHADE("Open shade"),
    OVERCAST("Overcast"), INDOOR_WARM("Indoor warm light"), INDOOR_COOL("Indoor cool light"),
    LOW_LIGHT("Low light"), NIGHT("Night"), BACKLIT("Backlit"), MIXED("Mixed lighting"), STUDIO("Studio / controlled");
}

@Serializable
enum class EnvironmentProfile(val label: String) { INDOOR("Indoor"), OUTDOOR("Outdoor"), STUDIO("Studio"), UNKNOWN("Unknown") }

/** A raw ML label with its confidence and the model that produced it. */
@Serializable
data class SceneLabel(val text: String, val confidence: Float, val source: String)

@Serializable
data class DetectedObject(
    val labels: List<SceneLabel>,
    /** Normalised bounding box 0..1 in the analysis frame. */
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val trackingId: Int? = null,
) {
    val area: Float get() = (right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/** Face geometry only. No identity, no embeddings, no biometric identification. */
@Serializable
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val smiling: Float? = null, val eyesOpen: Float? = null) {
    val area: Float get() = (right - left) * (bottom - top)
}

/**
 * Pixel statistics measured on the analysis frame (luma histogram, clipping, sharpness, etc.).
 * Produced by FrameStatistics in :engine:imaging from real preview data.
 */
@Serializable
data class FrameStats(
    val meanLuma: Float,
    /** 64-bin normalised luma histogram. */
    val histogram: List<Float>,
    val highlightClipFraction: Float,
    val shadowClipFraction: Float,
    val p05: Float,
    val p50: Float,
    val p95: Float,
    /** Mean gradient energy (focus/sharpness proxy, 0..1). */
    val sharpness: Float,
    /** Estimated noise sigma in flat regions (0..1 luma units). */
    val noiseSigma: Float,
    val meanR: Float, val meanG: Float, val meanB: Float,
    /** Centre-vs-surround luma ratio (>1.0 means bright surround / backlit). */
    val surroundToCenterRatio: Float,
    /** Upper-third mean luma vs lower-third (sky detection helper). */
    val topToBottomRatio: Float,
    /** Mean absolute luma difference to the previous frame (subject/scene motion). */
    val frameDifference: Float,
    /** Centre of the blown-out pixels (0..1), or -1 when nothing is blown out. */
    val brightSpotX: Float = -1f, val brightSpotY: Float = -1f,
    /** Share of the frame covered by the blown-out pixels' bounding box. */
    val brightSpotBox: Float = 0f,
    /**
     * Glow around the bright spot: share of the ring 1.5-4x its radius that is lit well above the
     * frame's median. High on a smudged lens or in haze (a soft halo around the moon or a lamp).
     */
    val glow: Float = 0f,
    /** Largest share of near-white pixels in any 8% border band: a light source at the frame edge. */
    val edgeGlare: Float = 0f,
    /** Which border that is: "left", "right", "top", "bottom", or "" when none. */
    val glareSide: String = "",
    /** Compact lights standing alone on a dark surround, blown out or not: the moon among them, if it is in view. */
    val spots: List<LightSpot> = emptyList(),
)

/** A compact light in the view: centre (0..1, upright), longest side as a share of the picture's long edge, its mean and highest brightness, and that around it.
 * [clutter]: how uneven the surround is (standard deviation): next to nothing in the sky, more among leaves and windows. */
@Serializable
data class LightSpot(val x: Float, val y: Float, val size: Float, val level: Float, val peak: Float, val around: Float, val clutter: Float = 0f)

/** Metadata reported by the camera for the current preview frame (CaptureResult). */
@Serializable
data class SensorReadout(
    val iso: Int? = null,
    val exposureNs: Long? = null,
    val focusDistanceDiopters: Float? = null,
    val lensFocalLengthMm: Float? = null,
    val apertureF: Float? = null,
    val awbCct: Int? = null,
    val sceneLux: Float? = null,
    /** What the camera reports it actually used for the frame (CaptureResult), for verification. */
    val zoomRatio: Float? = null,
    val aeOff: Boolean? = null,
    val afOff: Boolean? = null,
    val awbOff: Boolean? = null,
    /** Physical lens a logical multi-camera is currently streaming from (API 29+). */
    val activePhysicalCameraId: String? = null,
    val aeCompensationIndex: Int? = null,
    /**
     * Set when the app streams straight from one physical lens: lens id and focal length then come
     * from that lens's own frame metadata (the logical camera's "active lens" field keeps naming the
     * lens it would pick itself; the S25 says camera 5 at 3x even while camera 6 streams).
     */
    val fromPhysicalStream: Boolean = false,
    /** Physical lenses that sent their own frame metadata with this frame (empty when none did). */
    val physicalResultIds: List<String> = emptyList(),
)

/** Device motion from the gyroscope (rad/s magnitude, smoothed). */
@Serializable
data class MotionReadout(val angularVelocity: Float, val onTripod: Boolean, val rollDegrees: Float, val pitchDegrees: Float)

/**
 * Share of the frame the on-device segmentation model (SegFormer sky/water/person) assigns to each
 * region, measured on the live preview. Pixel-level, so a sky or a lake is seen even when the
 * whole-image labelers guess something else.
 */
@Serializable
data class SceneRegions(val sky: Float, val water: Float, val person: Float, val timestampMs: Long = 0L,
                        /** Share of sky in each of [GRID] x [GRID] parts of the view, row by row from the top left. Empty when not measured. */
                        val skyGrid: List<Float> = emptyList()) {
    /** Share of sky in the parts of the view around a point (0..1 across and down), or null when not measured. */
    fun skyNear(x: Float, y: Float, reach: Float = 0.1f): Float? {
        if (skyGrid.size != GRID * GRID) return null
        fun cells(at: Float) = ((at - reach) * GRID).toInt().coerceIn(0, GRID - 1)..((at + reach) * GRID).toInt().coerceIn(0, GRID - 1)
        var sum = 0f; var n = 0
        for (cy in cells(y)) for (cx in cells(x)) { sum += skyGrid[cy * GRID + cx]; n++ }
        return sum / n
    }

    companion object {
        const val GRID = 16

        /** From a class per pixel of a square view, at least [GRID] wide: 1 sky, 2 water, 3 people, anything else the rest. */
        fun of(classes: ByteArray, size: Int, timestampMs: Long = 0L): SceneRegions {
            val counts = IntArray(4); val sky = IntArray(GRID * GRID); val cells = IntArray(GRID * GRID)
            for (y in 0 until size) for (x in 0 until size) {
                val c = classes[y * size + x].toInt(); val cell = y * GRID / size * GRID + x * GRID / size
                if (c in 0..3) counts[c]++
                cells[cell]++; if (c == 1) sky[cell]++
            }
            val all = (size * size).toFloat()
            return SceneRegions(counts[1] / all, counts[2] / all, counts[3] / all, timestampMs, List(GRID * GRID) { sky[it] / cells[it].toFloat() })
        }
    }
}

/**
 * What an on-phone language model (Gemini Nano, or another local model behind the same interface)
 * said the scene is, picked from the app's own scene list. One more piece of evidence, not the decision.
 */
@Serializable
data class SceneAiHint(val subject: SubjectType, val confidence: Float, val reason: String, val model: String, val timestampMs: Long = 0L, val latencyMs: Long = 0L)

/**
 * How likely each scene is, from the app's own scene model (trained on this camera's scene list), averaged
 * over the last few preview frames. The shares add up to 1.
 */
@Serializable
data class SceneModelVote(val shares: Map<SubjectType, Float>, val timestampMs: Long = 0L)

/** Everything Smart Director knows about a moment in time. */
@Serializable
data class SceneObservation(
    val timestampMs: Long,
    val labels: List<SceneLabel> = emptyList(),
    val objects: List<DetectedObject> = emptyList(),
    val faces: List<FaceBox> = emptyList(),
    val stats: FrameStats? = null,
    val sensor: SensorReadout = SensorReadout(),
    val motion: MotionReadout? = null,
    val activeLens: LensInfo? = null,
    val zoomRatio: Float = 1f,
    /**
     * Scene EV100 metered from the live preview (settings EV corrected by measured frame
     * brightness). Preferred over the raw sensor readout, which only reflects the app's own
     * settings while manual exposure is active.
     */
    val meteredEv100: Double? = null,
    /** Pixel regions from the segmentation model, when it has run recently. */
    val regions: SceneRegions? = null,
    /** A recent answer from the on-phone language model, when one is fresh. */
    val aiHint: SceneAiHint? = null,
    /** The app's own scene model, when it has run recently. */
    val sceneModel: SceneModelVote? = null,
)
