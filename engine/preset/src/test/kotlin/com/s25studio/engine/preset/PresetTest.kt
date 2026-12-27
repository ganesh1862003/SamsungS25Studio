package com.s25studio.engine.preset

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LightingProfile
import com.s25studio.core.model.ModeCompatibility
import com.s25studio.core.model.TestDevices
import com.s25studio.core.model.WhiteBalance
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PresetTest {
    private val engine = PresetEngine(TestDevices.flagship, ModeCompatibility(TestDevices.flagship, true))
    private val basicEngine = PresetEngine(TestDevices.basic, ModeCompatibility(TestDevices.basic, false))

    @Test fun libraryIsValidAndCoversAllCategories() {
        val errors = PresetValidator.validateLibrary(PresetLibrary.all)
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
        assertTrue(PresetLibrary.all.size >= 60)
        PresetCategory.entries.forEach { c -> assertTrue("$c", PresetLibrary.byCategory(c).size >= 5) }
    }

    @Test fun everyPresetResolvesOnBothDevicesUnderEveryLight() {
        for (p in PresetLibrary.all) for (l in LightingProfile.entries) for (e in listOf(engine, basicEngine)) {
            val r = e.resolve(p, Conditions(l, sceneEv100 = 8.0))
            assertNotNull(r.capture)
            r.capture.iso?.let { assertTrue(it in 50..3200) }
        }
    }

    @Test fun portraitAdaptsToLighting() {
        val p = PresetLibrary.byId("portrait.classic")!!
        val sun = engine.resolve(p, Conditions(LightingProfile.BRIGHT_SUN, sceneEv100 = 15.0))
        val back = engine.resolve(p, Conditions(LightingProfile.BACKLIT, sceneEv100 = 13.0))
        val tung = engine.resolve(p, Conditions(LightingProfile.INDOOR_WARM, sceneEv100 = 6.0))
        assertTrue(sun.grade.highlights < 0f)
        assertEquals(CameraMode.HDR, back.mode)
        assertTrue(back.grade.shadows > sun.grade.shadows)
        // Indoor light keeps auto white balance: a fixed Kelvin cannot correct LED/tube green tint.
        assertEquals(WhiteBalance.Auto, tung.capture.whiteBalance)
        assertTrue(sun.notes.isNotEmpty())
    }

    @Test fun birdsGetFastShutterFromExposureEngine() {
        val p = PresetLibrary.byId("wildlife.birds.flight")!!
        val r = engine.resolve(p, Conditions(LightingProfile.BRIGHT_SUN, sceneEv100 = 14.0))
        assertNotNull(r.capture.shutterNs)
        assertTrue(r.capture.shutterNs!! <= 600_000L)
        assertEquals(DriveMode.BURST, r.capture.drive)
        assertTrue(r.lens!!.targetEquivMm > 60f)
    }

    @Test fun basicDeviceFallsBackHonestly() {
        val p = PresetLibrary.byId("astro.milkyway")!!
        val r = basicEngine.resolve(p, Conditions(LightingProfile.NIGHT, sceneEv100 = -2.0))
        assertNotEquals(CameraMode.ASTRO, r.mode)
        assertEquals(ImageFormat.JPEG_MAX, r.capture.format)
        assertTrue(r.unmetRequirements.isNotEmpty())
        assertTrue(r.notes.any { it.contains("RAW not available") })
        assertNull(r.capture.iso)
    }

    @Test fun intensityZeroNeutralisesColour() {
        val p = PresetLibrary.byId("street.mono")!!
        val r = engine.resolve(p, Conditions(LightingProfile.OVERCAST), intensity = 0f)
        assertEquals(0f, r.grade.saturation, 1e-4f)
        assertEquals(0f, r.lookIntensity, 1e-4f)
    }

    @Test fun lensChoiceOpticalVsDigital() {
        val wide = engine.chooseLens(LensRecommendation(minEquivMm = 23f, maxEquivMm = 25f))!!
        assertTrue(wide.optical)
        val far = engine.chooseLens(LensRecommendation(minEquivMm = 200f, maxEquivMm = 300f))!!
        assertFalse(far.optical)
        assertTrue(far.note.contains("digital") || far.note.contains("reach"))
    }

    @Test fun managerOperations() = runBlocking {
        val m = PresetManager(InMemoryPresetStore()) { 1000L }
        val dup = m.duplicate("portrait.classic", "My Portrait")
        assertFalse(dup.builtIn); assertEquals("portrait.classic", dup.parentId)
        val renamed = m.rename(dup.id, "Studio Portrait")
        assertEquals("Studio Portrait", m.get(dup.id)!!.name)
        m.setFavourite(renamed.id, true)
        assertTrue(m.get(renamed.id)!!.favourite)
        val variant = m.createVariant("food.flatlay", "Flat lay warm") { it.copy(lookIntensity = 1.2f) }
        assertEquals(1.2f, variant.lookIntensity)
        assertTrue(m.compare("portrait.classic", "fashion.editorial").isNotEmpty())
        val json = m.exportJson(listOf(variant))
        val imported = m.importJson(json)
        assertEquals(1, imported.size); assertNotEquals(variant.id, imported[0].id)
        try { m.delete("portrait.classic"); fail() } catch (_: IllegalArgumentException) {}
        m.delete(dup.id)
        assertNull(m.get(dup.id))
        m.restoreDefaults()
        assertEquals(PresetLibrary.all.size, m.all().size)
    }

    @Test fun qrSharingRoundTrip() {
        val p = PresetLibrary.byId("landscape.grand")!!
        val payload = PresetManager.toSharePayload(p)
        assertTrue(payload.length < 2500)
        val back = PresetManager.fromSharePayload(payload)
        assertEquals(p.copy(builtIn = false), back)
        val qr = PresetManager.qrMatrix(payload)
        assertTrue(qr.size >= 21)
    }

    @Test fun movingPhoneGetsAFastEnoughShutter() {
        // Auto-rickshaw on the S25: EV 7.6 indoors-ish, phone vibrating. A still phone gets 1/30;
        // a moving one must get a shutter short enough for ~2 px of blur, even on an auto-exposure preset.
        val p = PresetLibrary.all.first { it.capture.maxShutterS == null && it.capture.minShutterS == null && !it.capture.tripod }
        val still = engine.resolve(p, Conditions(LightingProfile.INDOOR_COOL, sceneEv100 = 7.6))
        val moving = engine.resolve(p, Conditions(LightingProfile.INDOOR_COOL, sceneEv100 = 7.6, shakeRadS = 0.4f))
        assertNull("auto preset stays auto when still", still.capture.shutterNs)
        val t = moving.capture.shutterNs!!
        assertTrue("shutter ${t}ns", t <= 4_000_000L)
        assertTrue(moving.notes.any { it.startsWith("Phone is moving") })
    }

    @Test fun movingPhoneInDimLightStaysBright() {
        // S25, dim room (EV 2.7), food preset at 2x, phone moving: the shake cap chose 1/400 s at
        // ISO 1591, about 4 stops under and a black viewfinder. It must fall back to auto exposure.
        val p = PresetLibrary.byId("food.restaurant")!!
        val r = engine.resolve(p, Conditions(LightingProfile.LOW_LIGHT, sceneEv100 = 2.7, shakeRadS = 0.4f))
        assertNull("no dark manual shutter", r.capture.shutterNs)
        assertTrue(r.notes.any { it.contains("too low for a fast shutter") })
    }

    @Test fun lowLightAvoidsDigitalZoom() {
        val p = PresetLibrary.byId("food.restaurant")!!
        val bright = engine.resolve(p, Conditions(LightingProfile.INDOOR_WARM, sceneEv100 = 8.0))
        val dim = engine.resolve(p, Conditions(LightingProfile.LOW_LIGHT, sceneEv100 = 3.0))
        if (bright.lens?.optical == false) assertTrue("dim ${dim.lens?.zoomRatio} < bright ${bright.lens?.zoomRatio}", dim.lens!!.zoomRatio < bright.lens!!.zoomRatio)
        assertTrue(dim.lens?.optical != false)
    }

    /** Single focus moves the lens only at a tap or the press, so the live view would stay at the old distance (S25: a sky photo out of focus in Food mode). */
    @Test fun noPresetHoldsAnOldFocusDistance() {
        for (p in PresetLibrary.all) assertTrue(p.id, p.capture.focus != com.s25studio.core.model.FocusStrategy.Single)
    }
}
