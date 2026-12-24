package com.s25studio.engine.director

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test

/** Real-world situations the camera card should give a photographer's advice for. */
class ExpertAdvisorTest {
    private fun st(
        mean: Float = 0.45f, hi: Float = 0f, p50: Float = mean, surround: Float = 1f, topBottom: Float = 1f,
        spotX: Float = -1f, spotY: Float = -1f, box: Float = 0f, glow: Float = 0f, edge: Float = 0f, side: String = "",
    ) = FrameStats(
        meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi, shadowClipFraction = 0f,
        p05 = 0.02f, p50 = p50, p95 = 0.9f, sharpness = 0.4f, noiseSigma = 0.01f, meanR = mean, meanG = mean, meanB = mean,
        surroundToCenterRatio = surround, topToBottomRatio = topBottom, frameDifference = 0f,
        brightSpotX = spotX, brightSpotY = spotY, brightSpotBox = box, glow = glow, edgeGlare = edge, glareSide = side,
    )
    private fun obs(s: FrameStats, zoom: Float = 1f, labels: List<String> = emptyList(), faces: List<FaceBox> = emptyList(), objects: List<DetectedObject> = emptyList()) =
        SceneObservation(0, labels.map { SceneLabel(it, 0.8f, "test") }, objects, faces, s, zoomRatio = zoom)
    private fun advise(o: SceneObservation, subject: SubjectType = SubjectType.GENERAL, light: LightingProfile = LightingProfile.MIXED,
                       env: EnvironmentProfile = EnvironmentProfile.OUTDOOR, ev: Double? = 10.0, cur: CaptureSettings = CaptureSettings()) =
        ExpertAdvisor.advise(o, subject, light, env, ev, cur)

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
}
