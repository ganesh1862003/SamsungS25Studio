package com.s25studio.engine.director

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test

/** Real-world situations the camera card should give a photographer's advice for. */
class ExpertAdvisorTest {
    private fun st(
        mean: Float = 0.45f, hi: Float = 0f, p50: Float = mean, surround: Float = 1f, topBottom: Float = 1f,
        spotX: Float = -1f, spotY: Float = -1f, box: Float = 0f, glow: Float = 0f, edge: Float = 0f, side: String = "", diff: Float = 0f,
    ) = FrameStats(
        meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi, shadowClipFraction = 0f,
        p05 = 0.02f, p50 = p50, p95 = 0.9f, sharpness = 0.4f, noiseSigma = 0.01f, meanR = mean, meanG = mean, meanB = mean,
        surroundToCenterRatio = surround, topToBottomRatio = topBottom, frameDifference = diff,
        brightSpotX = spotX, brightSpotY = spotY, brightSpotBox = box, glow = glow, edgeGlare = edge, glareSide = side,
    )
    private fun obs(s: FrameStats, zoom: Float = 1f, labels: List<String> = emptyList(), faces: List<FaceBox> = emptyList(), objects: List<DetectedObject> = emptyList(),
                    motion: MotionReadout? = null, sensor: SensorReadout = SensorReadout(), lens: LensInfo? = null, regions: SceneRegions? = null) =
        SceneObservation(0, labels.map { SceneLabel(it, 0.8f, "test") }, objects, faces, s, sensor, motion, lens, zoom, regions = regions)
    private val tripod = MotionReadout(0.002f, true, 0f, 0f)
    private val handheld = MotionReadout(0.05f, false, 0f, 0f)
    private fun advise(o: SceneObservation, subject: SubjectType = SubjectType.GENERAL, light: LightingProfile = LightingProfile.MIXED,
                       env: EnvironmentProfile = EnvironmentProfile.OUTDOOR, ev: Double? = 10.0, cur: CaptureSettings = CaptureSettings(),
                       speed: Float = 0f, mode: CameraMode? = CameraMode.AUTO_SCENE) =
        ExpertAdvisor.advise(o, subject, light, env, ev, cur, speed, mode)

    @Test fun moonAt1xSaysUse3xThenExposeForIt() {
        // The user's wires-and-moon shot: 1x, Auto, the moon a tiny white disc high in a dark sky.
        val tips = advise(obs(st(mean = 0.08f, hi = 0.0004f, spotX = 0.6f, spotY = 0.2f, box = 0.0006f), labels = listOf("Moon", "Sky")),
            SubjectType.NIGHT_SKY, LightingProfile.NIGHT, ev = 1.0)
        assertEquals(QuickFix.ZOOM_3X, tips[0].action)
        assertEquals(QuickFix.EXPOSE_MOON, tips[1].action)
    }

    @Test fun moonAt3xOnlyNeedsExposure() {
        val tips = advise(obs(st(mean = 0.1f, hi = 0.004f, spotX = 0.5f, spotY = 0.45f, box = 0.006f), zoom = 3f, labels = listOf("Moon")), SubjectType.NIGHT_SKY, LightingProfile.NIGHT, ev = 1.0)
        assertEquals(QuickFix.EXPOSE_MOON, tips.first().action)
        assertTrue(tips.none { it.action == QuickFix.ZOOM_3X })
    }

    @Test fun moonAlreadyExposedGetsNoExposeTip() {
        val tips = advise(obs(st(mean = 0.01f, hi = 0f, spotX = -1f), zoom = 3f, labels = listOf("Moon")), SubjectType.NIGHT_SKY, LightingProfile.NIGHT,
            cur = CaptureSettings(iso = 100, shutterNs = 1_000_000L))
        assertTrue(tips.none { it.action == QuickFix.EXPOSE_MOON })
    }

    @Test fun streetLampLowInFrameIsNotCalledTheMoon() {
        // A lamp near the bottom of a dark street: no moon label, low in the frame.
        val tips = advise(obs(st(mean = 0.12f, hi = 0.003f, spotX = 0.3f, spotY = 0.85f, box = 0.004f)), light = LightingProfile.NIGHT, ev = 3.0)
        assertTrue(tips.none { it.action == QuickFix.ZOOM_3X || it.action == QuickFix.EXPOSE_MOON })
    }

    @Test fun haloAroundLightSuggestsWipingTheLens() {
        val tips = advise(obs(st(mean = 0.15f, hi = 0.002f, spotX = 0.5f, spotY = 0.5f, box = 0.003f, glow = 0.6f)), light = LightingProfile.NIGHT)
        assertTrue(tips.any { "wipe the lens" in it.message })
    }

    @Test fun lampAtTheEdgeSuggestsTurningAway() {
        val tips = advise(obs(st(mean = 0.3f, edge = 0.08f, side = "right")), env = EnvironmentProfile.INDOOR)
        assertTrue(tips.first().message.contains("right edge"))
    }

    @Test fun backlitFaceSuggestsHdr() {
        val face = FaceBox(0.4f, 0.3f, 0.6f, 0.55f)
        val tips = advise(obs(st(mean = 0.6f, surround = 2.5f), faces = listOf(face)), SubjectType.PERSON, LightingProfile.BACKLIT)
        assertEquals(QuickFix.HDR_MODE, tips.first().action)
    }

    @Test fun faceAtUltraWideEdgeSuggests1x() {
        val face = FaceBox(0.85f, 0.4f, 0.97f, 0.55f)
        val tips = advise(obs(st(), zoom = 0.6f, faces = listOf(face)), SubjectType.PERSON, LightingProfile.SHADE)
        assertTrue(tips.any { it.action == QuickFix.ZOOM_1X })
    }

    @Test fun closeSelfieStylePortraitAt1xSuggests2x() {
        val face = FaceBox(0.3f, 0.2f, 0.7f, 0.6f)
        val tips = advise(obs(st(), faces = listOf(face)), SubjectType.PERSON, LightingProfile.SHADE)
        assertTrue(tips.any { it.action == QuickFix.ZOOM_2X })
    }

    @Test fun sunsetWithSunInViewSuggestsMinusEv() {
        val tips = advise(obs(st(mean = 0.45f, hi = 0.01f)), SubjectType.LANDSCAPE, LightingProfile.GOLDEN_HOUR)
        assertEquals(QuickFix.EV_DOWN, tips.first().action)
        // Once applied, the tip goes away.
        assertTrue(advise(obs(st(mean = 0.45f, hi = 0.01f)), SubjectType.LANDSCAPE, LightingProfile.GOLDEN_HOUR, cur = CaptureSettings(exposureCompensationEv = -0.7f))
            .none { it.action == QuickFix.EV_DOWN })
    }

    @Test fun brightSkyDarkGroundSuggestsHdr() {
        val tips = advise(obs(st(mean = 0.5f, hi = 0.05f, topBottom = 3.5f)), SubjectType.LANDSCAPE, LightingProfile.BRIGHT_SUN, ev = 14.0)
        assertTrue(tips.any { it.action == QuickFix.HDR_MODE })
    }

    @Test fun snowSuggestsPlusEv() {
        val tips = advise(obs(st(mean = 0.62f)), SubjectType.SNOW, LightingProfile.BRIGHT_SUN, ev = 15.0)
        assertTrue(tips.any { it.action == QuickFix.EV_UP })
    }

    @Test fun smallCentralSubjectSuggestsZoom() {
        val bird = DetectedObject(listOf(SceneLabel("Bird", 0.8f, "test")), 0.47f, 0.47f, 0.53f, 0.53f)
        val tips = advise(obs(st(), objects = listOf(bird)), SubjectType.PET, LightingProfile.SHADE)
        assertTrue(tips.any { it.action == QuickFix.ZOOM_3X })
    }

    @Test fun ordinaryWellLitRoomGetsNoNoise() {
        // An evenly lit indoor frame: nothing to say, so the card keeps the scene suggestion.
        assertTrue(advise(obs(st(mean = 0.45f)), SubjectType.INTERIOR, LightingProfile.MIXED, EnvironmentProfile.INDOOR, ev = 7.0).isEmpty())
    }

    @Test fun everyTipSaysWhatItSaw() {
        val tips = advise(obs(st(mean = 0.08f, hi = 0.0004f, spotX = 0.6f, spotY = 0.2f, box = 0.0006f, glow = 0.5f, edge = 0.05f, side = "top"), labels = listOf("Moon")),
            SubjectType.NIGHT_SKY, LightingProfile.NIGHT, ev = 1.0)
        assertTrue(tips.size >= 3)
        tips.forEach { assertTrue(it.why.isNotBlank()) }
    }

    // ---- Setups from published pro settings (docs/PRO_SETTINGS.md) ----

    @Test fun runningDogGetsSportsMode() {
        // Nikon: 1/500 s or faster for running dogs.
        val t = advise(obs(st(), motion = handheld), SubjectType.PET, LightingProfile.BRIGHT_SUN, speed = 0.4f)
        assertTrue(t.any { it.action == QuickFix.SWITCH_MODE && it.mode == CameraMode.SPORTS })
    }

    @Test fun birdInFlightGetsBirdsMode() {
        val t = advise(obs(st(diff = 0.08f), zoom = 3f), SubjectType.BIRD, LightingProfile.OVERCAST)
        assertTrue(t.any { it.mode == CameraMode.BIRDS })
    }

    @Test fun alreadyInSportsModeNoRepeat() {
        val t = advise(obs(st(), motion = handheld), SubjectType.PET, LightingProfile.BRIGHT_SUN, speed = 0.4f, mode = CameraMode.SPORTS)
        assertTrue(t.none { it.mode == CameraMode.SPORTS })
    }

    @Test fun stillPersonGetsNoSportsTip() {
        val t = advise(obs(st(), motion = handheld), SubjectType.PERSON, LightingProfile.SHADE)
        assertTrue(t.none { it.mode == CameraMode.SPORTS })
    }

    @Test fun foodShotFromEyeLevelSuggests45Degrees() {
        // Verdinelli (Nikon): start at 45 degrees.
        val t = advise(obs(st(), motion = MotionReadout(0.01f, false, 0f, 5f)), SubjectType.FOOD, LightingProfile.MIXED, EnvironmentProfile.INDOOR, 7.0)
        assertTrue(t.any { "45 degrees" in it.message && it.mode == CameraMode.FOOD })
    }

    @Test fun drinkFromAboveSuggestsTheSide() {
        val t = advise(obs(st(), motion = MotionReadout(0.01f, false, 0f, 85f)), SubjectType.DRINK, LightingProfile.MIXED, EnvironmentProfile.INDOOR, 7.0)
        assertTrue(t.any { "from the side" in it.message })
    }

    @Test fun stageWithLitPerformerExposesForThem() {
        // Kamiiisaka (Canon): 1/250 s at ISO 3200, metered for the performer.
        val face = FaceBox(0.45f, 0.3f, 0.55f, 0.45f)
        val t = advise(obs(st(mean = 0.12f, surround = 0.2f), faces = listOf(face)), SubjectType.EVENT, LightingProfile.MIXED, EnvironmentProfile.INDOOR, 6.3)
        assertEquals(QuickFix.EV_DOWN, t.first { "Stage" in it.message }.action)
    }

    @Test fun fireworksOnTripodGetLongExposureHandheldGetAdvice() {
        val still = advise(obs(st(mean = 0.1f), motion = tripod), SubjectType.FIREWORKS, LightingProfile.NIGHT, ev = 4.0)
        assertEquals(CameraMode.LONG_EXPOSURE, still.first().mode)
        val hand = advise(obs(st(mean = 0.1f), motion = handheld), SubjectType.FIREWORKS, LightingProfile.NIGHT, ev = 4.0)
        assertTrue(hand.any { "resting still" in it.message && it.action == null })
    }

    @Test fun darkSkyOnTripodGetsAstroButNotWithTheMoon() {
        val stars = advise(obs(st(mean = 0.03f), motion = tripod), SubjectType.NIGHT_SKY, LightingProfile.NIGHT, ev = -5.0)
        assertTrue(stars.any { it.mode == CameraMode.ASTRO })
        val moon = advise(obs(st(mean = 0.05f, hi = 0.001f, spotX = 0.5f, spotY = 0.3f, box = 0.002f), motion = tripod, labels = listOf("Moon")), SubjectType.NIGHT_SKY, LightingProfile.NIGHT, ev = -2.0)
        assertTrue(moon.none { it.mode == CameraMode.ASTRO })
    }

    @Test fun waterOnTripodGetsLongExposure() {
        val t = advise(obs(st(), motion = tripod, regions = SceneRegions(0.2f, 0.3f, 0f)), SubjectType.LANDSCAPE, LightingProfile.OVERCAST, ev = 12.0)
        assertTrue(t.any { it.mode == CameraMode.LONG_EXPOSURE && "silky" in it.message })
    }

    @Test fun nightStreetOnTripodGetsTrails() {
        val t = advise(obs(st(mean = 0.15f), motion = tripod), SubjectType.CITYSCAPE, LightingProfile.NIGHT, ev = 3.0)
        assertTrue(t.any { it.mode == CameraMode.LONG_EXPOSURE && "trails" in it.message })
    }

    @Test fun groupGetsBurst() {
        val f = (0 until 4).map { FaceBox(0.1f + it * 0.2f, 0.4f, 0.2f + it * 0.2f, 0.5f) }
        assertTrue(advise(obs(st(), faces = f), SubjectType.GROUP, LightingProfile.SHADE).any { it.mode == CameraMode.BURST })
    }

    @Test fun tooCloseToFocusSuggests2x() {
        // The S25 main lens focuses from about 10 cm (10 diopters).
        val lens = TestDevices.flagshipWide
        val t = advise(obs(st(), sensor = SensorReadout(focusDistanceDiopters = 10f), lens = lens), SubjectType.PLANT, LightingProfile.SHADE)
        assertEquals(QuickFix.ZOOM_2X, t.first().action)
        assertTrue(t.first().message.contains("10 cm"))
    }

    @Test fun skewedDocumentSaysHoldFlat() {
        val t = advise(obs(st(), motion = MotionReadout(0.01f, false, 0f, 40f)), SubjectType.TEXT_DOCUMENT, LightingProfile.MIXED, EnvironmentProfile.INDOOR, 7.0)
        assertTrue(t.any { "flat over the page" in it.message })
    }

    @Test fun tenXSaysItIsACrop() {
        val t = advise(obs(st(), zoom = 10f), SubjectType.GENERAL, LightingProfile.OVERCAST)
        assertTrue(t.any { "crop of the 3x lens" in it.message && it.action == QuickFix.ZOOM_3X })
        assertTrue(advise(obs(st(), zoom = 3f), SubjectType.GENERAL, LightingProfile.OVERCAST).none { "crop" in it.message })
    }
}
