package com.s25studio.engine.preset

import com.s25studio.core.model.*
import com.s25studio.engine.exposure.ExposureEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Every built-in preset in every meaningful combination of the things that change a photo:
 *
 *  - camera: back and front;
 *  - zoom the person is shooting at: 0.6x, 1x, 2x, 3x, 5x and 10x on the back, 1x on the front;
 *  - light, from midday sun (EV 15) to a dark street (EV -2), with the light's character (sun,
 *    overcast, a window behind the subject, indoor, mixed, dim, night);
 *  - movement: on a tripod, held still, normal hand shake, unsteady, walking, in a moving vehicle.
 *
 * The subject is the preset itself (portrait, food, pets, sports, landscape...). The live re-solve
 * keeps the person's zoom, so each combination is solved at that zoom. For each, the checks are a
 * photographer's: the settings exist on the hardware, a fixed exposure matches the light (or the
 * preset says why it can't), and a handheld shutter is fast enough for the movement at that zoom
 * (or the preset says to hold still, or hands over to auto exposure).
 */
class PresetCombinationSweepTest {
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


    private data class Light(val ev: Double, val profile: LightingProfile)
    private val lights = listOf(
        Light(15.0, LightingProfile.BRIGHT_SUN), Light(13.0, LightingProfile.OVERCAST), Light(11.0, LightingProfile.BACKLIT),
        Light(9.0, LightingProfile.OVERCAST), Light(7.0, LightingProfile.INDOOR_WARM), Light(6.0, LightingProfile.MIXED),
        Light(5.0, LightingProfile.INDOOR_COOL), Light(4.0, LightingProfile.LOW_LIGHT), Light(2.0, LightingProfile.NIGHT),
        Light(0.0, LightingProfile.NIGHT), Light(-2.0, LightingProfile.NIGHT),
    )
    private data class Movement(val name: String, val radS: Float, val tripod: Boolean = false)
    private val movements = listOf(
        Movement("tripod", 0f, tripod = true), Movement("held still", 0.01f), Movement("hand shake", 0.03f),
        Movement("unsteady", 0.06f), Movement("walking", 0.12f), Movement("moving vehicle", 0.25f),
    )
    private val backZooms = listOf(0.6f, 1f, 2f, 3f, 5f, 10f)

    private val engine = PresetEngine(S25.device, ModeCompatibility(S25.device, true))

    private fun excused(notes: List<String>) = notes.any {
        it.startsWith("Light is limited") || it.startsWith("Scene too bright") || it.contains("hold still", ignoreCase = true)
    }

    @Test fun everyPresetInEveryCombination() {
        val problems = mutableListOf<String>()
        var checked = 0; var manual = 0; var auto = 0; var excusedN = 0
        for (p in PresetLibrary.all) for (facing in listOf(LensFacing.BACK, LensFacing.FRONT))
        for (zoom in if (facing == LensFacing.FRONT) listOf(1f) else backZooms) for (l in lights) for (m in movements) {
            val r = engine.resolve(p, Conditions(l.profile, EnvironmentProfile.UNKNOWN, l.ev, onTripod = m.tripod, shakeRadS = m.radS,
                facing = facing, shootingZoom = zoom.takeIf { facing == LensFacing.BACK }))
            val c = r.capture; val lens = r.lens?.lens
            val where = "${p.id} / ${facing.name.lowercase()} %.1fx / EV %.0f ${l.profile.name.lowercase()} / ${m.name}".format(zoom, l.ev)
            checked++
            if (facing == LensFacing.FRONT && lens?.facing != LensFacing.FRONT) problems += "$where: uses a back lens on the front camera"
            val iso = c.iso; val t = c.shutterNs
            if (iso == null || t == null || lens == null) { auto++; continue }
            manual++
            val isoR = lens.isoRange; val tR = lens.exposureTimeRangeNs
            if (isoR != null && iso !in isoR.lower..isoR.upper) problems += "$where: ISO $iso is outside the sensor's ${isoR.lower}-${isoR.upper}"
            if (tR != null && t !in tR.lower..tR.upper && c.drive != DriveMode.LONG_EXPOSURE_STACK && c.drive != DriveMode.NIGHT_STACK)
                problems += "$where: shutter ${ShutterFormat.format(t)} is outside the sensor's range"
            val isExcused = excused(r.notes); if (isExcused) excusedN++
            val bias = p.capture.evBias + (p.adaptations[l.profile]?.evBiasDelta ?: 0f)
            val off = ExposureEngine.sceneEv100FromReadout(lens.apertures.first(), t, iso) - (l.ev - bias)
            val stacked = c.drive == DriveMode.LONG_EXPOSURE_STACK || c.drive == DriveMode.NIGHT_STACK
            if (!stacked && abs(off) > 0.7 && !isExcused)
                problems += "$where: ISO $iso, ${ShutterFormat.format(t)} is %.1f EV %s than the light calls for, with no note why".format(abs(off), if (off > 0) "darker" else "brighter")
            // Even with a note, a fixed exposure more than 1.5 stops dark should have handed over to auto.
            if (!stacked && off > 1.6) problems += "$where: %.1f EV too dark (ISO $iso, ${ShutterFormat.format(t)})".format(off)
            val handheld = !m.tripod && !p.capture.tripod && p.capture.minShutterS == null
            if (handheld && !stacked && m.radS > 0f) {
                val blur = ExposureEngine.shakeBlurPixels(m.radS.toDouble(), t / 1e9, lens, engine.zoomOnLens(r.lens!!), 4000) / (if (lens.opticalStabilization) 4.0 else 1.0)
                if (blur > 2.6 && !isExcused) problems += "$where: ${ShutterFormat.format(t)} blurs ~%.0f px from shake".format(blur)
            }
        }
        println("Preset combinations: $checked checked ($manual fixed exposures, $auto handed to auto exposure, $excusedN with a hold-still or light-limit note), ${problems.size} problems")
        problems.take(80).forEach { println("  $it") }
        assertTrue("${problems.size} problems in $checked combinations:\n" + problems.take(40).joinToString("\n"), problems.isEmpty())
    }
}
