package com.s25studio.core.model

/**
 * Compatibility Manager logic: decides which modes can run on the current device and,
 * when a mode cannot, which supported mode is the closest alternative.
 */
class ModeCompatibility(
    private val device: DeviceCapabilities,
    private val hasGyroscope: Boolean,
) {
    private val back = device.backLenses

    fun has(req: Requirement): Boolean = when (req) {
        Requirement.MANUAL_SENSOR -> back.any { it.supportsManualSensor }
        Requirement.RAW -> back.any { it.supportsRaw }
        Requirement.MANUAL_FOCUS -> back.any { it.supportsManualFocus }
        Requirement.LONG_EXPOSURE -> back.any { (it.maxExposureNs ?: 0L) >= 1_000_000_000L }
        Requirement.TELEPHOTO -> back.any { it.role == LensRole.TELEPHOTO } ||
            back.any { it.zoomRatioRange.upper >= 2.5f }
        Requirement.ULTRA_WIDE -> back.any { it.role == LensRole.ULTRA_WIDE } ||
            back.any { it.zoomRatioRange.lower < 0.9f }
        // Any lens that focuses closer than 10 cm (10 diopters).
        Requirement.CLOSE_FOCUS -> back.any { it.minFocusDistanceDiopters >= 10f }
        Requirement.BURST -> back.any { it.supportsBurst }
        Requirement.GYROSCOPE -> hasGyroscope
    }

    fun evaluate(mode: CameraMode): ModeAvailability {
        val missing = mode.requirements.filterNot(::has).toSet()
        val degraded = mode.preferred.filterNot(::has).toSet()
        val available = missing.isEmpty()
        val alt = if (available) null else alternativeFor(mode)
        val note = when {
            !available -> "Needs ${missing.joinToString { it.label }}. " +
                (alt?.let { "Closest supported option: ${it.title}." } ?: "")
            mode == CameraMode.LONG_EXPOSURE && Requirement.LONG_EXPOSURE in degraded ->
                "Sensor exposure is limited to ${longestShutterLabel()}; " +
                    "longer exposures are simulated by averaging frames."
            degraded.isNotEmpty() -> "Works with reduced capability: missing ${degraded.joinToString { it.label }}."
            else -> null
        }
        return ModeAvailability(mode, available, missing, degraded, alt, note)
    }

    /** Longest shutter of the camera the app binds by default (the logical camera on multi-camera phones). */
    private fun longestShutterLabel(): String {
        val main = device.defaultBackCameraId?.let(device::lens)?.maxExposureNs
        val any = back.mapNotNull { it.maxExposureNs }.maxOrNull()
        return (main ?: any)?.let { ShutterFormat.format(it) } ?: "short times"
    }

    fun evaluateAll(): List<ModeAvailability> = CameraMode.entries.map(::evaluate)

    private fun alternativeFor(mode: CameraMode): CameraMode? {
        val chain = when (mode) {
            CameraMode.PRO_MANUAL -> listOf(CameraMode.AUTO_SCENE)
            CameraMode.RAW_STUDIO -> listOf(CameraMode.PRO_MANUAL, CameraMode.AUTO_SCENE)
            CameraMode.ASTRO -> listOf(CameraMode.NIGHT)
            CameraMode.MACRO -> listOf(CameraMode.FOOD, CameraMode.AUTO_SCENE)
            CameraMode.PANORAMA -> listOf(CameraMode.LANDSCAPE)
            CameraMode.LONG_EXPOSURE -> listOf(CameraMode.NIGHT)
            else -> listOf(CameraMode.AUTO_SCENE)
        }
        return chain.firstOrNull { evaluateRequirementsOnly(it) }
    }

    private fun evaluateRequirementsOnly(mode: CameraMode) = mode.requirements.all(::has)
}
