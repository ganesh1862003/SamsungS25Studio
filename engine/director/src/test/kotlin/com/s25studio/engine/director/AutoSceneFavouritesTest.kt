package com.s25studio.engine.director

import com.s25studio.core.model.FaceBox
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.SceneModelVote
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SceneRegions
import com.s25studio.core.model.SubjectType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Auto Scene does by itself for selfies, portraits, food, travel, sky, nature and parties, and for the scenes that look like them. */
class AutoSceneFavouritesTest {
    private fun face(size: Float, x: Float = 0.5f) = FaceBox(x - size / 2, 0.3f, x + size / 2, 0.3f + size)
    private fun view(faces: List<FaceBox> = emptyList(), sky: Float = 0f, water: Float = 0f, person: Float = 0f, clip: Float = 0f, scenes: Map<SubjectType, Float> = emptyMap()) =
        SceneObservation(0L, faces = faces, regions = SceneRegions(sky, water, person), sceneModel = SceneModelVote(scenes),
            stats = FrameStats(0.45f, List(64) { 1f / 64 }, clip, 0f, 0.05f, 0.45f, 0.9f, 0.4f, 0.005f, 0.45f, 0.45f, 0.45f, 1f, 1f, 0f))
    private fun portrait(o: SceneObservation, s: SubjectType = SubjectType.PERSON, c: Float = 0.9f) = AutoSceneGuard.portrait(o, s, c)

    @Test fun selfiesAndPortraitsGetTheBlur() {
        assertTrue("selfie", portrait(view(listOf(face(0.35f)), person = 0.5f)))
        assertTrue("head and shoulders", portrait(view(listOf(face(0.16f)), person = 0.3f)))
        assertTrue("a couple", portrait(view(listOf(face(0.2f, 0.35f), face(0.18f, 0.65f)))))
        assertTrue("strangers far behind don't make it a group", portrait(view(listOf(face(0.3f), face(0.05f, 0.1f), face(0.05f, 0.9f)))))
    }

    @Test fun placesPartiesGroupsAndGuessesStaySharp() {
        val selfie = listOf(face(0.3f))
        assertFalse("sky behind", portrait(view(selfie, sky = 0.25f)))
        assertFalse("beach behind", portrait(view(selfie, water = 0.2f)))
        for (s in listOf(SubjectType.BUILDING, SubjectType.LANDSCAPE, SubjectType.CITYSCAPE, SubjectType.EVENT, SubjectType.GROUP, SubjectType.FOOD))
            assertFalse("$s behind", portrait(view(selfie, scenes = mapOf(SubjectType.PERSON to 0.6f, s to 0.3f))))
        assertFalse("three friends", portrait(view(listOf(face(0.2f, 0.2f), face(0.2f, 0.5f), face(0.2f, 0.8f)))))
        assertFalse("a small figure", portrait(view(listOf(face(0.08f)))))
        assertFalse("no face", portrait(view(person = 0.4f)))
        assertFalse("a guess", portrait(view(selfie), c = 0.4f))
        for (s in SubjectType.entries - SubjectType.PERSON) assertFalse("$s", portrait(view(selfie), s))
    }

    @Test fun onlySureScenesWithoutPeopleGetTheColourTouch() {
        fun colour(s: SubjectType, o: SceneObservation = view(), c: Float = 0.9f, ev: Double? = 12.0) = AutoSceneGuard.colourScene(o, s, c, ev)
        assertEquals(SubjectType.FOOD, colour(SubjectType.FOOD, ev = 4.0))
        for (s in listOf(SubjectType.SKY, SubjectType.LANDSCAPE, SubjectType.PLANT, SubjectType.WATER, SubjectType.BUILDING, SubjectType.CITYSCAPE)) {
            assertEquals(s, colour(s))
            assertNull("$s at night", colour(s, ev = 4.0))
            assertNull("$s unsure", colour(s, c = 0.6f))
            assertNull("$s with a face", colour(s, view(listOf(face(0.1f)))))
        }
        assertNull("light unknown", colour(SubjectType.SKY, ev = null))
        for (s in listOf(SubjectType.PERSON, SubjectType.GROUP, SubjectType.EVENT, SubjectType.VEHICLE, SubjectType.PRODUCT, SubjectType.SCREEN, SubjectType.NIGHT_SKY)) assertNull("$s", colour(s))
    }

    @Test fun aPaleSkyIsMergedButAWindowOfTheSameSizeIsNot() {
        assertTrue(AutoSceneGuard.paleSky(view(sky = 0.4f, clip = 0.05f)))
        assertFalse("window", AutoSceneGuard.paleSky(view(clip = 0.05f)))
        assertFalse("the sky keeps its colour already", AutoSceneGuard.paleSky(view(sky = 0.4f, clip = 0.01f)))
    }
}
