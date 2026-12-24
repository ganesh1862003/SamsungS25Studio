package com.s25studio.engine.preset

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.ln

/**
 * Published award and pro photos (docs/PRO_SETTINGS.md), translated to the Galaxy S25. For each,
 * the matching preset is resolved at the photo's own scene brightness on an S25-shaped device
 * (f/1.8 main, f/2.4 3x, f/2.2 ultra-wide, 1/4 s longest shutter, ISO 25-3200).
 */
class ProSettingsTest {
    private val s = 1_000_000_000L
    private val wide = TestDevices.flagshipWide.copy(apertures = listOf(1.8f), isoRange = IntRangeS(25, 3200), exposureTimeRangeNs = com.s25studio.core.model.LongRange(s / 43858, s / 4))
    private val uw = TestDevices.flagshipUltraWide.copy(isoRange = IntRangeS(48, 3200), exposureTimeRangeNs = com.s25studio.core.model.LongRange(s / 20059, s / 7), minFocusDistanceDiopters = 0f)
    private val tele = TestDevices.flagshipTele.copy(isoRange = IntRangeS(25, 3200), exposureTimeRangeNs = com.s25studio.core.model.LongRange(s / 30740, s / 5))
    private val s25 = DeviceCapabilities("samsung", "SM-S931B", 37, listOf(wide, uw, tele), "0")
    private val engine = PresetEngine(s25, ModeCompatibility(s25, true))

    /** EV100 of a published exposure. */
    private fun ev(t: Double, n: Double, iso: Int) = ln(n * n / t) / ln(2.0) - ln(iso / 100.0) / ln(2.0)

    /**
     * [slowerStops]: how much slower than the pro's shutter the preset may be, with the reason in the
     * row. 0 = at least as fast.
     */
    data class Pro(val photo: String, val presetId: String, val t: Double, val n: Double, val iso: Int, val light: LightingProfile,
                   val blur: Boolean = false, val slowerStops: Double = 0.0, val autoOk: Boolean = false)

    private val pros = listOf(
        Pro("Blackburnian Warbler, Malwitz (Audubon 2024)", "wildlife.birds.flight", 1 / 2500.0, 4.0, 1250, LightingProfile.OVERCAST, slowerStops = 0.4),

        Pro("Willow Ptarmigan, Gertsman (Audubon 2024)", "wildlife.birds.flight", 1 / 5000.0, 7.1, 1600, LightingProfile.OVERCAST,
            slowerStops = 1.4), // 1/2000 s is the preset's cap; enough for most wings, and ISO stays at 80

        Pro("Forster's Tern, Lohman (Audubon 2024)", "wildlife.birds.flight", 1 / 6400.0, 4.0, 560, LightingProfile.BRIGHT_SUN, slowerStops = 1.7), // water droplets; same cap

        Pro("Aquabatic Antelope, Meaker (WPY 2019)", "wildlife.mammals", 1 / 2000.0, 8.0, 2000, LightingProfile.OVERCAST,
            slowerStops = 1.4), // a still animal is common; a running one gets the Sports tip (1/1000 s and burst)

        Pro("Enchanted woodland, Lloyd (WPY 2014)", "wildlife.mammals", 1 / 500.0, 4.0, 900, LightingProfile.GOLDEN_HOUR),
        Pro("Wheelchair tennis, Ling (Canon)", "sports.field", 1 / 3200.0, 5.6, 160, LightingProfile.BRIGHT_SUN),
        Pro("Netball, Harlow (Canon)", "sports.indoor", 1 / 800.0, 2.8, 6400, LightingProfile.MIXED),
        Pro("Concert, Kamiiisaka (Canon)", "event.stage", 1 / 250.0, 3.2, 3200, LightingProfile.LOW_LIGHT),
        Pro("Headshot, Weiss (Canon)", "portrait.classic", 1 / 320.0, 1.2, 100, LightingProfile.OVERCAST,
            slowerStops = 1.4), // 1/320 s at f/1.2 was set by the wide aperture, not by motion; 1/125 s is sharp for a posed face

        Pro("Restaurant window light, Verdinelli (Nikon)", "food.restaurant", 1 / 125.0, 2.8, 400, LightingProfile.MIXED,
            autoOk = true), // a still dish: auto exposure keeps the S25's own multi-frame processing, OIS holds 1/30 s

        Pro("Dog running (Nikon guide)", "wildlife.pets", 1 / 500.0, 5.6, 400, LightingProfile.BRIGHT_SUN),
        Pro("Fireworks median of 922 (PhotoWorkout)", "night.fireworks", 5.0, 9.0, 100, LightingProfile.NIGHT, blur = true),
        Pro("Waterfall (Canon)", "landscape.seascape", 15.0, 20.0, 100, LightingProfile.OVERCAST, blur = true),
    )

    @Test fun everyPublishedPhotoTranslatesToTheS25() {
        val fails = mutableListOf<String>()
        for (p in pros) {
            val preset = PresetLibrary.all.first { it.id == p.presetId }
            val r = engine.resolve(preset, Conditions(p.light, sceneEv100 = ev(p.t, p.n, p.iso), onTripod = p.blur))
            val t = r.capture.shutterNs?.let { it / 1e9 }
            val iso = r.capture.iso
            val line = "${p.photo}: S25 ${r.lens?.zoomRatio?.let { "%.1fx".format(it) }} ISO $iso ${r.capture.shutterNs?.let { ShutterFormat.format(it) } ?: "auto"}"
            println(line)
            if (t == null) { if (!p.autoOk) fails += "$line: no manual exposure"; continue }
            if (iso != null && iso !in 25..3200) fails += "$line: ISO outside the S25's range"
            if (p.blur) {
                // Built from frames: must really ask for a long time (fireworks 5 s; water at least 1 s).
                if (t < minOf(p.t, 4.0) * 0.99) fails += "$line: shorter than the pro's ${p.t} s"
            } else {
                val stopsSlower = ln(t / p.t) / ln(2.0)
                if (stopsSlower > p.slowerStops + 0.1) fails += "$line: %.1f stops slower than the pro's 1/%.0f s".format(stopsSlower, 1 / p.t)
            }
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    @Test fun sameBrightnessAsTheProAtTheS25Aperture() {
        // Fixed apertures: the S25 matches a pro exposure by ISO. Blackburnian Warbler, 1/2500 s f/4 ISO 1250
        // = ISO 450 at the 3x lens's f/2.4 and the same shutter.
        val isoAt24 = 1250 * (2.4 / 4.0) * (2.4 / 4.0)
        assertEquals(450.0, isoAt24, 1.0)
        assertEquals(ev(1 / 2500.0, 4.0, 1250), ev(1 / 2500.0, 2.4, 450), 0.01)
    }
}
