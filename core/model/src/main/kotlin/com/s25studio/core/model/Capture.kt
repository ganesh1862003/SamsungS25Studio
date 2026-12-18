package com.s25studio.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ImageFormat(val label: String) {
    JPEG("JPEG"),
    JPEG_MAX("JPEG Max quality"),
    ULTRA_HDR("Ultra HDR JPEG"),
    RAW_DNG("RAW (DNG)"),
    RAW_PLUS_JPEG("RAW + JPEG");

    val needsRaw: Boolean get() = this == RAW_DNG || this == RAW_PLUS_JPEG
}

@Serializable
enum class MeteringMode(val label: String) { MATRIX("Matrix"), CENTER_WEIGHTED("Center-weighted"), SPOT("Spot") }

@Serializable
sealed interface WhiteBalance {
    @Serializable @SerialName("auto") data object Auto : WhiteBalance
    @Serializable @SerialName("preset") data class Preset(val mode: AwbMode) : WhiteBalance
    /** Manual colour temperature, applied through COLOR_CORRECTION_GAINS when supported. */
    @Serializable @SerialName("kelvin") data class Kelvin(val kelvin: Int, val tint: Int = 0) : WhiteBalance
}

@Serializable
sealed interface FocusStrategy {
    @Serializable @SerialName("continuous") data object Continuous : FocusStrategy
    @Serializable @SerialName("single") data object Single : FocusStrategy
    @Serializable @SerialName("tracking") data object SubjectTracking : FocusStrategy
    @Serializable @SerialName("manual") data class Manual(val diopters: Float) : FocusStrategy
    @Serializable @SerialName("hyperfocal") data object Hyperfocal : FocusStrategy
    @Serializable @SerialName("infinity") data object Infinity : FocusStrategy
}

@Serializable
enum class DriveMode { SINGLE, BURST, TIMER, BRACKET, INTERVAL, LONG_EXPOSURE_STACK, NIGHT_STACK, HDR_STACK }

@Serializable
enum class GridType { NONE, THIRDS, GOLDEN, SQUARE, DIAGONAL, CENTER_CROSS }

@Serializable
enum class LookId(val code: String, val title: String, val film: Boolean = false) {
    NONE("STD", "Standard"),
    NAT("NAT", "Natural DSLR"),
    CIN("CIN", "Cinematic"),
    VIB("VIB", "Vibrant Professional"),
    LUX("LUX", "Luxury Editorial"),
    // Film-inspired looks (own names; they evoke a kind of film, they do not copy a product).
    FILM_PORTRAIT("P400", "Warm Portrait 400", film = true),
    FILM_GOLD("G200", "Golden Hour 200", film = true),
    FILM_SLIDE("S100", "Cool Slide 100", film = true),
    FILM_STREET("C800", "Night Street 800", film = true),
    FILM_INSTANT("I600", "Faded Instant", film = true),
    FILM_MONO("M400", "Classic Mono 400", film = true),
    ;

    companion object {
        val signature: List<LookId> get() = entries.filter { it != NONE && !it.film }
        val filmLooks: List<LookId> get() = entries.filter { it.film }
    }
}

/**
 * Requested capture settings. Null means "let the camera decide" (auto).
 * Values are always clamped against [LensInfo] before being sent to the HAL.
 */
@Serializable
data class CaptureSettings(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    val exposureCompensationEv: Float = 0f,
    val whiteBalance: WhiteBalance = WhiteBalance.Auto,
    val focus: FocusStrategy = FocusStrategy.Continuous,
    val metering: MeteringMode = MeteringMode.MATRIX,
    val zoomRatio: Float = 1f,
    val format: ImageFormat = ImageFormat.JPEG,
    val jpegQuality: Int = 95,
    val drive: DriveMode = DriveMode.SINGLE,
    val burstCount: Int = 10,
    val timerSeconds: Int = 0,
    val bracketEvs: List<Float> = listOf(-2f, 0f, 2f),
    val intervalSeconds: Int = 5,
    val intervalCount: Int = 20,
    val stackFrames: Int = 8,
    val look: LookId = LookId.NAT,
    val lookIntensity: Float = 1f,
    val flash: Boolean = false,
    val stabilization: Boolean = true,
    val noiseReductionHighQuality: Boolean = true,
) {
    val isManualExposure: Boolean get() = iso != null && shutterNs != null
}

/** Which settings the user has explicitly locked. Smart Director never overrides these silently. */
@Serializable
data class ManualLocks(
    val iso: Boolean = false,
    val shutter: Boolean = false,
    val ev: Boolean = false,
    val whiteBalance: Boolean = false,
    val focus: Boolean = false,
    val format: Boolean = false,
    val lens: Boolean = false,
    val look: Boolean = false,
    val metering: Boolean = false,
) {
    val any: Boolean get() = iso || shutter || ev || whiteBalance || focus || format || lens || look || metering
}

object ShutterFormat {
    /** Human-readable shutter, e.g. "1/250", "0.5\"", "4\"". */
    fun format(ns: Long): String {
        val s = ns / 1e9
        return if (s >= 0.3) {
            val r = if (s >= 10) "%.0f".format(s) else "%.1f".format(s).removeSuffix(".0")
            "$r\""
        } else {
            "1/${(1.0 / s).let { kotlin.math.round(it).toLong() }}"
        }
    }
}
