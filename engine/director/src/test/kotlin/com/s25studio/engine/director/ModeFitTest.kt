package com.s25studio.engine.director

import com.s25studio.core.model.*
import com.s25studio.engine.preset.PresetEngine
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ModeFitTest {
    private fun view(faces: Int = 0) = SceneObservation(0L, faces = List(faces) { FaceBox(0.4f, 0.3f, 0.6f, 0.5f) })
    private fun tip(m: CameraMode, s: SubjectType, c: Float = 0.87f, faces: Int = 0) = ModeFit.tip(m, view(faces), s, c)

    @Test fun aSkyInFoodModeOffersAutoScene() {
        val t = tip(CameraMode.FOOD, SubjectType.SKY)!!
        assertEquals(QuickFix.SWITCH_MODE, t.action); assertEquals(CameraMode.AUTO_SCENE, t.mode)
        assertNotNull(tip(CameraMode.LANDSCAPE, SubjectType.FOOD)); assertNotNull(tip(CameraMode.PORTRAIT, SubjectType.WATER))
    }

    @Test fun aFittingModeAGuessAndPeopleAreLeftAlone() {
        assertNull(tip(CameraMode.FOOD, SubjectType.FOOD)); assertNull(tip(CameraMode.FOOD, SubjectType.DRINK)); assertNull(tip(CameraMode.LANDSCAPE, SubjectType.SKY))
        assertNull("a guess", tip(CameraMode.FOOD, SubjectType.SKY, 0.6f))
        assertNull("a person at the beach", tip(CameraMode.PORTRAIT, SubjectType.WATER, faces = 1))
        for (s in SubjectType.entries) for (m in listOf(CameraMode.AUTO_SCENE, CameraMode.PRO_MANUAL, CameraMode.RAW_STUDIO, CameraMode.NIGHT, CameraMode.PANORAMA, CameraMode.TIMER)) assertNull("$m $s", tip(m, s))
    }

    /** The pani puri stall of 28 Dec: HDR mode, food 40%, a person 37%. */
    @Test fun foodInAnotherModeOffersFoodMode() {
        for (m in listOf(CameraMode.HDR, CameraMode.AUTO_SCENE, CameraMode.STREET, CameraMode.SOCIAL)) for (s in listOf(SubjectType.FOOD, SubjectType.DRINK)) {
            val t = tip(m, s, 0.40f); assertNotNull("$m $s", t); assertEquals(QuickFix.SWITCH_MODE, t!!.action); assertEquals(CameraMode.FOOD, t.mode)
            assertNull("a wild guess in $m", tip(m, s, 0.3f))
        }
        assertEquals("a dish in Landscape mode", CameraMode.FOOD, tip(CameraMode.LANDSCAPE, SubjectType.FOOD)!!.mode)
        assertNull("only a guess there", tip(CameraMode.LANDSCAPE, SubjectType.FOOD, 0.5f))
        assertNull("a guess at a product", tip(CameraMode.HDR, SubjectType.PRODUCT, 0.6f))
        assertEquals(CameraMode.BIRDS, tip(CameraMode.HDR, SubjectType.BIRD)!!.mode)
        for (s in listOf(SubjectType.LANDSCAPE, SubjectType.BUILDING, SubjectType.PERSON, SubjectType.SKY, SubjectType.STREET)) assertNull("HDR suits $s", tip(CameraMode.HDR, s))
    }

    @Test fun aSkySuggestsTheSkyPreset() {
        val d = SmartDirector({ PresetLibrary.all }, PresetEngine(TestDevices.flagship, ModeCompatibility(TestDevices.flagship, true)))
        val o = view().copy(sceneModel = SceneModelVote(mapOf(SubjectType.SKY to 0.9f)), regions = SceneRegions(0.8f, 0f, 0f), meteredEv100 = 16.5, labels = listOf(SceneLabel("Sky", 0.97f, "ML Kit image labeling")),
            stats = FrameStats(0.45f, List(64) { 1f / 64 }, 0.005f, 0f, 0.05f, 0.45f, 0.9f, 0.4f, 0.005f, 0.45f, 0.45f, 0.45f, 1f, 1.2f, 0f))
        val r = d.analyze(o, CaptureSettings(), ManualLocks(), CameraMode.FOOD)
        assertEquals(SubjectType.SKY, r.subject.value); assertEquals("landscape.sky", r.preset?.id)
        assertEquals("comes first", CameraMode.AUTO_SCENE, r.expert.first().mode)
    }
}
