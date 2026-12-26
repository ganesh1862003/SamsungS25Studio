package com.s25studio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The pre-publish check of every camera control. For every Galaxy S25 camera and lens (back camera at
 * each zoom from 0.6x to 10x, each physical lens bound on its own, the front camera), with and without
 * the phone naming the lens it streams from, and on lenses with and without flash modes and metering
 * regions, it goes through every value of every control: ISO, shutter, EV, white balance (auto,
 * presets, Kelvin with and without colour data), focus (AF-C, AF-S, tracking, near and far manual,
 * infinity, hyperfocal), metering, flash, drive, format and timer.
 *
 * For each combination it checks that the control either reaches the camera request (ControlPlan,
 * which CameraController sends as it is) or is listed as unavailable with a plain reason the screen
 * shows; never dropped silently. Then it plays a camera that obeys the request and one that ignores
 * it through the settings check the app runs on every photo, which must pass the first and catch the
 * second. All problems are listed together.
 */
class ControlSweepTest {
    private val d = TestDevices.GalaxyS25.device
    private val s25 = TestDevices.GalaxyS25

    private data class Camera(val name: String, val lens: LensInfo, val zoom: Float, val reportedId: String?, val physical: LensInfo)

    private val zooms = listOf(0.6f, 1f, 2f, 2.9f, 3f, 5f, 10f)

    private fun physicalAt(z: Float) = when { z < 1f -> s25.ultraWide; z < 2.95f -> s25.wide; else -> s25.tele }

    private val lensVariants: List<Pair<String, (LensInfo) -> LensInfo>> = listOf(
        "" to { l -> l },
        " (no flash AE mode)" to { l -> l.copy(aeModes = l.aeModes - AeMode.ON_ALWAYS_FLASH) },
        " (no metering regions)" to { l -> l.copy(maxMeteringRegionsAe = 0) },
    )

    private val cameras: List<Camera> = buildList {
        for ((vName, v) in lensVariants) {
            for (z in zooms) {
                val p = physicalAt(z)
                // The phone names the lens; names none; or still names the lens from before a zoom change.
                add(Camera("back ${z}x, phone reports camera ${p.cameraId}$vName", v(s25.logical), z, p.cameraId, p))
                add(Camera("back ${z}x, no lens report$vName", v(s25.logical), z, null, p))
                val stale = if (p === s25.tele) s25.wide else s25.tele
                // A stale tele report at 1x can't be right (the 3x lens can't give 1x); a stale main-lens
                // report at 3x can (the S25 crops the main lens at 3x in dim light), so it is believed.
                add(Camera("back ${z}x, report left over from camera ${stale.cameraId}$vName", v(s25.logical), z, stale.cameraId,
                    if (stale === s25.wide && p === s25.tele) s25.wide else p))
            }
            for (l in listOf(s25.ultraWide, s25.wide, s25.tele)) add(Camera("camera ${l.cameraId} bound directly$vName", v(l), 1f, null, v(l)))
            add(Camera("front camera$vName", v(s25.front), 1f, null, v(s25.front)))
            add(Camera("second front camera$vName", v(s25.front2), 1f, null, v(s25.front2)))
        }
    }

    private val exposures = listOf<Pair<Int?, Long?>>(null to null, 400 to 16_666_667L, 6400 to 1_000_000L)
    private val evs = listOf(0f, 1f, -2f)
    private val wbs = listOf(WhiteBalance.Auto, WhiteBalance.Preset(AwbMode.DAYLIGHT), WhiteBalance.Preset(AwbMode.TWILIGHT), WhiteBalance.Kelvin(3200), WhiteBalance.Kelvin(9000))
    private val focuses = listOf(FocusStrategy.Continuous, FocusStrategy.Single, FocusStrategy.SubjectTracking,
        FocusStrategy.Manual(2f), FocusStrategy.Manual(8f), FocusStrategy.Infinity, FocusStrategy.Hyperfocal)
    private val drives = listOf(DriveMode.SINGLE, DriveMode.TIMER, DriveMode.BURST, DriveMode.NIGHT_STACK, DriveMode.HDR_STACK, DriveMode.INTERVAL)
    private val formats = listOf(ImageFormat.JPEG, ImageFormat.RAW_PLUS_JPEG, ImageFormat.ULTRA_HDR)

    @Test fun everyControlReachesTheCameraOrSaysWhyNot() {
        val problems = mutableListOf<String>()
        var cases = 0
        for (cam in cameras) {
            val readout = SensorReadout(activePhysicalCameraId = cam.reportedId)
            for ((iso, t) in exposures) for (ev in evs) for (wb in wbs) for (f in focuses) for (m in MeteringMode.entries)
            for (flash in listOf(false, true)) for (calibrated in listOf(true, false)) {
                // Drive, format and timer don't interact with the request controls: sweep them on a slice.
                val extra = if (ev == 0f && wb == WhiteBalance.Auto && m == MeteringMode.MATRIX) drives.flatMap { dr -> formats.flatMap { fo -> listOf(0, 3).map { Triple(dr, fo, it) } } }
                    else listOf(Triple(DriveMode.SINGLE, ImageFormat.JPEG, 0))
                for ((drive, format, timer) in extra) {
                    cases++
                    val s = CaptureSettings(iso = iso, shutterNs = t, exposureCompensationEv = ev, whiteBalance = wb, focus = f, metering = m,
                        zoomRatio = cam.zoom, flash = flash, drive = drive, format = format, timerSeconds = timer)
                    val plan = ControlPlan.of(s, cam.lens, d, readout, calibrated)
                    val where = "${cam.name}: ${describe(s)}${if (!calibrated) ", no colour data" else ""}"
                    check(cam, s, plan, calibrated, where, problems)
                    roundTrip(cam, s, plan, readout, where, problems)
                }
            }
        }
        println("Control sweep: $cases combinations, ${problems.size} problems")
        assertTrue("${problems.size} problems in $cases combinations:\n" + problems.distinct().take(60).joinToString("\n"), problems.isEmpty())
    }

    private fun check(cam: Camera, s: CaptureSettings, plan: ControlPlan, calibrated: Boolean, where: String, out: MutableList<String>) {
        val l = cam.lens
        val manual = s.iso != null && l.supportsManualSensor
        fun bad(msg: String) { out += "$where: $msg" }
        plan.unavailable.forEach { (c, why) ->
            if (why.isBlank() || !why.endsWith(".") || why.contains('_')) bad("${c.label} reason isn't plain words: \"$why\"")
        }
        // Exposure
        if (manual) {
            if (plan.aeMode != AeMode.OFF || plan.iso != l.isoRange!!.clamp(s.iso!!) || plan.exposureNs != l.exposureTimeRangeNs!!.clamp(s.shutterNs!!)) bad("manual ISO/shutter not sent")
        } else if (plan.aeMode == AeMode.OFF) bad("auto exposure turned off")
        if (s.exposureCompensationEv != 0f) {
            if (manual) { if (Control.EV !in plan.unavailable) bad("EV in manual exposure dropped silently") }
            else if (plan.evIndex == null || abs(plan.evIndex * l.exposureCompensationStep - s.exposureCompensationEv) > l.exposureCompensationStep) bad("EV not sent")
        }
        // White balance
        when (val wb = s.whiteBalance) {
            WhiteBalance.Auto -> if (plan.awbMode != AwbMode.AUTO) bad("auto WB not auto")
            is WhiteBalance.Preset -> if (wb.mode in l.awbModes) { if (plan.awbMode != wb.mode) bad("WB preset not sent") }
                else if (Control.WHITE_BALANCE !in plan.unavailable) bad("unsupported WB preset dropped silently")
            is WhiteBalance.Kelvin -> if (l.supportsManualPostProcessing && calibrated) { if (plan.kelvin != wb.kelvin || plan.awbMode != AwbMode.OFF) bad("Kelvin not sent") }
                else if (Control.WHITE_BALANCE !in plan.unavailable) bad("Kelvin without colour data dropped silently")
        }
        // Focus: the physical lens decides.
        val wantsDistance = s.focus is FocusStrategy.Manual || s.focus == FocusStrategy.Infinity || s.focus == FocusStrategy.Hyperfocal
        val lensMax = minOf(cam.physical.minFocusDistanceDiopters, l.minFocusDistanceDiopters)
        if (wantsDistance) {
            if (lensMax <= 0f) {
                if (plan.afMode == AfMode.OFF) bad("manual focus sent to a fixed-focus lens (camera ${cam.physical.cameraId})")
                if (plan.unavailable[Control.FOCUS]?.contains("fixed focus") != true) bad("fixed-focus lens doesn't say so: ${plan.unavailable[Control.FOCUS]}")
            } else {
                val dd = plan.focusDiopters
                if (plan.afMode != AfMode.OFF || dd == null) bad("manual focus not sent")
                else if (dd < 0f || dd > lensMax + 1e-4f) bad("focus %.2f D is outside camera %s's range 0-%.1f D".format(dd, cam.physical.cameraId, lensMax))
                else if (s.focus is FocusStrategy.Manual && abs(dd - minOf((s.focus as FocusStrategy.Manual).diopters, lensMax)) > 1e-4f) bad("focus distance changed on the way")
            }
        } else if (plan.afMode == AfMode.OFF) bad("autofocus turned off for ${s.focus}")
        if (s.focus == FocusStrategy.Single && plan.afMode != AfMode.AUTO) bad("AF-S not sent")
        // The slider on screen uses the same range the request is clamped to.
        val fr = FocusRange.at(d, l, s.zoomRatio, SensorReadout(activePhysicalCameraId = cam.reportedId))
        if (abs(fr.maxDiopters - lensMax.coerceAtLeast(0f)) > 1e-4f) bad("slider range %.1f D but camera %s focuses to %.1f D".format(fr.maxDiopters, cam.physical.cameraId, lensMax))
        // Metering
        if (s.metering != MeteringMode.MATRIX && l.maxMeteringRegionsAe <= 0 && Control.METERING !in plan.unavailable) bad("spot/centre metering on a camera without metering regions")
        // Flash
        if (plan.flash) {
            if (!l.flashAvailable) bad("flash on a camera without flash")
            if (manual) bad("flash with manual exposure (it would never fire)")
            if (s.drive != DriveMode.SINGLE && s.drive != DriveMode.TIMER) bad("flash with ${s.drive}")
            if (AeMode.ON_ALWAYS_FLASH in l.aeModes && plan.aeMode != AeMode.ON_ALWAYS_FLASH) bad("flash on but the request's AE mode would stop it firing")
        } else if (s.flash && Control.FLASH !in plan.unavailable) bad("flash dropped silently")
        if (!s.flash && plan.aeMode == AeMode.ON_ALWAYS_FLASH) bad("flash fires though it's off")
        // Format and timer
        if (s.format.needsRaw && !l.supportsRaw && Control.FORMAT !in plan.unavailable) bad("RAW on a camera without RAW")
        if (s.format == ImageFormat.ULTRA_HDR && !l.supportsUltraHdr && Control.FORMAT !in plan.unavailable) bad("Ultra HDR on a camera without it, not shown as unavailable")
        if (s.timerSeconds > 0 && s.drive == DriveMode.INTERVAL && Control.TIMER !in plan.unavailable) bad("timer with interval dropped silently")
        // What the screen shows as unavailable must match what the request left out.
        val shown = ControlAvailability.of(s, l, d, SensorReadout(activePhysicalCameraId = cam.reportedId))
        for (c in plan.unavailable.keys) if (c in setOf(Control.FOCUS, Control.FLASH, Control.METERING, Control.FORMAT, Control.TIMER) && c !in shown) bad("${c.label} dropped but shown as available")
    }

    /** A camera that obeys the request must pass the app's settings check; one that ignores it must fail it. */
    private fun roundTrip(cam: Camera, s: CaptureSettings, plan: ControlPlan, readout: SensorReadout, where: String, out: MutableList<String>) {
        val obeyed = readout.copy(iso = plan.iso ?: 200, exposureNs = plan.exposureNs ?: 10_000_000L, aeOff = plan.aeMode == AeMode.OFF,
            focusDistanceDiopters = plan.focusDiopters ?: 1f, afOff = plan.afMode == AfMode.OFF, zoomRatio = cam.lens.zoomRatioRange.clamp(s.zoomRatio),
            activePhysicalCameraId = cam.reportedId, aeCompensationIndex = plan.evIndex)
        val ok = SettingsVerifier.verify(s, obeyed, cam.lens, d).filter { it.failed && it.setting != "Zoom" }
        if (ok.isNotEmpty()) out += "$where: camera obeyed the request but the check says ${ok.joinToString { it.line() }}"
        val fd = plan.focusDiopters
        if (fd != null) {
            val drift = if (fd > 1f) fd - 1f else fd + 1f
            val ignored = obeyed.copy(focusDistanceDiopters = drift, afOff = false)
            if (SettingsVerifier.verify(s, ignored, cam.lens, d).none { it.failed && it.setting == "Focus distance" }) out += "$where: camera ignored manual focus and the check didn't notice"
        }
        if (plan.iso != null) {
            val ignored = obeyed.copy(iso = plan.iso * 3, aeOff = false)
            if (SettingsVerifier.verify(s, ignored, cam.lens, d).none { it.failed && it.setting == "ISO" }) out += "$where: camera ignored manual ISO and the check didn't notice"
        }
    }

    private fun describe(s: CaptureSettings) = listOfNotNull(
        if (s.iso != null) "ISO ${s.iso} ${ShutterFormat.format(s.shutterNs!!)}" else "auto exposure",
        if (s.exposureCompensationEv != 0f) "EV %+.0f".format(s.exposureCompensationEv) else null,
        when (val w = s.whiteBalance) { WhiteBalance.Auto -> null; is WhiteBalance.Preset -> "WB ${w.mode}"; is WhiteBalance.Kelvin -> "WB ${w.kelvin}K" },
        s.focus.toString(), if (s.metering != MeteringMode.MATRIX) s.metering.label else null, if (s.flash) "flash" else null,
        if (s.drive != DriveMode.SINGLE) s.drive.name else null, if (s.format != ImageFormat.JPEG) s.format.label else null,
        if (s.timerSeconds > 0) "timer ${s.timerSeconds}s" else null,
    ).joinToString(", ")

    // ---- The specific S25 cases the user hit ----

    @Test fun ultraWideSaysFixedFocusInsteadOfASlider() {
        val r = FocusRange.at(d, s25.logical, 0.6f, SensorReadout(activePhysicalCameraId = "2"))
        assertEquals(false, r.manual)
        assertTrue(r.reason!!, r.reason!!.contains("fixed focus"))
    }

    @Test fun threeTimesLensFocusesFromFortyCentimetres() {
        for (z in listOf(3f, 5f, 10f)) {
            val r = FocusRange.at(d, s25.logical, z, SensorReadout())
            assertEquals("${z}x", 2.5f, r.maxDiopters, 1e-4f)
            assertEquals("6", r.lens.cameraId)
        }
        // A slider left at 10 cm from the main lens is sent as the 3x lens's closest, 40 cm.
        val plan = ControlPlan.of(CaptureSettings(focus = FocusStrategy.Manual(10f), zoomRatio = 3f), s25.logical, d, SensorReadout(activePhysicalCameraId = "6"), true)
        assertEquals(2.5f, plan.focusDiopters!!, 1e-4f)
    }

    @Test fun mainLensKeepsItsFullRangeUpTo2x() {
        for (z in listOf(1f, 2f, 2.9f)) assertEquals(10f, FocusRange.at(d, s25.logical, z, SensorReadout()).maxDiopters, 1e-4f)
        // In dim light the S25 crops the main lens at 3x and says so: the main lens's range applies.
        assertEquals(10f, FocusRange.at(d, s25.logical, 3f, SensorReadout(activePhysicalCameraId = "5")).maxDiopters, 1e-4f)
    }

    @Test fun shakeLimitsUseThePhysicalLensStabilisation() {
        // The phone's report: logical camera 0 has no OIS of its own, lenses 5 and 6 do, the ultra-wide doesn't.
        assertEquals(false, s25.logical.opticalStabilization)
        assertEquals(true, LensInUse.at(d, s25.logical, 1f, SensorReadout()).opticalStabilization)
        assertEquals(true, LensInUse.at(d, s25.logical, 3f, SensorReadout(activePhysicalCameraId = "6")).opticalStabilization)
        assertEquals(false, LensInUse.at(d, s25.logical, 0.6f, SensorReadout(activePhysicalCameraId = "2")).opticalStabilization)
        assertEquals(false, LensInUse.at(d, s25.front, 1f, null).opticalStabilization)
    }

    @Test fun frontCameraHasNoFlash() {
        val plan = ControlPlan.of(CaptureSettings(flash = true), s25.front, d, null, true)
        assertEquals(false, plan.flash)
        assertTrue(plan.unavailable[Control.FLASH]!!.contains("front camera"))
    }

    @Test fun flashAsksForTheFlashExposureMode() {
        val plan = ControlPlan.of(CaptureSettings(flash = true), s25.logical, d, null, true)
        assertEquals(AeMode.ON_ALWAYS_FLASH, plan.aeMode)
        assertEquals(true, plan.flash)
    }
}
