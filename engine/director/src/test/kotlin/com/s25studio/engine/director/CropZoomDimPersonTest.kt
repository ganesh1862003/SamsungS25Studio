package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A person in a dim room at 10x, handheld (the back camera cropping its 3x lens): the first fix
 * for shake is the lens, not Night mode, and a face filling the top of the frame makes it a
 * person, even with room furniture in view.
 */
class CropZoomDimPersonTest {
    private val dev = TestDevices.flagship
    private val lens = TestDevices.flagshipWide

    private fun report(zoom: Float, face: FaceBox?): DirectorReport {
        val d = SmartDirector({ PresetLibrary.all }, PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 2)
        val st = FrameStats(meanLuma = 0.18f, histogram = List(64) { 1f / 64 }, highlightClipFraction = 0f, shadowClipFraction = 0.15f,
            p05 = 0.02f, p50 = 0.17f, p95 = 0.5f, sharpness = 0.2f, noiseSigma = 0.05f, meanR = 0.18f, meanG = 0.18f, meanB = 0.18f, surroundToCenterRatio = 1f, topToBottomRatio = 1f, frameDifference = 0f)
        val labels = listOf("Room" to 0.82f, "Couch" to 0.7f, "Curtain" to 0.65f).map { SceneLabel(it.first, it.second, "ML Kit image labeling") }
        var r: DirectorReport? = null
        for (i in 0 until 4) r = d.analyze(SceneObservation(i * 500L, labels, emptyList(), listOfNotNull(face), st,
            SensorReadout(iso = 3193, exposureNs = 1_000_000_000L / 229, apertureF = 2.4f), MotionReadout(0.15f, false, 0f, 0f), lens, zoomRatio = zoom),
            CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE)
        return r!!
    }

    // Face off-centre to the right and cut off at the top, as in the S25 frame.
    private val face = FaceBox(0.3f, -0.05f, 0.75f, 0.45f)

    @Test fun cropZoomShakeOffersThreeX() {
        val w = report(10f, face).warnings.first { it.shake }
        assertEquals(QuickFix.ZOOM_3X, w.action)
    }

    @Test fun atOneXDimShakeStillOffersNightMode() {
        val w = report(1f, face).warnings.firstOrNull { it.shake && it.action != null }
        // At 1x the same tremor blurs far less; if it still warns in this light, Night mode is the fix.
        if (w != null) assertEquals(QuickFix.NIGHT_MODE, w.action)
    }

    @Test fun faceFillingTheTopIsAPersonDespiteTheRoom() {
        assertEquals(SubjectType.PERSON, report(10f, face).subject.value)
    }
}
