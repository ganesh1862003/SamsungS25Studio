package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wrong labels on purpose: every scene with every misleading label set the classifiers are known to
 * produce (a cake as a vehicle, a room as a screen, a plate as a person...). A label alone must not
 * change what Auto Scene does to the exposure: people-shutter and merge timing need faces or people
 * pixels, and "screen" handling needs a confident screen in a dark room.
 */
class WrongLabelSweepTest {
    private val dev = TestDevices.flagship
    private val lens = TestDevices.flagshipWide

    private fun stats(mean: Float, hi: Float = 0f) = FrameStats(meanLuma = mean, histogram = List(64) { 1f / 64 }, highlightClipFraction = hi,
        shadowClipFraction = 0.05f, p05 = 0.03f, p50 = mean, p95 = if (hi > 0.02f) 1f else 0.85f, sharpness = 0.3f, noiseSigma = 0.02f,
        meanR = mean, meanG = mean, meanB = mean, surroundToCenterRatio = 1f, topToBottomRatio = 1f, frameDifference = 0f)

    private data class Scene(val name: String, val iso: Int, val den: Int, val st: FrameStats, val faces: List<FaceBox>, val zoom: Float = 1f)
    private val scenes = listOf(
        Scene("cake on a plate, dim room, 3x", 1361, 33, stats(0.3f, hi = 0.05f), emptyList(), 3f),
        Scene("plate of food, restaurant", 800, 33, stats(0.4f), emptyList()),
        Scene("person in a dim room, 10x", 3200, 229, stats(0.18f), listOf(FaceBox(0.3f, -0.05f, 0.75f, 0.45f)), 10f),
        Scene("street in daylight", 50, 1000, stats(0.5f, hi = 0.03f), emptyList()),
        Scene("desk with a laptop, office", 400, 60, stats(0.45f), emptyList()),
    )
    private val wrongLabels: Map<String, List<Pair<String, Float>>> = mapOf(
        "none" to emptyList(),
        "vehicle parts" to listOf("Wheel" to 0.89f, "Vehicle" to 0.88f, "Tire" to 0.8f, "Car" to 0.74f, "Bumper" to 0.63f),
        "person words" to listOf("Selfie" to 0.85f, "Smile" to 0.8f, "Person" to 0.75f),
        "screen words" to listOf("Television" to 0.85f, "Display device" to 0.8f, "Screen" to 0.75f),
        "night sky" to listOf("Moon" to 0.8f, "Night" to 0.85f, "Sky" to 0.7f),
        "food" to listOf("Food" to 0.93f, "Dessert" to 0.85f, "Cake" to 0.8f),
        "event" to listOf("Party" to 0.85f, "Concert" to 0.8f),
    )

    @Test fun aRealScreenInADarkRoomStillCounts() {
        // A lit TV in a dark living room: centre bright, edges dark, screen labels.
        val st = stats(0.15f, hi = 0.02f).copy(surroundToCenterRatio = 0.4f)
        val d = SmartDirector({ PresetLibrary.all }, PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 2)
        var r: DirectorReport? = null; var obs: SceneObservation? = null
        for (i in 0 until 4) {
            obs = SceneObservation(i * 500L, wrongLabels.getValue("screen words").map { SceneLabel(it.first, it.second, "ML Kit image labeling") }, emptyList(), emptyList(), st,
                SensorReadout(iso = 1600, exposureNs = 1_000_000_000L / 33, apertureF = 1.8f), MotionReadout(0.02f, false, 0f, 0f), lens)
            r = d.analyze(obs, CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE)
        }
        assertTrue("scene ${r!!.subject.value} ${r.subject.confidence}", AutoSceneGuard.screen(obs, r.subject.value, r.subject.confidence, r.sceneEv100))
    }

    @Test fun aLabelAloneNeverChangesTheExposurePath() {
        val problems = mutableListOf<String>()
        var n = 0
        for (sc in scenes) for ((name, labels) in wrongLabels) {
            n++
            val d = SmartDirector({ PresetLibrary.all }, PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 2)
            var r: DirectorReport? = null; var obs: SceneObservation? = null
            for (i in 0 until 4) {
                obs = SceneObservation(i * 500L, labels.map { SceneLabel(it.first, it.second, "ML Kit image labeling") }, emptyList(), sc.faces, sc.st,
                    SensorReadout(iso = sc.iso, exposureNs = 1_000_000_000L / sc.den, apertureF = 1.8f), MotionReadout(0.02f, false, 0f, 0f), lens, zoomRatio = sc.zoom)
                r = d.analyze(obs, CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE)
            }
            val where = "${sc.name} with labels '$name' (scene ${r!!.subject.value}, %.0f%%)".format(r.subject.confidence * 100)
            val people = AutoSceneGuard.people(obs, r.subject.value)
            if (people != sc.faces.isNotEmpty()) problems += "$where: people=$people"
            val screen = AutoSceneGuard.screen(obs, r.subject.value, r.subject.confidence, r.sceneEv100)
            if (screen) problems += "$where: treated as a screen in this light"
            if (name == "vehicle parts" && sc.name.startsWith("cake") && r.subject.value == SubjectType.VEHICLE &&
                r.overallConfidence >= SmartDirector.MIN_SUGGEST_CONFIDENCE) problems += "$where: still confidently a vehicle"
        }
        println("Wrong-label sweep: $n combinations, ${problems.size} problems"); problems.forEach { println("  $it") }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
