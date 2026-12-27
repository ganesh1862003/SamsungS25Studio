package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smart Director in the situations people shoot, on the back and front camera, in Auto Scene and
 * a few other modes. The card shows a warning's message (and a button when there is one), so every
 * warning must say what to do in plain words, or come with a button, and never use camera jargon.
 */
class DirectorSweepTest {
    private val dev = TestDevices.flagship
    private val front = TestDevices.flagshipWide.copy(cameraId = "1", facing = LensFacing.FRONT, apertures = listOf(2.2f), opticalStabilization = false)

    private fun stats(mean: Float, hi: Float = 0f, lo: Float = 0f, p50: Float = mean, surround: Float = 1f, top: Float = 1f, diff: Float = 0f) = FrameStats(
        meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi, shadowClipFraction = lo,
        p05 = if (lo > 0.1f) 0f else 0.04f, p50 = p50, p95 = if (hi > 0.02f) 1f else 0.85f, sharpness = 0.4f, noiseSigma = 0.01f,
        meanR = mean, meanG = mean, meanB = mean, surroundToCenterRatio = surround, topToBottomRatio = top, frameDifference = diff)

    private data class Case(val name: String, val labels: List<Pair<String, Float>>, val faces: Int, val iso: Int, val shutterDen: Int,
                            val st: FrameStats, val shake: Float = 0.02f, val tripod: Boolean = false, val objectsMoving: Boolean = false)

    private val cases = listOf(
        Case("bright sun, landscape", listOf("Sky" to 0.9f, "Mountain" to 0.8f), 0, 25, 4000, stats(0.55f, hi = 0.03f)),
        Case("backlit face by a window", listOf("Person" to 0.8f), 1, 250, 125, stats(0.5f, hi = 0.18f, p50 = 0.42f, surround = 2.2f)),
        Case("people at a table by a window", listOf("Food" to 0.93f, "Meal" to 0.87f, "Eating" to 0.7f), 1, 380, 100, stats(0.5f, hi = 0.22f, p50 = 0.45f)),
        Case("plate with a bright spot", listOf("Food" to 0.9f), 0, 200, 100, stats(0.5f, hi = 0.06f)),
        Case("dim room", listOf("Room" to 0.8f), 0, 2500, 25, stats(0.15f, lo = 0.2f)),
        Case("night street, handheld", listOf("Night" to 0.8f, "Street" to 0.7f), 0, 3200, 15, stats(0.1f, lo = 0.4f), shake = 0.06f),
        Case("night street, moving", listOf("Night" to 0.8f), 0, 2000, 25, stats(0.12f, lo = 0.3f), shake = 0.3f),
        Case("moving car, front camera", listOf("Sitting" to 0.88f, "Vehicle" to 0.83f), 1, 250, 60, stats(0.5f, hi = 0.17f, p50 = 0.42f), shake = 0.25f),
        Case("moving child", listOf("Child" to 0.8f), 1, 400, 60, stats(0.45f, diff = 0.1f), objectsMoving = true),
        Case("close-up flower", listOf("Flower" to 0.9f, "Petal" to 0.8f), 0, 100, 250, stats(0.45f)),
        Case("group of four", listOf("Team" to 0.8f, "Smile" to 0.8f), 4, 300, 125, stats(0.45f)),
        Case("person in a dim room, handheld", listOf("Room" to 0.8f), 1, 3200, 60, stats(0.15f, lo = 0.2f), shake = 0.05f),
        Case("tripod at night, sky", listOf("Sky" to 0.5f), 0, 3200, 4, stats(0.05f, lo = 0.6f), shake = 0.002f, tripod = true),
    )

    private val jargon = listOf("clipped", "clipping", "ev100", " px", "metering", "histogram", "iso to spare")
    private val remedyWords = listOf("tap", "hold", "use", "turn", "move", "brace", "switch", "tilt", "step", "wait", "lower", "raise")

    @Test fun everyWarningSaysWhatToDoInPlainWords() {
        val problems = mutableListOf<String>()
        var reports = 0
        for (c in cases) for (lens in listOf(TestDevices.flagshipWide, front)) for (zoom in if (lens === front) listOf(1f) else listOf(1f, 3f, 10f))
        for (mode in listOf(CameraMode.AUTO_SCENE, CameraMode.PORTRAIT, CameraMode.FOOD, CameraMode.NIGHT, CameraMode.SPORTS, CameraMode.HDR)) {
            val d = SmartDirector({ PresetLibrary.all }, PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 2)
            val faces = List(c.faces) { i -> FaceBox(0.42f + i * 0.12f - (c.faces - 1) * 0.06f, 0.3f, 0.52f + i * 0.12f - (c.faces - 1) * 0.06f, 0.42f) }
            val motion = MotionReadout(c.shake, c.tripod, 0f, if (c.name.contains("sky")) -60f else 0f)
            var r: DirectorReport? = null
            for (i in 0 until 4) {
                val objs = if (c.objectsMoving) listOf(DetectedObject(listOf(SceneLabel("Person", 0.8f, "ML Kit object detection")),
                    0.2f + i * 0.08f, 0.3f, 0.4f + i * 0.08f, 0.7f, trackingId = 7)) else emptyList()
                val o = SceneObservation(i * 500L, c.labels.map { SceneLabel(it.first, it.second, "ML Kit labeling") }, objs, faces, c.st,
                    SensorReadout(iso = c.iso, exposureNs = 1_000_000_000L / c.shutterDen, apertureF = lens.apertures.first()), motion, lens, zoomRatio = zoom)
                r = d.analyze(o, CaptureSettings(), ManualLocks(), mode)
            }
            reports++
            if (c.faces in 1..2 && mode == CameraMode.AUTO_SCENE && r!!.subject.value !in setOf(SubjectType.PERSON, SubjectType.GROUP, SubjectType.FOOD, SubjectType.VEHICLE))
                problems += "${c.name} / %.0fx: a clear face, but the scene is ${r.subject.value}".format(zoom)
            for (w in r!!.warnings) {
                val where = "${c.name} / ${lens.facing.name.lowercase()} %.0fx / ${mode.title}".format(zoom)
                // Past the 3x lens the crop is the problem: the first fix is the lens, not Night mode.
                if (zoom > 3.5f && w.shake && w.action == QuickFix.NIGHT_MODE) problems += "$where: offers Night mode for shake at a crop zoom"
                val m = w.message.lowercase()
                // The card's button must be there and do something, at this zoom and in this mode.
                val stops = if (lens === front) listOf(1f) else listOf(0.6f, 1f, 2f, 3f, 10f)
                if (w.action?.usable(zoom, mode, stops) == false) problems += "$where: \"${w.message}\" but ${w.action} does nothing here"
                jargon.firstOrNull { m.contains(it) }?.let { problems += "$where: jargon '$it' in \"${w.message}\"" }
                if (w.severity == Severity.WARNING && w.action == null && remedyWords.none { m.contains(it) })
                    problems += "$where: \"${w.message}\" has no button and doesn't say what to do"
            }
            for (t in r.expert) if (t.action == QuickFix.ZOOM_3X && t.action?.usable(zoom, mode, listOf(0.6f, 1f, 2f, 3f, 10f)) == false) problems += "${c.name} %.0fx: tip \"${t.message}\" has no working button".format(zoom)
            for (t in r.expert) t.message.lowercase().let { m -> jargon.firstOrNull { m.contains(it) }?.let { problems += "${c.name}: tip jargon '$it' in \"${t.message}\"" } }
        }
        println("Director sweep: $reports reports, ${problems.size} problems"); problems.distinct().forEach { println("  $it") }
        assertTrue(problems.distinct().take(40).joinToString("\n"), problems.isEmpty())
    }
}
