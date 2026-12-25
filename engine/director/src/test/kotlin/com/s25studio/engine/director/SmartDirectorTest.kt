package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import com.s25studio.engine.preset.PresetCategory
import org.junit.Assert.*
import org.junit.Test

class SmartDirectorTest {
    private val dev = TestDevices.flagship
    private fun director() = SmartDirector({ PresetLibrary.all }, PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 3)

    private fun stats(mean: Float = 0.45f, hi: Float = 0f, lo: Float = 0f, surround: Float = 1f, noise: Float = 0.005f) = FrameStats(
        meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi, shadowClipFraction = lo,
        p05 = 0.05f, p50 = mean, p95 = 0.9f, sharpness = 0.4f, noiseSigma = noise, meanR = mean, meanG = mean, meanB = mean,
        surroundToCenterRatio = surround, topToBottomRatio = 1f, frameDifference = 0f,
    )

    /** EV100 ~ 15 at f/1.8: 1/4000 s at ISO 50. */
    private val sunny = SensorReadout(iso = 50, exposureNs = 250_000L, apertureF = 1.8f, awbCct = 5600)
    /** EV100 ~ 5 indoor tungsten. */
    private val tungsten = SensorReadout(iso = 800, exposureNs = 33_000_000L, apertureF = 1.8f, awbCct = 3000)
    private val night = SensorReadout(iso = 3200, exposureNs = 100_000_000L, apertureF = 1.8f, awbCct = 4000)

    private fun obs(labels: List<Pair<String, Float>>, sensor: SensorReadout, faces: List<FaceBox> = emptyList(), st: FrameStats = stats(),
                    motion: MotionReadout? = null, ts: Long = 0) =
        SceneObservation(ts, labels.map { SceneLabel(it.first, it.second, "ML Kit labeling") }, emptyList(), faces, st, sensor, motion, TestDevices.flagshipWide)

    @Test fun foodIndoorsTungsten() {
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Food" to 0.9f, "Dessert" to 0.7f, "Table" to 0.6f), tungsten, ts = it * 100L), CaptureSettings(), ManualLocks()) }
        val rep = r!!
        assertEquals(SubjectType.FOOD, rep.subject.value)
        assertEquals(EnvironmentProfile.INDOOR, rep.environment.value)
        assertEquals(LightingProfile.INDOOR_WARM, rep.lighting.value)
        assertEquals(com.s25studio.engine.preset.PresetCategory.FOOD, rep.preset!!.category)
        assertTrue(rep.recommendations.any { it.key == "mode" })
        assertTrue(rep.recommendations.all { it.explanation.isNotBlank() && it.source.isNotBlank() })
    }

    @Test fun backlitPortrait() {
        val d = director()
        val face = FaceBox(0.4f, 0.3f, 0.6f, 0.55f)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Person" to 0.8f, "Sky" to 0.7f), sunny, listOf(face), stats(hi = 0.12f, surround = 2.4f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.PERSON, r!!.subject.value)
        assertEquals(LightingProfile.BACKLIT, r!!.lighting.value)
        assertEquals(CameraMode.HDR, r!!.resolved!!.mode)
        assertTrue(r!!.warnings.any { it.message.contains("washed out") })
    }

    @Test fun centredFaceAtATableIsThePersonAndTheBrightWindowGetsAFix() {
        // Synthetic stand-in for an S25 view (25 Dec): someone eating at a table by a bright window,
        // face in the middle, plate in front; it came out "Food" with "22% clipped white" and no button.
        val d = director()
        val face = FaceBox(0.43f, 0.3f, 0.62f, 0.45f)
        val day = SensorReadout(iso = 379, exposureNs = 10_000_000L, apertureF = 1.8f, awbCct = 4300)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Food" to 0.93f, "Meal" to 0.87f, "Fast food" to 0.86f, "Cuisine" to 0.86f, "Eating" to 0.7f, "Pizza" to 0.68f, "Lunch" to 0.63f),
            day, listOf(face), stats(hi = 0.22f, surround = 1.8f), ts = it * 100L).copy(regions = SceneRegions(0f, 0f, 0.14f)), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.PERSON, r!!.subject.value)
        val w = r!!.warnings.first { it.message.contains("washed out") }
        assertEquals(QuickFix.HDR_MODE, w.action)
        assertTrue(w.message, w.message.startsWith("Bright background"))
    }

    @Test fun plateAloneWithABrightSpotGetsLowerExposure() {
        val d = director()
        val day = SensorReadout(iso = 200, exposureNs = 10_000_000L, apertureF = 1.8f)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Food" to 0.9f, "Pizza" to 0.8f), day, st = stats(hi = 0.06f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.FOOD, r!!.subject.value)
        assertEquals(QuickFix.EV_DOWN, r!!.warnings.first { it.message.contains("washed out") }.action)
    }

    @Test fun nightSceneWarnsAboutNoiseAndShake() {
        val d = director()
        val r = d.analyze(obs(listOf("City" to 0.7f, "Night" to 0.8f), night, st = stats(mean = 0.15f, noise = 0.03f),
            motion = MotionReadout(0.2f, false, 0f, 0f)), CaptureSettings(), ManualLocks())
        assertEquals(LightingProfile.NIGHT, r.lighting.value)
        assertTrue(r.warnings.any { it.message.contains("noise", ignoreCase = true) })
        assertTrue(r.warnings.any { it.message.contains("shake", ignoreCase = true) })
    }

    @Test fun hysteresisPreventsFlicker() {
        val d = director()
        repeat(4) { d.analyze(obs(listOf("Food" to 0.9f), tungsten, ts = it * 100L), CaptureSettings(), ManualLocks()) }
        val blip = d.analyze(obs(listOf("Dog" to 0.6f), tungsten, ts = 500), CaptureSettings(), ManualLocks())
        assertEquals(SubjectType.FOOD, blip.subject.value)
        assertFalse(blip.sceneChanged)
    }

    @Test fun locksAreRespected() {
        val d = director()
        val cur = CaptureSettings(iso = 100, shutterNs = 10_000_000L, whiteBalance = WhiteBalance.Kelvin(5000))
        val r = d.analyze(obs(listOf("Bird" to 0.9f, "Sky" to 0.8f), sunny), cur, ManualLocks(whiteBalance = true, iso = true, shutter = true))
        val p = r.proposed!!
        assertEquals(WhiteBalance.Kelvin(5000), p.whiteBalance)
        assertEquals(100, p.iso)
        assertEquals(10_000_000L, p.shutterNs)
    }

    @Test fun everyManualSettingSurvivesARecalibration() {
        val d = director()
        val mine = CaptureSettings(iso = 400, shutterNs = 4_000_000L, whiteBalance = WhiteBalance.Kelvin(3200),
            focus = com.s25studio.core.model.FocusStrategy.Manual(2f), metering = com.s25studio.core.model.MeteringMode.SPOT,
            exposureCompensationEv = 0f)
        // A recalibration proposes completely different values...
        val proposal = CaptureSettings(iso = 50, shutterNs = 1_000_000L, whiteBalance = WhiteBalance.Auto,
            focus = com.s25studio.core.model.FocusStrategy.Continuous, metering = com.s25studio.core.model.MeteringMode.MATRIX)
        val locks = ManualLocks(iso = true, shutter = true, whiteBalance = true, focus = true, metering = true)
        val (out, skipped) = d.applyLocks(proposal, mine, locks)
        // ...and none of the user's values change.
        assertEquals(mine.iso, out.iso); assertEquals(mine.shutterNs, out.shutterNs)
        assertEquals(mine.whiteBalance, out.whiteBalance); assertEquals(mine.focus, out.focus); assertEquals(mine.metering, out.metering)
        assertTrue(skipped.containsAll(listOf("ISO", "Shutter", "White balance", "Focus", "Metering")))
        // Unlocked settings still follow the scene.
        val (free, _) = d.applyLocks(proposal, mine, ManualLocks(whiteBalance = true))
        assertEquals(50, free.iso); assertEquals(WhiteBalance.Kelvin(3200), free.whiteBalance)
    }

    @Test fun teaAndFoodOnWhiteTilesIsFoodNotSnow() {
        // Reported from a Galaxy S25: a cup of tea and a plate of food on a white tiled floor, indoors.
        val labels = listOf("Snow" to 0.62f, "Tableware" to 0.7f, "Cup" to 0.66f, "Food" to 0.55f, "Tile" to 0.5f)
        val s = SceneClassifier.subject(obs(labels, tungsten))
        assertEquals(SubjectType.FOOD, s.value)
        // Ice cream is not snow.
        assertEquals(SubjectType.FOOD, SceneClassifier.subject(obs(listOf("Ice cream" to 0.8f, "Dessert" to 0.6f), tungsten)).value)
        // Real snow outdoors in daylight is still snow.
        assertEquals(SubjectType.SNOW, SceneClassifier.subject(obs(listOf("Snow" to 0.9f, "Winter" to 0.7f), sunny)).value)
    }

    @Test fun horizonTip() {
        val d = director()
        val r = d.analyze(obs(listOf("Mountain" to 0.9f, "Sky" to 0.9f), sunny, motion = MotionReadout(0.01f, false, 4f, 0f)), CaptureSettings(), ManualLocks())
        assertTrue(r.composition.any { it.message.contains("Horizon") })
    }

    @Test fun cctEstimate() {
        val g = com.s25studio.engine.color.ColorMath.whiteBalanceGains(3200f)
        val k = SceneClassifier.cctFromAwbGains(g[0], g[2])
        assertTrue("k=$k", k in 3000..3400)
    }

    @Test fun noLabelsIsHonest() {
        val r = director().analyze(obs(emptyList(), SensorReadout()), CaptureSettings(), ManualLocks())
        assertEquals(SubjectType.GENERAL, r.subject.value)
        assertTrue(r.overallConfidence < 0.5f)
    }

    @Test fun lowConfidenceSuggestsNoModeOrPreset() {
        // Dark room, nothing recognised: report what was seen but don't push a mode.
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(emptyList(), SensorReadout(iso = 1563, exposureNs = 40_000_000L, apertureF = 2.2f, awbCct = 3700), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        val rep = r!!
        assertTrue("confidence ${rep.overallConfidence}", rep.overallConfidence < SmartDirector.MIN_SUGGEST_CONFIDENCE)
        assertNull(rep.preset)
        assertNull(rep.proposed)
        assertTrue(rep.recommendations.none { it.key == "mode" || it.key == "preset" })
    }

    @Test fun faceOnAPosterIsNotAPerson() {
        val d = director()
        val face = FaceBox(0.4f, 0.2f, 0.5f, 0.32f)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Poster" to 0.8f, "Art" to 0.6f), tungsten, listOf(face), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertNotEquals(SubjectType.PERSON, r!!.subject.value)
    }

    @Test fun heldSubjectSaysSo() {
        val d = director()
        val face = FaceBox(0.4f, 0.3f, 0.6f, 0.55f)
        repeat(4) { d.analyze(obs(listOf("Person" to 0.9f), tungsten, listOf(face), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        val r = d.analyze(obs(emptyList(), tungsten, ts = 500), CaptureSettings(), ManualLocks())
        assertEquals(SubjectType.PERSON, r.subject.value)
        assertTrue(r.subject.evidence.first(), r.subject.evidence.first().startsWith("Still showing person"))
    }

    @Test fun darkRoomIsNotSkyAndPointsToNightMode() {
        // Preview.5 on the S25: a dark room at ISO 7227, 1/25 s, 2x, handheld, labeled "Sky".
        val d = director()
        val dark = SensorReadout(iso = 7227, exposureNs = 40_000_000L, apertureF = 1.8f, awbCct = 4200)
        val st = stats(mean = 0.02f).copy(p95 = 0.05f)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Sky" to 0.6f), dark, st = st, motion = MotionReadout(0.3f, false, 0f, 0f), ts = it * 100L).copy(zoomRatio = 2f),
            CaptureSettings(), ManualLocks()) }
        val rep = r!!
        assertNotEquals(SubjectType.SKY, rep.subject.value)
        // Either no suggestion, or a Night-mode preset: never HDR or a daylight preset.
        assertTrue(rep.preset?.name ?: "none", rep.preset == null || rep.preset!!.mode == CameraMode.NIGHT)
        assertTrue(rep.warnings.first { it.severity == Severity.WARNING }.message.contains("Night mode"))
        assertTrue(rep.warnings.any { it.fix?.contains("Use 1x") == true })
    }

    @Test fun dimInteriorWithClippedDaylightIsMixedNotIndoor() {
        val d = director()
        val inRickshaw = SensorReadout(iso = 48, exposureNs = 33_000_000L, apertureF = 2.2f, awbCct = null, awbOff = true)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Vehicle" to 0.7f), inRickshaw, st = stats(mean = 0.4f, hi = 0.05f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertEquals(LightingProfile.MIXED, r!!.lighting.value)
    }

    @Test fun sunriseIsGoldenHourNotBrightSun() {
        // S25 at sunrise: EV100 12.9, AWB ~4400K, sun in frame.
        val d = director()
        val sunrise = SensorReadout(iso = 76, exposureNs = 318_000L, apertureF = 1.8f, awbCct = 4400)
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Sky" to 0.8f, "Road" to 0.6f), sunrise, st = stats(mean = 0.35f, hi = 0.005f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertEquals(LightingProfile.GOLDEN_HOUR, r!!.lighting.value)
    }

    @Test fun personSeenFromBehindIsAPersonNotAProduct() {
        // S25: a person standing in a lift, no face visible; labels are clothing.
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Jeans" to 0.85f, "Shirt" to 0.7f, "Pocket" to 0.6f, "Fashion good" to 0.55f), tungsten, ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.PERSON, r!!.subject.value)
    }

    @Test fun indoorFloorIsNotSkyAndNoDarkNag() {
        // S25, preview.16: a tiled floor at night, ISO 2019, 1/33 s, a bright clean preview, labelled "Sky".
        val room = SensorReadout(iso = 2019, exposureNs = 30_000_000L, apertureF = 1.8f, awbCct = 3900)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Sky" to 0.7f), room, st = stats(mean = 0.42f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertNotEquals(SubjectType.SKY, r!!.subject.value)
        assertTrue(r!!.warnings.none { it.message.startsWith("Very dark") })
    }

    @Test fun deskWithMonitorIsNotAVehicle() {
        // S25, preview.17: desk with a monitor and a laptop at EV 6.7 came out as "Vehicle".
        val office = SensorReadout(iso = 248, exposureNs = 10_000_000L, apertureF = 1.8f, awbCct = 4300)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Car" to 0.62f, "Vehicle" to 0.58f, "Computer" to 0.6f, "Desk" to 0.55f), office, ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertNotEquals(SubjectType.VEHICLE, r!!.subject.value)
    }

    @Test fun vehicleLabelsAloneIndoorsAreDiscounted() {
        val office = SensorReadout(iso = 248, exposureNs = 10_000_000L, apertureF = 1.8f, awbCct = 4300)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Vehicle" to 0.58f, "Room" to 0.6f), office, ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertNotEquals(SubjectType.VEHICLE, r!!.subject.value)
    }

    @Test fun nightStreetWithTheMoonIsNotAVehicle() {
        // S25, preview.28, 8:56 pm: street light, wires, trees and the moon (ISO 2756, 1/33 s), labelled "Vehicle".
        val street = SensorReadout(iso = 2756, exposureNs = 30_000_000L, apertureF = 1.8f, awbCct = 4700)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Vehicle" to 0.66f, "Car" to 0.6f, "Sky" to 0.62f, "Moon" to 0.55f, "Tree" to 0.5f), street, st = stats(mean = 0.3f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        assertNotEquals(SubjectType.VEHICLE, r!!.subject.value)
    }

    @Test fun aSmallVehicleAtTheEdgeDoesNotDecideTheScene() {
        val day = SensorReadout(iso = 50, exposureNs = 1_000_000L, apertureF = 1.8f, awbCct = 5500)
        val bike = DetectedObject(listOf(SceneLabel("Vehicle", 0.7f, "ML Kit objects")), 0.0f, 0.8f, 0.12f, 0.98f)
        val o = SceneObservation(0, listOf(SceneLabel("Tree", 0.7f, "ML Kit labeling"), SceneLabel("Plant", 0.6f, "ML Kit labeling")), listOf(bike), emptyList(), stats(), day, null, TestDevices.flagshipWide)
        assertNotEquals(SubjectType.VEHICLE, SceneClassifier.subject(o).value)
    }

    @Test fun aRealCarStillCounts() {
        val day = SensorReadout(iso = 50, exposureNs = 1_000_000L, apertureF = 1.8f, awbCct = 5500)
        val car = DetectedObject(listOf(SceneLabel("Car", 0.8f, "ML Kit objects")), 0.15f, 0.3f, 0.85f, 0.8f)
        val o = SceneObservation(0, listOf(SceneLabel("Car", 0.9f, "ML Kit labeling"), SceneLabel("Vehicle", 0.85f, "ML Kit labeling")), listOf(car), emptyList(), stats(), day, null, TestDevices.flagshipWide)
        assertEquals(SubjectType.VEHICLE, SceneClassifier.subject(o).value)
    }

    @Test fun imageNetVocabularyMapsDeskScene() {
        assertEquals("computer", ImageNetVocabulary.canonical(620)) // laptop
        assertEquals("computer", ImageNetVocabulary.canonical(664)) // monitor
        assertEquals("furniture", ImageNetVocabulary.canonical(526)) // desk
        assertEquals("dog", ImageNetVocabulary.canonical(207)) // golden retriever
        assertEquals("food", ImageNetVocabulary.canonical(963)) // pizza
        assertEquals("vehicle", ImageNetVocabulary.canonical(817)) // sports car
        val office = SensorReadout(iso = 248, exposureNs = 10_000_000L, apertureF = 1.8f, awbCct = 4300)
        val d = director()
        val labels = listOf(SceneLabel("Car", 0.6f, "ML Kit image labeling"), SceneLabel("computer", 0.45f, "EfficientNet: monitor"),
            SceneLabel("computer", 0.25f, "EfficientNet: laptop"), SceneLabel("furniture", 0.18f, "EfficientNet: desk"))
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(SceneObservation(it * 100L, labels, emptyList(), emptyList(), stats(), office, MotionReadout(0.01f, false, 0f, 0f), TestDevices.flagshipWide), CaptureSettings(), ManualLocks()) }
        assertEquals(SubjectType.PRODUCT, r!!.subject.value)
    }

    @Test fun shakeWarningOffersNightMode() {
        // S25 selfie in a dim bar: "Camera shake will blur this shot (~3 px at 1/25)" with no way to act on it.
        val dim = SensorReadout(iso = 2189, exposureNs = 40_000_000L, apertureF = 1.8f, awbCct = 2900)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Person" to 0.8f), dim, motion = MotionReadout(0.3f, false, 0f, 0f), ts = it * 100L), CaptureSettings(), ManualLocks()) }
        val w = r!!.warnings.first { it.message.startsWith("Camera shake") }
        assertEquals(QuickFix.NIGHT_MODE, w.action)
    }

    @Test fun sunriseThroughAWindowIsGoldenHourWithASuggestion() {
        // S25, 07:38: sun on the horizon through office glass. Labels Sky 93%, Sunset 69%, Wing 62%;
        // it came out "Sky · Overcast, not sure what this is". The live meter read the hazy frame dim.
        val sensor = SensorReadout(iso = 76, exposureNs = 1_117_000L, apertureF = 1.8f, awbCct = 5600)
        val d = director()
        var r: DirectorReport? = null
        repeat(4) { r = d.analyze(obs(listOf("Sky" to 0.93f, "Sunset" to 0.69f, "Wing" to 0.62f), sensor, ts = it * 100L).copy(meteredEv100 = 9.0), CaptureSettings(), ManualLocks()) }
        val rep = r!!
        assertEquals(LightingProfile.GOLDEN_HOUR, rep.lighting.value)
        assertNotNull("should suggest a preset", rep.preset)
        assertEquals(PresetCategory.TRAVEL_LANDSCAPE, rep.preset!!.category)
    }

    @Test fun darkManualExposureOffersMatchLight() {
        // S25 Pro Manual in a dim restaurant: ISO 99, 1/125 s (sets EV ~8.7) while the frame meters EV 4.7.
        val sensor = SensorReadout(iso = 99, exposureNs = 8_000_000L, apertureF = 1.8f, awbCct = 4400)
        val manual = CaptureSettings(iso = 99, shutterNs = 8_000_000L)
        val rep = director().analyze(obs(listOf("Chair" to 0.7f), sensor, st = stats(mean = 0.04f)).copy(meteredEv100 = 4.7), manual, ManualLocks())
        val w = rep.warnings.first()
        assertEquals(QuickFix.MATCH_LIGHT, w.action)
        assertTrue(w.message, w.message.contains("4 stops too dark"))
        // Auto exposure never gets this warning.
        val auto = director().analyze(obs(listOf("Chair" to 0.7f), sensor).copy(meteredEv100 = 4.7), CaptureSettings(), ManualLocks())
        assertTrue(auto.warnings.none { it.action == QuickFix.MATCH_LIGHT })
    }

    @Test fun moonInManualGetsExposeMoonNotTooDark() {
        // S25 Pro Manual at 3x, 1:06 am: ISO 937, 1/33 s; the moon a blown white disc in a dark sky,
        // and the card said "about 3 stops too dark" with Match light.
        val sensor = SensorReadout(iso = 937, exposureNs = 30_000_000L, apertureF = 2.4f, awbCct = 5800)
        val manual = CaptureSettings(iso = 937, shutterNs = 30_000_000L)
        val moonFrame = stats(mean = 0.12f, hi = 0.004f)
        val rep = director().analyze(obs(listOf("Sky" to 0.8f, "Moon" to 0.7f), sensor, st = moonFrame).copy(meteredEv100 = 1.0), manual, ManualLocks())
        val w = rep.warnings.first()
        assertEquals(QuickFix.EXPOSE_MOON, w.action)
        assertTrue(rep.warnings.none { it.action == QuickFix.MATCH_LIGHT })
        // Expose moon: base ISO and a fast shutter (Looney 11 + 1 stop at f/2.4 is about 1/1000 s).
        val tele = TestDevices.flagshipWide.copy(apertures = listOf(2.4f))
        val (iso, t) = com.s25studio.engine.exposure.ExposureEngine.moonExposure(tele)!!
        assertEquals(100, iso)
        assertTrue("shutter $t ns", t in 500_000L..2_000_000L)
    }

    @Test fun shakeInDecentLightDoesNotOfferNightMode() {
        // S25 front camera in a bright food court: ISO 47 at 1/33 s, EV ~8.4. Night mode was offered.
        val bright = SensorReadout(iso = 47, exposureNs = 30_303_030L, apertureF = 2.2f, awbCct = 5000)
        val rep = director().analyze(obs(listOf("Person" to 0.9f), bright, faces = listOf(FaceBox(0.1f, 0.2f, 0.4f, 0.5f)),
            motion = MotionReadout(0.3f, false, 0f, 0f)), CaptureSettings(), ManualLocks())
        val shake = rep.warnings.filter { it.shake }
        assertTrue(shake.isNotEmpty())
        assertTrue(shake.none { it.action == QuickFix.NIGHT_MODE })
        // In the dark it still does.
        val darkRep = director().analyze(obs(listOf("Person" to 0.9f), night, motion = MotionReadout(0.3f, false, 0f, 0f)), CaptureSettings(), ManualLocks())
        assertTrue(darkRep.warnings.any { it.shake && it.action == QuickFix.NIGHT_MODE })
    }
}
