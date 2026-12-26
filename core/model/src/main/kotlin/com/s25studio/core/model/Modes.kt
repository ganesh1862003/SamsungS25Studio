package com.s25studio.core.model

import kotlinx.serialization.Serializable

/** Feature a mode needs. Checked against [DeviceCapabilities] before a mode is offered. */
@Serializable
enum class Requirement(val label: String) {
    MANUAL_SENSOR("Manual ISO/shutter (MANUAL_SENSOR)"),
    RAW("RAW sensor output"),
    MANUAL_FOCUS("Manual focus distance"),
    LONG_EXPOSURE("Exposure time of at least 1 s"),
    TELEPHOTO("Telephoto lens"),
    ULTRA_WIDE("Ultra-wide lens"),
    CLOSE_FOCUS("Close-focus capable lens"),
    BURST("Sustained burst capture"),
    GYROSCOPE("Gyroscope"),
}

@Serializable
enum class ModeGroup { ESSENTIAL, PRO, GENRE, DRIVE }

@Serializable
enum class CameraMode(
    val title: String,
    val group: ModeGroup,
    val requirements: Set<Requirement> = emptySet(),
    /** Requirements that improve the mode but are not mandatory. */
    val preferred: Set<Requirement> = emptySet(),
    val defaultDrive: DriveMode = DriveMode.SINGLE,
    val blurb: String,
) {
    AUTO_SCENE("Auto Scene", ModeGroup.ESSENTIAL, blurb = "Smart Director picks settings from live scene analysis."),
    PRO_MANUAL("Pro Manual", ModeGroup.PRO, requirements = setOf(Requirement.MANUAL_SENSOR), preferred = setOf(Requirement.MANUAL_FOCUS), blurb = "Full manual ISO, shutter, focus and white balance."),
    RAW_STUDIO("RAW Studio", ModeGroup.PRO, requirements = setOf(Requirement.RAW), preferred = setOf(Requirement.MANUAL_SENSOR), blurb = "Uncompressed DNG straight from the sensor, with optional JPEG."),
    HDR("HDR", ModeGroup.ESSENTIAL, defaultDrive = DriveMode.HDR_STACK, preferred = setOf(Requirement.MANUAL_SENSOR), blurb = "Bracketed frames fused for highlight and shadow detail."),
    NIGHT("Night", ModeGroup.ESSENTIAL, defaultDrive = DriveMode.NIGHT_STACK, preferred = setOf(Requirement.MANUAL_SENSOR, Requirement.GYROSCOPE), blurb = "Aligned multi-frame stacking to cut noise in low light."),
    PORTRAIT("Portrait", ModeGroup.GENRE, preferred = setOf(Requirement.TELEPHOTO), blurb = "Blurs the background behind people as the photo is saved. Change or remove the blur later in the editor."),
    FOOD("Food", ModeGroup.GENRE, preferred = setOf(Requirement.CLOSE_FOCUS), blurb = "Warm, appetising colour and close focus."),
    PRODUCT("Product", ModeGroup.GENRE, preferred = setOf(Requirement.MANUAL_SENSOR), blurb = "Accurate colour, low ISO and even exposure for commercial shots."),
    LANDSCAPE("Landscape", ModeGroup.GENRE, preferred = setOf(Requirement.ULTRA_WIDE), blurb = "Deep focus, highlight protection and rich skies."),
    WILDLIFE("Wildlife", ModeGroup.GENRE, preferred = setOf(Requirement.TELEPHOTO, Requirement.BURST), blurb = "Telephoto reach and fast shutter."),
    BIRDS("Birds", ModeGroup.GENRE, preferred = setOf(Requirement.TELEPHOTO, Requirement.BURST), defaultDrive = DriveMode.BURST, blurb = "Maximum reach, very fast shutter, burst."),
    SPORTS("Sports & Action", ModeGroup.GENRE, preferred = setOf(Requirement.BURST, Requirement.MANUAL_SENSOR), defaultDrive = DriveMode.BURST, blurb = "Freeze motion with fast shutter and burst."),
    STREET("Street", ModeGroup.GENRE, blurb = "Zone focus and quick capture for candid moments."),
    ARCHITECTURE("Architecture", ModeGroup.GENRE, preferred = setOf(Requirement.ULTRA_WIDE, Requirement.GYROSCOPE), blurb = "Level guides and perspective correction."),
    MACRO("Macro", ModeGroup.GENRE, requirements = setOf(Requirement.CLOSE_FOCUS), preferred = setOf(Requirement.MANUAL_FOCUS), blurb = "Close focus with peaking for fine detail."),
    ASTRO("Astrophotography", ModeGroup.GENRE, requirements = setOf(Requirement.MANUAL_SENSOR), preferred = setOf(Requirement.LONG_EXPOSURE, Requirement.MANUAL_FOCUS), defaultDrive = DriveMode.LONG_EXPOSURE_STACK, blurb = "Tripod-only long exposure stacking for stars."),
    WEDDING("Wedding & Events", ModeGroup.GENRE, preferred = setOf(Requirement.TELEPHOTO), blurb = "Protect whites, natural skin, reliable exposure in mixed light."),
    FASHION("Fashion", ModeGroup.GENRE, preferred = setOf(Requirement.TELEPHOTO), blurb = "Editorial rendering with texture-preserving skin."),
    SOCIAL("Social Media", ModeGroup.GENRE, blurb = "Platform-ready framing and punchy colour."),
    PANORAMA("Panorama", ModeGroup.DRIVE, requirements = setOf(Requirement.GYROSCOPE), blurb = "Guided multi-frame capture stitched on device."),
    BURST("Burst", ModeGroup.DRIVE, defaultDrive = DriveMode.BURST, blurb = "Rapid sequence capture."),
    TIMER("Timer", ModeGroup.DRIVE, defaultDrive = DriveMode.TIMER, blurb = "Delayed capture, 2/5/10 s."),
    BRACKETING("Exposure Bracketing", ModeGroup.DRIVE, preferred = setOf(Requirement.MANUAL_SENSOR), defaultDrive = DriveMode.BRACKET, blurb = "Separate frames at stepped exposures, kept individually."),
    INTERVAL("Interval", ModeGroup.DRIVE, defaultDrive = DriveMode.INTERVAL, blurb = "Time-lapse stills at fixed intervals."),
    LONG_EXPOSURE("Long Exposure", ModeGroup.DRIVE, preferred = setOf(Requirement.LONG_EXPOSURE, Requirement.MANUAL_SENSOR), defaultDrive = DriveMode.LONG_EXPOSURE_STACK, blurb = "Native long shutter where supported, otherwise simulated by frame averaging."),
}

data class ModeAvailability(
    val mode: CameraMode,
    val available: Boolean,
    val missing: Set<Requirement>,
    val degraded: Set<Requirement>,
    val alternative: CameraMode?,
    val note: String?,
)
