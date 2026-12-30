package com.s25studio.engine.preset

import com.s25studio.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log2

/** Findings of the professional-settings review (29-30 Dec): a light's drive never replaces a preset's own, and panning is never washed out. */
class PresetDriveAndPanningTest {
    private val s25 = TestDevices.GalaxyS25
    private val engine = PresetEngine(s25.device, ModeCompatibility(s25.device, true))

    @Test fun aPresetsOwnDriveSurvivesEveryLight() {
        val problems = mutableListOf<String>()
        for (p in PresetLibrary.all) for (light in LightingProfile.entries) for (ev in listOf(-2.0, 1.0, 4.0, 8.0, 12.0, 15.0)) for (tripod in listOf(false, true)) {
            val r = engine.resolve(p, Conditions(light, EnvironmentProfile.UNKNOWN, ev, onTripod = tripod, shakeRadS = if (tripod) 0f else 0.03f))
            if (p.capture.drive != DriveMode.SINGLE && r.capture.drive != p.capture.drive)
                problems += "${p.id} / $light / EV $ev: ${p.capture.drive} became ${r.capture.drive}"
        }
        assertTrue(problems.size.toString() + " problems:\n" + problems.take(30).joinToString("\n"), problems.isEmpty())
        // The night merge still helps single shots.
        val portrait = PresetLibrary.all.first { it.capture.drive == DriveMode.SINGLE && engine.resolve(it, Conditions(LightingProfile.NIGHT, EnvironmentProfile.UNKNOWN, 1.0)).capture.drive == DriveMode.NIGHT_STACK }
        assertEquals(DriveMode.SINGLE, portrait.capture.drive)
    }

    @Test fun nightKeepsFireworksSeascapeAndStarTrailsAsBuilt() {
        for (id in listOf("night.fireworks", "landscape.seascape", "astro.startrails")) {
            val p = PresetLibrary.all.firstOrNull { it.id == id } ?: continue
            for (light in listOf(LightingProfile.NIGHT, LightingProfile.BLUE_HOUR))
                assertEquals("$id at $light", p.capture.drive, engine.resolve(p, Conditions(light, EnvironmentProfile.OUTDOOR, 1.0, onTripod = true)).capture.drive)
        }
    }

    @Test fun panningIsNeverWashedOut() {
        val p = PresetLibrary.all.first { it.id == "sports.panning" }
        for (ev in listOf(7.0, 9.0, 11.0, 13.0, 15.0)) {
            val r = engine.resolve(p, Conditions(LightingProfile.BRIGHT_SUN, EnvironmentProfile.OUTDOOR, ev, shakeRadS = 0.03f))
            val iso = r.capture.iso ?: continue
            val t = r.capture.shutterNs!! / 1e9
            val n = s25.logical.apertures.first().toDouble()
            val evSet = log2(n * n / t * 100.0 / iso)
            // Settings for a lower EV than the scene let in more light than it needs.
            val overexposedBy = ev - evSet
            assertTrue("EV $ev: ISO $iso at %.4f s is %.1f EV over".format(t, overexposedBy), overexposedBy < 0.7)
            if (ev <= 7.0) assertTrue("EV $ev keeps the slow shutter: %.4f s".format(t), t >= 1.0 / 40)
        }
    }
}
