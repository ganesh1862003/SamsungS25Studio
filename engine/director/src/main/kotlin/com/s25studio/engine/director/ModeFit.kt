package com.s25studio.engine.director

import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.SceneObservation
import com.s25studio.core.model.SubjectType
import com.s25studio.core.model.SubjectType.*

/**
 * Notices when the chosen mode clearly doesn't fit the view and offers Auto Scene (S25, 27 Dec: a sky taken
 * in Food mode, with the scene correctly named "Sky" and nothing said). It only offers: the mode is the user's choice.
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

    fun tip(mode: CameraMode?, obs: SceneObservation, subject: SubjectType, confidence: Float): ExpertTip? {
        if (mode == null || confidence < SURE || subject !in misfits[mode].orEmpty()) return null
        // Someone in the view is reason enough for a people mode, whatever is behind them.
        if (mode in setOf(CameraMode.PORTRAIT, CameraMode.FASHION, CameraMode.WEDDING) && AutoSceneGuard.people(obs, subject)) return null
        return ExpertTip("This is ${mode.title} mode, but the view looks like: ${subject.label.lowercase()}. Auto Scene fits it better.",
            "The scene is ${(confidence * 100).toInt()}% sure.", QuickFix.SWITCH_MODE, 95, CameraMode.AUTO_SCENE)
    }

    private const val SURE = 0.7f
}
