package com.s25studio.engine.imaging

import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.HslAdjust
import com.s25studio.engine.color.HueBand

/**
 * The small colour touch Auto Scene adds on top of the Natural look: fresher food, deeper blue skies and richer greens.
 * Vibrance, not saturation: colours that are already strong (a red chilli, a deep blue sky) would clip and lose their detail.
 * Small on purpose, so a wrongly named scene still looks natural, and part of the photo's edits, so the editor can undo it.
 */
object SceneColour {
    private val food = GlobalGrade.NEUTRAL.copy(vibrance = 0.12f, hsl = mapOf(HueBand.ORANGE to HslAdjust(luminance = 0.03f)))
    private val outdoors = GlobalGrade.NEUTRAL.copy(vibrance = 0.12f, hsl = mapOf(HueBand.BLUE to HslAdjust(luminance = -0.08f), HueBand.AQUA to HslAdjust(luminance = -0.05f)))

    fun grade(scene: SubjectType?): GlobalGrade = when (scene) {
        null -> GlobalGrade.NEUTRAL
        SubjectType.FOOD -> food
        else -> outdoors
    }
}
