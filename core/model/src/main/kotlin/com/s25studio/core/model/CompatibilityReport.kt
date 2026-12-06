package com.s25studio.core.model

/**
 * Human-readable compatibility report built only from capabilities the device reported at
 * runtime. Shown in Settings and shareable as text, so a user can see exactly what the app
 * detected and why a mode is unavailable or degraded.
 */
object CompatibilityReport {
    fun render(device: DeviceCapabilities, compat: ModeCompatibility, hasGyroscope: Boolean): String = buildString {
        appendLine("S25 Camera Studio compatibility report")
        appendLine("Device: ${device.manufacturer} ${device.model} (Android API ${device.sdkInt})")
        appendLine("Gyroscope: ${if (hasGyroscope) "yes" else "no"}")
        appendLine("Cameras reported: ${device.lenses.size}")
        appendLine()
        device.lenses.forEach { l -> appendLine(lens(l)); appendLine() }
        appendLine("Requirements")
        Requirement.entries.forEach { r -> appendLine("  ${if (compat.has(r)) "[x]" else "[ ]"} ${r.label}") }
        appendLine()
        appendLine("Modes")
        compat.evaluateAll().forEach { a ->
            val state = when { !a.available -> "UNAVAILABLE"; a.degraded.isNotEmpty() -> "REDUCED"; else -> "OK" }
            appendLine("  ${a.mode.title}: $state" + (a.note?.let { " - $it" } ?: ""))
        }
    }

    fun lens(l: LensInfo): String = buildString {
        append("Camera ${l.cameraId} · ${l.facing.name.lowercase()} · ${l.role.label}")
        if (l.isLogicalMultiCamera) append(" (logical, physical ${l.physicalCameraIds.joinToString()})")
        appendLine()
        appendLine("  Focal ${"%.2f".format(l.primaryFocalLengthMm)} mm (~${l.equivalentFocalLength35mm.toInt()} mm equiv.), f/${l.apertures.firstOrNull()?.let { "%.1f".format(it) } ?: "?"}")
        appendLine("  Hardware level ${l.hardwareLevel.name}; capabilities ${l.capabilities.joinToString { it.name }.ifEmpty { "none reported" }}")
        appendLine("  ISO ${l.isoRange?.let { "${it.lower}-${it.upper}" } ?: "auto only"}; shutter ${l.exposureTimeRangeNs?.let { "${ShutterFormat.format(it.lower)}-${ShutterFormat.format(it.upper)}" } ?: "auto only"}")
        appendLine("  Zoom ratio ${"%.2f".format(l.zoomRatioRange.lower)}x-${"%.2f".format(l.zoomRatioRange.upper)}x (digital crop beyond the optical lenses)")
        appendLine("  Largest JPEG ${l.largestJpeg?.let { "${it.width}x${it.height}" } ?: "-"}; RAW ${if (l.supportsRaw) l.largestRaw?.let { "${it.width}x${it.height}" } else "not supported"}")
        appendLine("  Manual focus ${if (l.supportsManualFocus) "yes (min ${"%.1f".format(l.minFocusDistanceDiopters)} D)" else "no"}; OIS ${if (l.opticalStabilization) "yes" else "no"}; flash ${if (l.flashAvailable) "yes" else "no"}; Ultra HDR ${if (l.supportsUltraHdr) "yes" else "no"}")
        if (l.supportedExtensions.isNotEmpty()) append("  CameraX extensions ${l.supportedExtensions.joinToString { it.name }}")
    }.trimEnd()
}
