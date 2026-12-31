package com.s25studio.engine.preset

import com.s25studio.core.model.*
import com.s25studio.engine.exposure.PhoneNight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Portrait presets as they really resolve in a dim restaurant (30 Dec) must reach the phone's Night processing, whatever shutter they are tuned to. */
class DimPortraitPhoneNightTest {
    private val s25 = TestDevices.GalaxyS25
    private val engine = PresetEngine(s25.device, ModeCompatibility(s25.device, true))

    private fun whyNot(id: String, light: LightingProfile, ev: Double): String? {
        val preset = PresetLibrary.all.first { it.id == id }
        val c = engine.resolve(preset, Conditions(light, EnvironmentProfile.INDOOR, ev, shakeRadS = 0.03f)).capture
        println("$id $light EV $ev: ISO ${c.iso}, ${c.shutterNs} ns, ${c.drive}, ${c.whiteBalance}")
        return PhoneNight.whyNot(PhoneNight.Situation(offered = true, enabled = true, mode = preset.mode, settings = c, dimHandheld = false, meteredEv = ev))
            .takeUnless { it == "bright enough" && !c.isManualExposure } // auto exposure: HandheldNight judges the dimness, not the preset
    }

    @Test fun dimPortraitsReachThePhone() {
        for (id in listOf("portrait.classic", "portrait.window", "portrait.golden"))
            for (light in listOf(LightingProfile.INDOOR_WARM, LightingProfile.INDOOR_COOL, LightingProfile.LOW_LIGHT, LightingProfile.MIXED))
                for (ev in listOf(1.5, 1.7, 2.6, 3.2)) assertNull("$id $light EV $ev", whyNot(id, light, ev))
    }

    @Test fun aBrightRoomStaysWithTheApp() {
        assertEquals("bright enough", whyNot("portrait.window", LightingProfile.INDOOR_COOL, 8.0))
    }
}
