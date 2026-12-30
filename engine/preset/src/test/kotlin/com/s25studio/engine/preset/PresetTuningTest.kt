package com.s25studio.engine.preset

import com.s25studio.core.model.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tuning from the professional-settings review (30 Dec), each easy to undo on its own. */
class PresetTuningTest {
    private val s25 = TestDevices.GalaxyS25
    private val engine = PresetEngine(s25.device, ModeCompatibility(s25.device, true))
    private fun p(id: String) = PresetLibrary.all.first { it.id == id }

    @Test fun telePresetsOpenAtTheTelephotosOwnZoom() {
        for (id in listOf("landscape.mountains", "arch.minimal", "event.stage", "sports.field")) {
            val z = engine.resolve(p(id), Conditions(p(id).lighting, p(id).environment, 12.0)).capture.zoomRatio
            assertTrue("$id opens at %.1fx".format(z), z in 2.8f..3.3f)
        }
    }

    @Test fun nightPresetsDarkenOnceNotTwice() {
        for (id in listOf("street.night", "night.handheld")) {
            val r = engine.resolve(p(id), Conditions(LightingProfile.NIGHT, EnvironmentProfile.OUTDOOR, 1.0, shakeRadS = 0.03f))
            assertEquals(id, -0.7f, r.capture.exposureCompensationEv, 0.05f)
        }
    }

    @Test fun fastSubjectsGetFasterShutters() {
        assertEquals(1.0 / 1000, p("sports.kids").capture.maxShutterS!!, 1e-9)
        assertEquals(1.0 / 2000, p("sports.field").capture.maxShutterS!!, 1e-9)
        assertEquals(1.0 / 125, p("portrait.window").capture.maxShutterS!!, 1e-9)
    }
}
