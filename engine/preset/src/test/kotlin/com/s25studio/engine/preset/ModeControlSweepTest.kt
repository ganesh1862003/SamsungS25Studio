package com.s25studio.engine.preset

import com.s25studio.core.model.*
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every built-in preset (which is what every mode applies), on the S25's back camera at each zoom and
 * on the front camera, in bright, indoor, dim and night light: the settings the preset picks are run
 * through the camera request (ControlPlan). A setting the lens in use can't take, such as a fixed
 * focus distance on the fixed-focus ultra-wide, must come out as unavailable with a reason, never as
 * a request the camera ignores. Manual focus must stay inside the range of the physical lens taking
 * the picture, and flash may only be asked for where it can fire.
 */
class ModeControlSweepTest {
    private val s25 = TestDevices.GalaxyS25
    private val engine = PresetEngine(s25.device, ModeCompatibility(s25.device, true))
    private val lights = listOf(15.0 to LightingProfile.BRIGHT_SUN, 7.0 to LightingProfile.INDOOR_WARM, 4.0 to LightingProfile.LOW_LIGHT, 1.0 to LightingProfile.NIGHT)

    @Test fun everyPresetsSettingsReachTheLensInUse() {
        val problems = mutableListOf<String>()
        var checked = 0
        for (p in PresetLibrary.all) for ((ev, light) in lights) for (tripod in listOf(false, true)) {
            for (facing in listOf(LensFacing.BACK, LensFacing.FRONT)) {
                val zoomsToTry = if (facing == LensFacing.FRONT) listOf<Float?>(null) else listOf(null, 0.6f, 1f, 3f, 10f)
                for (z in zoomsToTry) {
                    val r = engine.resolve(p, Conditions(light, EnvironmentProfile.UNKNOWN, ev, onTripod = tripod, shakeRadS = if (tripod) 0f else 0.03f, facing = facing, shootingZoom = z))
                    // The app binds the logical back camera (or the front camera) and zooms on it.
                    val bound = if (facing == LensFacing.FRONT) s25.front else s25.logical
                    val s = r.capture.copy(zoomRatio = z ?: r.capture.zoomRatio, flash = r.capture.flash)
                    for (flash in listOf(false, true)) {
                        checked++
                        val cs = s.copy(flash = flash)
                        val plan = ControlPlan.of(cs, bound, s25.device, null, kelvinCalibrated = true)
                        val where = "${p.id} / ${facing.name.lowercase()} ${z?.let { "${it}x" } ?: "preset zoom %.1fx".format(cs.zoomRatio)} / EV $ev${if (tripod) " tripod" else ""}${if (flash) " / flash" else ""}"
                        val range = FocusRange.at(s25.device, bound, cs.zoomRatio, null)
                        val wantsDistance = cs.focus is FocusStrategy.Manual || cs.focus == FocusStrategy.Infinity || cs.focus == FocusStrategy.Hyperfocal
                        if (wantsDistance && !range.manual && Control.FOCUS !in plan.unavailable) problems += "$where: ${cs.focus} on ${range.lens.role.label} dropped silently"
                        plan.focusDiopters?.let { d -> if (d > range.maxDiopters + 1e-4f) problems += "$where: focus %.1f D beyond the %s lens's %.1f D".format(d, range.lens.role.label, range.maxDiopters) }
                        if (plan.flash && (!bound.flashAvailable || plan.aeMode == AeMode.OFF)) problems += "$where: flash asked where it can't fire"
                        if (cs.flash && !plan.flash && Control.FLASH !in plan.unavailable) problems += "$where: flash dropped silently"
                        if (cs.isManualExposure && plan.aeMode != AeMode.OFF) problems += "$where: preset's manual exposure not sent"
                        plan.unavailable.values.forEach { if (!it.endsWith(".")) problems += "$where: unclear reason \"$it\"" }
                    }
                }
            }
        }
        println("Mode control sweep: $checked combinations, ${problems.size} problems")
        assertTrue("${problems.size} problems in $checked combinations:\n" + problems.distinct().take(40).joinToString("\n"), problems.isEmpty())
    }
}
