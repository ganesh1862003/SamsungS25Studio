package com.s25studio.engine.imaging

import com.s25studio.core.model.LookId
import com.s25studio.core.model.SubjectType
import com.s25studio.engine.color.GlobalGrade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Auto Scene's colour touch: visible where it should be, and harmless when the scene was named wrongly. */
class SceneColourTest {
    private fun rgb(c: Int) = Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)
    private fun look(c: Int, g: GlobalGrade): Int = EditRenderer().render(EditRenderer.Inputs(ArgbImage(8, 8, IntArray(64) { 0xFF000000.toInt() or c })), EditRecipe(look = LookId.NAT, grade = g))[4, 4]
    private fun spread(c: Int) = rgb(c).toList().let { it.max() - it.min() }

    @Test fun skiesPlantsAndFoodGetRicher() {
        for ((scene, c) in listOf(SubjectType.SKY to 0x7FA8D8, SubjectType.PLANT to 0x5C8A3C, SubjectType.FOOD to 0xB8683A, SubjectType.FOOD to 0x6E9A48)) {
            val before = spread(look(c, GlobalGrade.NEUTRAL)); val after = spread(look(c, SceneColour.grade(scene)))
            assertTrue("$scene %06X: $before to $after".format(c), after in before + 2..before + 40)
        }
    }

    @Test fun greysStayGreyAndNoColourMovesFar() {
        val colours = listOf(0x101010, 0x404040, 0x808080, 0xC0C0C0, 0xF5F5F5, 0xF1D3C0, 0xC68A5E, 0x6B4229, 0x43291C, 0xD02020, 0x2040C0, 0x20A040, 0xE0C030, 0x87CEEB)
        for (scene in listOf(SubjectType.FOOD, SubjectType.SKY)) for (c in colours) {
            val a = rgb(look(c, GlobalGrade.NEUTRAL)).toList(); val b = rgb(look(c, SceneColour.grade(scene))).toList()
            val limit = if (rgb(c).let { it.first == it.second && it.second == it.third }) 1 else 22
            assertTrue("$scene %06X: $a to $b".format(c), a.zip(b).all { (x, y) -> abs(x - y) <= limit })
        }
        assertEquals(GlobalGrade.NEUTRAL, SceneColour.grade(null))
    }
}
