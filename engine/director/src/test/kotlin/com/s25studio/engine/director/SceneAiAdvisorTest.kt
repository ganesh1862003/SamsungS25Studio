package com.s25studio.engine.director

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test

class SceneAiAdvisorTest {
    private fun steadyAsk(a: SceneAiAdvisor, t: Long, available: Boolean = true, subject: SubjectType = SubjectType.GENERAL, conf: Float = 0.3f): Boolean {
        a.shouldAsk(t - 1500, available, subject, conf, 0.01f, 0.01f)
        return a.shouldAsk(t, available, subject, conf, 0.01f, 0.01f)
    }

    @Test fun asksOnlyWhenSteadyUnsureAndAvailable() {
        assertTrue(steadyAsk(SceneAiAdvisor(), 100_000))
        assertFalse("model missing", steadyAsk(SceneAiAdvisor(), 100_000, available = false))
        assertFalse("models are sure", steadyAsk(SceneAiAdvisor(), 100_000, subject = SubjectType.FOOD, conf = 0.8f))
        val shaky = SceneAiAdvisor()
        assertFalse(shaky.shouldAsk(100_000, true, SubjectType.GENERAL, 0.3f, 0.5f, 0.01f))
        assertEquals("view not steady", shaky.lastSkip)
        // Just became steady: wait a moment first.
        assertFalse(shaky.shouldAsk(100_500, true, SubjectType.GENERAL, 0.3f, 0.01f, 0.01f))
    }

    @Test fun oneQuestionAtATimeAndNotTooOften() {
        val a = SceneAiAdvisor(minIntervalMs = 20_000)
        assertTrue(steadyAsk(a, 100_000)); a.started(100_000)
        assertFalse(steadyAsk(a, 103_000)); assertEquals("waiting for the last answer", a.lastSkip)
        assertNotNull(a.finished(104_000, "SCENE: SCREEN\nCONFIDENCE: 80\nWHY: film in a cinema", "Nano"))
        assertFalse(steadyAsk(a, 110_000))
        assertTrue(steadyAsk(a, 121_000))
    }

    @Test fun busyBacksOffAndQuotaPausesForAnHour() {
        val a = SceneAiAdvisor(minIntervalMs = 0)
        a.started(0); a.failed(0, SceneAiAdvisor.Failure.BUSY)
        assertFalse(steadyAsk(a, 5_000)); assertTrue(steadyAsk(a, 11_000))
        a.started(11_000); a.failed(11_000, SceneAiAdvisor.Failure.BUSY) // second busy: 20 s
        assertFalse(steadyAsk(a, 25_000)); assertTrue(steadyAsk(a, 32_000))
        a.started(32_000); a.failed(32_000, SceneAiAdvisor.Failure.QUOTA)
        assertFalse(steadyAsk(a, 32_000 + 3_500_000)); assertTrue(a.lastSkip!!.startsWith("paused"))
        assertTrue(steadyAsk(a, 32_000 + 3_601_000))
    }

    @Test fun offFormatAnswerIsThrownAwayAndPauses() {
        val a = SceneAiAdvisor(minIntervalMs = 0)
        a.started(0)
        assertNull(a.finished(1_000, "This looks like a lovely evening at the movies!", "Nano"))
        assertFalse(steadyAsk(a, 10_000))
        assertTrue(steadyAsk(a, 32_000))
    }

    @Test fun parsesOnlyTheAppsOwnScenes() {
        val h = SceneAiAdvisor.parse("**SCENE:** SCREEN\nCONFIDENCE: 85\nWHY: an advert projected on a cinema screen", "Gemini Nano")!!
        assertEquals(SubjectType.SCREEN, h.subject); assertEquals(0.85f, h.confidence, 1e-4f)
        assertEquals("an advert projected on a cinema screen", h.reason)
        assertEquals(SubjectType.NIGHT_SKY, SceneAiAdvisor.parse("scene: night sky\nconfidence: 300", "m")!!.subject.also { })
        assertEquals(1f, SceneAiAdvisor.parse("scene: night sky\nconfidence: 300", "m")!!.confidence, 0f)
        assertNull("invented scene", SceneAiAdvisor.parse("SCENE: CINEMA\nCONFIDENCE: 90", "m"))
        assertNull("no scene line", SceneAiAdvisor.parse("CONFIDENCE: 90", "m"))
        assertNull(SceneAiAdvisor.parse("", "m"))
    }

    @Test fun promptListsEveryScene() {
        val p = SceneAiAdvisor.prompt("Dress 88%, Poster 55%, 1 face(s)", "EV100 4.3 (dim indoor or night)")
        for (s in SubjectType.entries) assertTrue(s.name, p.contains(s.name))
        assertTrue(p.contains("Poster 55%"))
    }

    // ---- End to end through the director, the way the camera screen runs it ----

    private val dev = TestDevices.flagship
    private fun director() = SmartDirector({ com.s25studio.engine.preset.PresetLibrary.all },
        com.s25studio.engine.preset.PresetEngine(dev, ModeCompatibility(dev, true)), stabilityFrames = 3)

    /** The cinema frame, but with labels that don't say "poster", so only the AI can tell it's a screen. */
    private fun cinema(ts: Long, hint: SceneAiHint?) = SceneObservation(ts, listOf(SceneLabel("Dress", 0.7f, "ML Kit labeling")), emptyList(),
        listOf(FaceBox(0.45f, 0.3f, 0.52f, 0.4f)),
        FrameStats(meanLuma = 0.18f, histogram = List(64) { 1f / 64 }, highlightClipFraction = 0f, shadowClipFraction = 0f,
            p05 = 0.02f, p50 = 0.18f, p95 = 0.85f, sharpness = 0.4f, noiseSigma = 0.01f, meanR = 0.2f, meanG = 0.18f, meanB = 0.15f,
            surroundToCenterRatio = 0.3f, topToBottomRatio = 1f, frameDifference = 0.01f),
        SensorReadout(iso = 533, exposureNs = 30_303_030L, apertureF = 1.8f), MotionReadout(0.3f, false, 0f, 0f), TestDevices.flagshipWide,
        aiHint = hint)

    /** Runs the advisor and the director together for [frames] frames, with [model] standing in for Gemini Nano. */
    private fun run(model: (Int) -> Result<String>, available: Boolean = true, frames: Int = 40): Pair<DirectorReport, SceneAiAdvisor> {
        val a = SceneAiAdvisor(minIntervalMs = 20_000)
        val d = director()
        var hint: SceneAiHint? = null
        var asks = 0
        var rep: DirectorReport? = null
        for (i in 0 until frames) {
            val t = 100_000L + i * 1000L
            val obs = cinema(t, hint?.takeIf { t - it.timestampMs < a.freshMs })
            rep = d.analyze(obs, CaptureSettings(), ManualLocks(), CameraMode.AUTO_SCENE)
            if (a.shouldAsk(t, available, rep.subject.value, rep.subject.confidence, 0.01f, 0.01f, rep.subject.evidence.any { it.startsWith("On-phone AI") })) {
                a.started(t)
                model(asks++).fold({ ans -> a.finished(t + 900, ans, "test model")?.let { hint = it } },
                    { e -> a.failed(t + 900, (e as? Fail)?.why ?: SceneAiAdvisor.Failure.OTHER) })
            }
        }
        return rep!! to a
    }
    private class Fail(val why: SceneAiAdvisor.Failure) : Exception()

    @Test fun nanoAnswerTurnsTheCinemaIntoAScreenAndDropsNightMode() {
        var asks = 0
        // Ten minutes on the same steady view: the answer is re-checked about every 45 s, never lost in between.
        val (rep, _) = run({ asks++; Result.success("SCENE: SCREEN\nCONFIDENCE: 85\nWHY: an advert on a cinema screen") }, frames = 600)
        assertTrue("asks $asks", asks in 10..16)
        assertEquals(SubjectType.SCREEN, rep.subject.value)
        assertTrue(rep.subject.evidence.any { it.startsWith("On-phone AI") })
        assertNull(rep.preset)
        assertTrue(rep.warnings.none { it.action == QuickFix.NIGHT_MODE })
    }

    @Test fun withoutNanoTheUsualDetectionCarriesOn() {
        for ((name, r) in listOf(
            "missing" to run({ error("must not be asked") }, available = false),
            "busy" to run({ Result.failure(Fail(SceneAiAdvisor.Failure.BUSY)) }),
            "quota" to run({ Result.failure(Fail(SceneAiAdvisor.Failure.QUOTA)) }),
            "timeout" to run({ Result.failure(Fail(SceneAiAdvisor.Failure.TIMEOUT)) }),
            "off-format" to run({ Result.success("What a nice cinema!") }),
            "invented scene" to run({ Result.success("SCENE: MOVIE\nCONFIDENCE: 99") }),
        )) {
            val (rep, a) = r
            assertEquals(name, SubjectType.PERSON, rep.subject.value) // what the phone showed before this change
            assertTrue(name, rep.subject.evidence.none { it.startsWith("On-phone AI") })
            assertFalse(name, a.inFlight)
        }
    }

    @Test fun quotaMeansOneQuestionAnHourAtMost() {
        var asks = 0
        run({ asks++; Result.failure(Fail(SceneAiAdvisor.Failure.QUOTA)) }, frames = 600)
        assertEquals(1, asks)
    }

    @Test fun aLowConfidenceAnswerIsNotEnoughOnItsOwn() {
        val (rep, _) = run({ Result.success("SCENE: SCREEN\nCONFIDENCE: 20\nWHY: maybe a screen") })
        assertEquals(SubjectType.PERSON, rep.subject.value)
    }
}
