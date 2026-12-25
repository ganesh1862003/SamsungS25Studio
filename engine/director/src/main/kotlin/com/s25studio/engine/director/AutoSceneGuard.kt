package com.s25studio.engine.director

import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType

/**
 * What Auto Scene lets the scene label change in a capture. A label is a guess from a classifier that
 * misreads dark, round or glossy things (S25, 25 Dec: a chocolate cake came out "Vehicle 88%"), so a
 * label alone never changes how a photo is exposed. It counts only when other evidence agrees:
 * faces or people pixels for people, a dark room for a screen, and a confident scene for anything.
 * Otherwise Auto Scene stays neutral: the phone's own metering and the stock-like low-light merge.
 */
object AutoSceneGuard {
    private val peopleTypes = setOf(SubjectType.PERSON, SubjectType.GROUP, SubjectType.EVENT)

    /** People in view, for a faster people shutter and the merge's frame time: needs faces or people pixels. */
    fun people(obs: SceneObservation?, subject: SubjectType?): Boolean {
        if (obs == null) return false
        if (obs.faces.isNotEmpty()) return true
        val pixels = (obs.regions?.person ?: 0f) >= PEOPLE_REGION
        val bigPersonObject = obs.objects.any { o -> o.area >= 0.05f && o.labels.any { it.confidence >= 0.5f && it.text.equals("person", true) } }
        return (pixels || bigPersonObject) && (subject in peopleTypes || pixels)
    }

    /**
     * A screen or projection, which a merge would smear: needs the label to be the confident scene and
     * the room to be dark (a screen in a lit room exposes like anything else).
     */
    fun screen(obs: SceneObservation?, subject: SubjectType?, confidence: Float, sceneEv100: Double?): Boolean {
        if (subject != SubjectType.SCREEN || confidence < SmartDirector.MIN_SUGGEST_CONFIDENCE || (sceneEv100 ?: 99.0) >= SCREEN_MAX_EV) return false
        // A lit picture in a darker surround: the centre brighter than the edges, or a bright box in view.
        val st = obs?.stats ?: return false
        return st.surroundToCenterRatio < 0.8f || st.brightSpotBox >= 0.05f
    }

    const val PEOPLE_REGION = 0.08f
    const val SCREEN_MAX_EV = 8.0
}
