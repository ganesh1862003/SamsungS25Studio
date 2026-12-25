package com.s25studio.engine.director

import com.s25studio.core.model.*
import org.junit.Assert.*
import org.junit.Test

/** Checks on the learned table itself, so a bad learning run can't ship unnoticed. */
class SceneWeightsTest {
    private val classes = SceneWeightsTable.CLASSES.split(' ')
    private val rows = SceneWeightsTable.ROWS.trim().lines().associate { l -> l.substringBefore('|') to l.substringAfter('|').split(' ').map { it.toInt() } }

    @Test fun everySceneIsInTheTableAndWasLearned() {
        assertEquals(SubjectType.entries.map { it.name }.toSet(), classes.toSet())
        val unlearned = classes.filterIndexed { j, _ -> rows.values.count { it[j] >= 5 } < 2 }
        assertTrue("scenes with next to no evidence for them: $unlearned", unlearned.isEmpty())
    }

    @Test fun peopleEvidenceOnlySpeaksForPeople() {
        for (f in listOf("face", "facesFew", "faces3", "faceArea", "faceCentre", "people", "peopleSeen")) for ((j, w) in rows.getValue(f).withIndex())
            if (classes[j] == "PERSON" || classes[j] == "GROUP") assertTrue("$f for ${classes[j]}: $w", w >= 0) else assertTrue("$f for ${classes[j]}: $w", w <= 0)
        assertTrue("three faces are a group", rows.getValue("faces3")[classes.indexOf("GROUP")] > rows.getValue("faces3")[classes.indexOf("PERSON")])
    }

    @Test fun noSceneIsPreferredWithoutEvidence() = assertFalse("bias" in rows)

    private fun named(labels: String, faces: Int = 0): SubjectType {
        val l = labels.split(", ").map { SceneLabel(it.substringBeforeLast(' '), it.substringAfterLast(' ').toFloat() / 100f, if (it[0].isLowerCase()) "EfficientNet: test" else "ML Kit image labeling") }
        val f = List(faces) { i -> FaceBox(0.1f + i * 0.25f, 0.3f, 0.25f + i * 0.25f, 0.5f) }
        return SceneClassifier.subject(SceneObservation(0, l, emptyList(), f, null, SensorReadout(), null, TestDevices.flagshipWide, meteredEv100 = 11.0)).value
    }

    @Test fun specificScenesGetTheirOwnName() {
        assertEquals(SubjectType.PET, named("Dog 92, Pet 80, dog 60"))
        assertEquals(SubjectType.PET, named("Cat 95, Pet 70, cat 55"))
        assertEquals(SubjectType.BIRD, named("Bird 93, Beak 70, bird 60"))
        assertEquals(SubjectType.GROUP, named("Team 80, Fun 70", faces = 3))
        assertEquals(SubjectType.PERSON, named("Smile 80, Hair 70", faces = 1))
        assertEquals("a couple is not a group", SubjectType.PERSON, named("Fun 80, Event 60, Smile 70", faces = 2))
        assertEquals(SubjectType.FIREWORKS, named("Fireworks 95, Event 70"))
        assertEquals(SubjectType.STREET, named("Road 85, Street 80, Building 70"))
        assertEquals(SubjectType.DRINK, named("Coffee 90, Cup 85, coffee cup 60"))
    }
}
