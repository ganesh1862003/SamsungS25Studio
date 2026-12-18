package com.s25studio.core.model

import kotlin.math.abs

/**
 * How much the phone's own image processing is used for each photo.
 *
 * STOCK keeps the camera's high-quality noise reduction and sharpening (closest to the stock
 * camera). NATURAL switches them off where the camera allows it, for a clean, film-like file with
 * fine texture and visible grain. BALANCED uses the camera's light, fast processing in between.
 */
enum class ProcessingLevel(val title: String, val description: String) {
    STOCK("Stock", "Matches the stock camera: full noise reduction and sharpening."),
    BALANCED("Balanced", "Lighter noise reduction and sharpening; more natural texture."),
    NATURAL("Natural", "Noise reduction and sharpening off: finest detail, film-like grain. Noisier in low light."),
    ;

    fun next(): ProcessingLevel = entries[(ordinal + 1) % entries.size]
}

/** Camera2 mode constants (values from android.hardware.camera2.CameraMetadata). */
object Camera2Modes {
    const val NR_OFF = 0; const val NR_FAST = 1; const val NR_HIGH_QUALITY = 2; const val NR_MINIMAL = 3
    const val EDGE_OFF = 0; const val EDGE_FAST = 1; const val EDGE_HIGH_QUALITY = 2

    /**
     * The noise reduction and edge modes for [level], chosen from the modes the lens reports.
     * Null means "leave the camera's default". Every value returned is one the lens supports.
     */
    fun forLevel(level: ProcessingLevel, nrModes: Set<Int>, edgeModes: Set<Int>, highQualityNr: Boolean = true): Pair<Int?, Int?> {
        fun first(available: Set<Int>, vararg wanted: Int): Int? = wanted.firstOrNull { it in available }
        return when (level) {
            // Stock leaves sharpening to the camera, exactly as before this setting existed.
            ProcessingLevel.STOCK -> (if (highQualityNr) first(nrModes, NR_HIGH_QUALITY) else null) to null
            ProcessingLevel.BALANCED -> first(nrModes, NR_FAST, NR_MINIMAL) to first(edgeModes, EDGE_FAST)
            ProcessingLevel.NATURAL -> first(nrModes, NR_OFF, NR_MINIMAL, NR_FAST) to first(edgeModes, EDGE_OFF, EDGE_FAST)
        }
    }

    /** Light below this scene EV (about a dim living room) makes Natural visibly noisy. */
    const val NATURAL_NOISY_BELOW_EV = 6.0

    fun suggestBalanced(level: ProcessingLevel, sceneEv: Double?) = level == ProcessingLevel.NATURAL && sceneEv != null && sceneEv < NATURAL_NOISY_BELOW_EV
}

/** The line under the lens buttons that says which camera is really taking the picture. */
object LensStatus {
    /**
     * For example "Ultra-wide · 13mm · optical" or "Wide · 44mm · 2.0x crop". Uses the physical
     * camera the phone reports it is streaming from when it says so, else the zoom ratio.
     */
    fun describe(device: DeviceCapabilities, base: LensInfo, zoomRatio: Float, readout: SensorReadout?): String {
        val baseEq = base.equivalentFocalLength35mm
        if (baseEq <= 0f) return "%.1fx".format(zoomRatio)
        val members = if (base.isLogicalMultiCamera) base.physicalCameraIds.mapNotNull(device::lens).filter { it.equivalentFocalLength35mm > 0f } else emptyList()
        val reported = readout?.activePhysicalCameraId?.let { id -> members.firstOrNull { it.cameraId == id } }
        // Without a report, assume the longest lens whose native ratio is at or below the zoom.
        val physical = reported ?: members.filter { it.equivalentFocalLength35mm / baseEq <= zoomRatio + 0.05f }.maxByOrNull { it.equivalentFocalLength35mm }
        val lens = physical ?: base
        val nativeRatio = lens.equivalentFocalLength35mm / baseEq
        val crop = zoomRatio / nativeRatio
        val optical = abs(crop - 1f) < 0.08f
        val eqNow = (if (optical) lens.equivalentFocalLength35mm else baseEq * zoomRatio).toInt()
        val kind = if (optical) "optical" else "%.1fx crop".format(crop)
        return "${lens.role.label} · ${eqNow}mm · $kind"
    }
}

/** Brightens the viewfinder (never the photo) in the dark, so the user can frame. */
object PreviewBoost {
    /** Scene EV below which the preview is boosted. */
    const val START_EV = 3.0
    const val MAX_STOPS = 2.5f

    /** Extra stops for the preview at [sceneEv]; 0 in normal light. */
    fun stops(sceneEv: Double?): Float {
        if (sceneEv == null || sceneEv >= START_EV) return 0f
        return ((START_EV - sceneEv) * 0.6).toFloat().coerceIn(0f, MAX_STOPS)
    }
}
