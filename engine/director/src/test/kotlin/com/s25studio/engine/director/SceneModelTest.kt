package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Assert.*
import org.junit.Test

/** The app's own scene model: its input, the averaging of its answers, and how far they are believed. */
class SceneModelTest {
    private val scenes = SceneVoteAverager.scenes
    private fun shares(vararg s: Pair<SubjectType, Float>): FloatArray {
        val rest = (1f - s.sumOf { it.second.toDouble() }.toFloat()) / (scenes.size - s.size)
        return FloatArray(scenes.size) { i -> s.firstOrNull { it.first == scenes[i] }?.second ?: rest }
    }
    private fun vote(vararg s: Pair<SubjectType, Float>) = shares(*s).let { p -> SceneModelVote(scenes.indices.associate { scenes[it] to p[it] }) }
    private fun labels(s: String) = s.split(", ").filter { it.isNotBlank() }.map { SceneLabel(it.substringBeforeLast(' '), it.substringAfterLast(' ').toFloat() / 100f, "ML Kit image labeling") }
    private fun obs(v: SceneModelVote?, l: String = "", faces: Int = 0, ev: Double = 7.0, t: Long = 0) = SceneObservation(t, labels(l), emptyList(),
        List(faces) { i -> FaceBox(0.1f + i * 0.25f, 0.3f, 0.25f + i * 0.25f, 0.5f) }, null, SensorReadout(), null, TestDevices.flagshipWide, meteredEv100 = ev, sceneModel = v)

    @Test fun everySceneHasOneOutput() = assertEquals(SubjectType.entries.toSet(), scenes.toSet().also { assertEquals(it.size, scenes.size) })

    @Test fun theWholeFrameIsShrunkWithoutSkippingPixels() {
        // Left half red, right half made of black and white columns, which must average to grey.
        val w = 640; val h = 480
        val px = IntArray(w * h) { i -> val x = i % w; if (x < w / 2) 0xFFFF0000.toInt() else if (x % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val n = 16; val p = SceneModelInput.planarRgb(px, w, h, n); val plane = n * n
        assertEquals(1f, p[0], 1e-5f); assertEquals(0f, p[plane], 1e-5f); assertEquals(0f, p[2 * plane], 1e-5f)
        for (c in 0..2) assertEquals(0.5f, p[c * plane + n - 1], 0.01f)
        assertEquals(3 * 224 * 224, SceneModelInput.planarRgb(px, w, h).size)
        SceneModelInput.planarRgb(IntArray(100 * 50), 100, 50) // smaller than the model's input
    }

    @Test fun oneOddFrameDoesNotRenameTheScene() {
        val a = SceneVoteAverager(); var t = 0L
        repeat(5) { a.add(shares(SubjectType.FOOD to 0.8f), t); t += 200 }
        val odd = a.add(shares(SubjectType.VEHICLE to 0.9f), t)!!; t += 200
        assertEquals(SubjectType.FOOD, odd.shares.maxBy { it.value }.key)
        repeat(3) { a.add(shares(SubjectType.VEHICLE to 0.9f), t); t += 200 }
        assertEquals("a real change is followed within a second", SubjectType.VEHICLE, a.add(shares(SubjectType.VEHICLE to 0.9f), t)!!.shares.maxBy { it.value }.key)
        assertEquals("after a pause the average starts again", SubjectType.SNOW, a.add(shares(SubjectType.SNOW to 0.9f), t + 5000)!!.shares.maxBy { it.value }.key)
        assertNull("a broken answer is ignored", a.add(FloatArray(scenes.size) { Float.NaN }, t))
        assertNull(a.add(FloatArray(3), t))
    }

    @Test fun aSureModelNamesTheScene() {
        assertEquals(SubjectType.FOOD, SceneClassifier.subject(obs(vote(SubjectType.FOOD to 0.9f), "Wheel 89, Vehicle 88, Tire 80, Car 74, Bumper 63")).value)
        assertEquals(SubjectType.DRINK, SceneClassifier.subject(obs(vote(SubjectType.DRINK to 0.9f), "Tableware 70, Food 60")).value)
        assertEquals(SubjectType.CITYSCAPE, SceneClassifier.subject(obs(vote(SubjectType.CITYSCAPE to 0.9f), "Building 90, Skyscraper 85", ev = 14.0)).value)
        assertTrue(SceneClassifier.subject(obs(vote(SubjectType.DRINK to 0.9f))).evidence.first().startsWith("Scene model: "))
    }

    @Test fun anUnsureModelStaysUnclear() {
        val s = SceneClassifier.subject(obs(vote(SubjectType.PRODUCT to 0.3f, SubjectType.FOOD to 0.28f, SubjectType.DRINK to 0.25f)))
        assertTrue("$s", s.confidence < SmartDirector.MIN_SCENE_PROBABILITY)
    }

    @Test fun oneOrTwoFacesAreAPersonUnlessTheModelIsSureOfAGroup() {
        assertEquals(SubjectType.PERSON, SceneClassifier.subject(obs(vote(SubjectType.PERSON to 0.4f, SubjectType.GROUP to 0.45f), "Smile 70", faces = 2)).value)
        assertEquals(SubjectType.GROUP, SceneClassifier.subject(obs(vote(SubjectType.GROUP to 0.9f), "Team 70", faces = 2)).value)
    }

    @Test fun aVeryDarkFrameIsStillNotNamed() {
        val dark = FrameStats(0.03f, List(64) { 1f / 64 }, 0f, 0.5f, 0f, 0.02f, 0.08f, 0.1f, 0.03f, 0.03f, 0.03f, 0.03f, 1f, 1f, 0f)
        assertEquals(SubjectType.GENERAL, SceneClassifier.subject(obs(vote(SubjectType.SKY to 0.9f)).copy(stats = dark)).value)
    }

    @Test fun aScreenInADarkRoomIsRecognisedFromTheModelAlone() {
        val room = FrameStats(0.2f, List(64) { 1f / 64 }, 0f, 0f, 0.01f, 0.1f, 0.8f, 0.3f, 0.01f, 0.2f, 0.2f, 0.2f, 0.3f, 1f, 0f)
        assertEquals(SubjectType.SCREEN, SceneClassifier.subject(obs(vote(SubjectType.SCREEN to 0.6f), "Room 60", ev = 4.0).copy(stats = room)).value)
    }

    @Test fun theShownNameFollowsARealChangeWithinTwoSecondsAndIgnoresABlip() {
        val d = SmartDirector({ PresetLibrary.all }, PresetEngine(TestDevices.flagship, ModeCompatibility(TestDevices.flagship, true)))
        var t = 0L
        fun tick(v: SceneModelVote): SubjectType { t += 500; return d.analyze(obs(v, t = t), CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE).subject.value }
        repeat(4) { tick(vote(SubjectType.FOOD to 0.85f)) }
        assertEquals(SubjectType.FOOD, tick(vote(SubjectType.PLANT to 0.85f)))
        assertEquals(SubjectType.FOOD, tick(vote(SubjectType.FOOD to 0.85f)))
        var n = 0
        while (tick(vote(SubjectType.PLANT to 0.85f)) != SubjectType.PLANT) { n++; assertTrue("still ${n * 500} ms later", n < 4) }
    }
}
