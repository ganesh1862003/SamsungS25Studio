package com.s25studio.engine.preset

import com.s25studio.core.model.*
import com.s25studio.engine.exposure.ExposureEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Every built-in preset, on both Galaxy S25 cameras, in the situations people actually shoot:
 * bright sun, a window behind someone, indoors, a dim room, a night street, a moving car, a moving
 * subject and a tripod at night. For each it checks what a photographer would check first:
 *
 *  - the lens and zoom exist on that camera (the front camera has one lens, at 1x);
 *  - a fixed ISO and shutter expose for the light that was metered (within 0.7 EV of the preset's
 *    intended brightness), unless the preset says why not (light too low, too bright for a slow shutter);
 *  - a handheld shutter is fast enough for the phone's movement (under ~2.6 px of shake blur).
 *
 * All problems are collected and listed together, so one run shows the whole picture.
 */
class PresetSweepTest {
    /** The S25's cameras as it reports them (SM-S931B, 2026-12-07), with each lens's real aperture. */
    private object S25 {
        private val caps = setOf(CameraCapability.BACKWARD_COMPATIBLE, CameraCapability.RAW, CameraCapability.MANUAL_SENSOR,
            CameraCapability.MANUAL_POST_PROCESSING, CameraCapability.BURST_CAPTURE, CameraCapability.READ_SENSOR_SETTINGS)
        private fun lens(id: String, facing: LensFacing, f: Float, eq: Float, n: Float, iso: Int, fastDen: Long, slowDen: Long,
                         px: Size, ois: Boolean, zoom: FloatRangeS = FloatRangeS(1f, 8f)): LensInfo {
            val diag = 43.2666f * f / eq
            return LensInfo(cameraId = id, facing = facing, focalLengthsMm = listOf(f), apertures = listOf(n),
                sensorWidthMm = diag * 0.8f, sensorHeightMm = diag * 0.6f, pixelArray = px, hardwareLevel = HardwareLevel.FULL,
                capabilities = caps, isoRange = IntRangeS(iso, 3200),
                exposureTimeRangeNs = com.s25studio.core.model.LongRange(1_000_000_000L / fastDen, 1_000_000_000L / slowDen),
                minFocusDistanceDiopters = 10f, zoomRatioRange = zoom, jpegSizes = listOf(px), rawSizes = listOf(px),
                opticalStabilization = ois, flashAvailable = facing == LensFacing.BACK)
        }
        val logical = lens("0", LensFacing.BACK, 5.4f, 22.5f, 1.8f, 25, 20059, 7, Size(4080, 3060), true, FloatRangeS(0.6f, 10f))
        val ultraWide = lens("2", LensFacing.BACK, 2.2f, 13.2f, 2.2f, 48, 20059, 7, Size(4000, 3000), false)
        val wide = lens("5", LensFacing.BACK, 5.4f, 22.5f, 1.8f, 25, 43858, 4, Size(4080, 3060), true)
        val tele = lens("6", LensFacing.BACK, 7.0f, 66.5f, 2.4f, 25, 30740, 5, Size(3648, 2736), true)
        val front = lens("1", LensFacing.FRONT, 3.3f, 25.5f, 2.2f, 43, 12400, 5, Size(4000, 3000), false)
        val device = DeviceCapabilities("samsung", "SM-S931B", 37, listOf(logical, ultraWide, wide, tele, front), "0")
    }

    private data class Situation(val name: String, val ev: Double, val light: LightingProfile, val shake: Float, val tripod: Boolean = false)

    private val situations = listOf(
        Situation("bright sun", 15.0, LightingProfile.BRIGHT_SUN, 0.03f),
        Situation("window behind a face", 10.0, LightingProfile.BACKLIT, 0.03f),
        Situation("indoors", 7.0, LightingProfile.INDOOR_WARM, 0.03f),
        Situation("dim room", 4.0, LightingProfile.LOW_LIGHT, 0.03f),
        Situation("night street", 2.0, LightingProfile.NIGHT, 0.04f),
        Situation("moving car, daylight", 10.0, LightingProfile.BRIGHT_SUN, 0.25f),
        Situation("moving car, indoor light", 7.0, LightingProfile.MIXED, 0.25f),
        Situation("walking", 9.0, LightingProfile.OVERCAST, 0.12f),
        Situation("tripod at night", 0.0, LightingProfile.NIGHT, 0.0f, tripod = true),
    )

    private val engine = PresetEngine(S25.device, ModeCompatibility(S25.device, true))

    private fun excused(notes: List<String>) = notes.any {
        it.startsWith("Light is limited") || it.startsWith("Scene too bright") || it.contains("hold still", ignoreCase = true)
    }

    @Test fun everyPresetOnBothCamerasInEverySituation() {
        val problems = mutableListOf<String>()
        var checked = 0
        for (p in PresetLibrary.all) for (facing in LensFacing.entries.filter { it != LensFacing.EXTERNAL }) for (s in situations) {
            val r = engine.resolve(p, Conditions(s.light, EnvironmentProfile.UNKNOWN, s.ev, onTripod = s.tripod, shakeRadS = s.shake, facing = facing))
            val c = r.capture
            val lens = r.lens?.lens
            val where = "${p.id} / ${facing.name.lowercase()} / ${s.name}"
            checked++
            // Lens and zoom exist on this camera.
            if (facing == LensFacing.FRONT) {
                if (lens?.facing != LensFacing.FRONT) problems += "$where: uses a back lens on the front camera"
                if (abs(c.zoomRatio - 1f) > 0.01f) problems += "$where: front camera asked for %.1fx".format(c.zoomRatio)
            } else if (c.zoomRatio !in S25.logical.zoomRatioRange.lower - 0.01f..S25.logical.zoomRatioRange.upper + 0.01f)
                problems += "$where: zoom %.1fx is outside the camera's range".format(c.zoomRatio)
            val iso = c.iso; val t = c.shutterNs
            if (iso == null || t == null || lens == null) continue
            // Brightness: the settings' EV against the metered light and the preset's intended bias.
            val bias = p.capture.evBias + (p.adaptations[s.light]?.evBiasDelta ?: 0f)
            val settingsEv = ExposureEngine.sceneEv100FromReadout(lens.apertures.first(), t, iso)
            val off = settingsEv - (s.ev - bias) // + = darker than intended
            val stacked = c.drive == DriveMode.LONG_EXPOSURE_STACK || c.drive == DriveMode.NIGHT_STACK
            if (!stacked && abs(off) > 0.7 && !excused(r.notes))
                problems += "$where: ISO $iso, ${ShutterFormat.format(t)} is %.1f EV %s than the light calls for, with no note why".format(abs(off), if (off > 0) "darker" else "brighter")
            // Motion: handheld shake blur at this shutter.
            // A preset with a minimum shutter (panning, silky water) blurs on purpose.
            val handheld = !s.tripod && !p.capture.tripod && p.capture.minShutterS == null
            if (handheld && !stacked && s.shake > 0f) {
                val blur = ExposureEngine.shakeBlurPixels(s.shake.toDouble(), t / 1e9, lens, engine.zoomOnLens(r.lens!!), 4000) / (if (lens.opticalStabilization) 4.0 else 1.0)
                if (blur > 2.6 && !excused(r.notes)) problems += "$where: ${ShutterFormat.format(t)} blurs ~%.0f px from shake".format(blur)
            }
        }
        println("Preset sweep: $checked combinations, ${problems.size} problems")
        problems.forEach { println("  $it") }
        assertTrue("${problems.size} problems in $checked combinations:\n" + problems.take(40).joinToString("\n"), problems.isEmpty())
    }
}
