package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.SubjectType.*

/**
 * Notices when the chosen mode clearly doesn't fit the view and offers Auto Scene (S25, 27 Dec: a sky taken
 * in Food mode, with the scene correctly named "Sky" and nothing said), and offers the mode made for the view (28 Dec: a food
 * stall in HDR mode, best guess food, "Scene unclear" and nothing offered). It only offers: the mode is the user's choice.
 */
object ModeFit {
    private val outdoors = setOf(LANDSCAPE, CITYSCAPE, BUILDING, WATER, SKY, NIGHT_SKY, SNOW, FIREWORKS)
    private val table = setOf(FOOD, DRINK, TEXT_DOCUMENT)
    private val living = setOf(PERSON, GROUP, PET, ANIMAL, BIRD, SPORT)

    private val misfits: Map<CameraMode, Set<SubjectType>> = mapOf(
        CameraMode.FOOD to outdoors + living + setOf(VEHICLE, STREET),
        CameraMode.PRODUCT to outdoors + living,
        CameraMode.MACRO to outdoors + setOf(PERSON, GROUP, STREET),
        CameraMode.PORTRAIT to outdoors + table,
        CameraMode.FASHION to outdoors + table,
        CameraMode.WEDDING to outdoors - FIREWORKS + TEXT_DOCUMENT,
        CameraMode.LANDSCAPE to table + setOf(PERSON, GROUP, PET),
        CameraMode.ARCHITECTURE to table + setOf(PERSON, GROUP, PET),
        CameraMode.ASTRO to table + setOf(PERSON, GROUP, PET),
        CameraMode.WILDLIFE to table,
        CameraMode.BIRDS to table,
        CameraMode.SPORTS to table + setOf(NIGHT_SKY, SKY, LANDSCAPE),
    )

    /**
     * General modes, and the scenes with a mode of their own worth leaving them for. Not places or people: HDR suits those. Nor
     * Night, Pro Manual and the timed modes, which are chosen for the light or the way of shooting, not for the subject.
     */
    private val general = setOf(CameraMode.AUTO_SCENE, CameraMode.HDR, CameraMode.STREET, CameraMode.SOCIAL)
    private val own = mapOf(FOOD to CameraMode.FOOD, DRINK to CameraMode.FOOD, PRODUCT to CameraMode.PRODUCT, BIRD to CameraMode.BIRDS,
        ANIMAL to CameraMode.WILDLIFE, SPORT to CameraMode.SPORTS)

    private fun better(mode: CameraMode, subject: SubjectType, confidence: Float): ExpertTip? {
        val to = own[subject]?.takeIf { it != mode } ?: return null
        val food = to == CameraMode.FOOD
        if (mode !in general && !(food && subject in misfits[mode].orEmpty())) return null
        if (confidence < (if (food && mode in general) FOOD_GUESS else SURE)) return null
        // Auto Scene handles a scene it is sure of by itself.
        if (mode == CameraMode.AUTO_SCENE && (!food || confidence >= SmartDirector.MIN_SUGGEST_CONFIDENCE)) return null
        val what = subject.label.substringBefore(" /").lowercase()
        return ExpertTip(if (confidence >= SURE) "This looks like: $what. ${to.title} mode is made for it." else "This may be $what: try ${to.title} mode.",
            "The scene is ${(confidence * 100).toInt()}% sure.", QuickFix.SWITCH_MODE, PRIORITY, to)
    }

    fun tip(mode: CameraMode?, obs: SceneObservation, subject: SubjectType, confidence: Float): ExpertTip? {
        if (mode != null) better(mode, subject, confidence)?.let { return it }
        if (mode == null || confidence < SURE || subject !in misfits[mode].orEmpty()) return null
        // Someone in the view is reason enough for a people mode, whatever is behind them.
        if (mode in setOf(CameraMode.PORTRAIT, CameraMode.FASHION, CameraMode.WEDDING) && AutoSceneGuard.people(obs, subject)) return null
        return ExpertTip("This is ${mode.title} mode, but the view looks like: ${subject.label.lowercase()}. Auto Scene fits it better.",
            "The scene is ${(confidence * 100).toInt()}% sure.", QuickFix.SWITCH_MODE, PRIORITY, CameraMode.AUTO_SCENE)
    }

    private const val SURE = 0.7f
    /**
     * Food and drink are rarely mistaken: of 9 unsure guesses (under 55%) from this up in the scored photos, 7 were food or drink,
     * and the other two were products. No other scene with a mode of its own is that reliable when unsure.
     */
    private const val FOOD_GUESS = 0.35f
    /** Tips from here come before all others, and before advice to change the brightness: the new mode sets its own. */
    const val PRIORITY = 95
}
