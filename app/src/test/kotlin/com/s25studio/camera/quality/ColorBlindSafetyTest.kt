package com.s25studio.camera.quality

import androidx.compose.ui.graphics.Color
import com.s25studio.camera.data.UiStyle
import com.s25studio.camera.ui.theme.studioColorScheme
import com.s25studio.camera.ui.theme.studioTokens
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Status colours must stay distinguishable for the three dichromacies (simulated with the Machado
 * 2009 model). A CIE76 difference under 20 is hard to tell apart at a glance, so any status shown
 * by colour alone must also have a text or shape cue.
 */
class ColorBlindSafetyTest {
    private val minDelta = 20.0

    private fun distinct(failures: MutableList<String>, name: String, a: Color, b: Color) {
        (listOf(null) + ColorMath.Cvd.entries).forEach { cvd ->
            val d = ColorMath.deltaE(a, b, cvd)
            if (d < minDelta) failures += "%s under %s: dE %.1f".format(name, cvd ?: "typical vision", d)
        }
    }

    @Test fun overlayStatusColoursAreDistinguishable() {
        val failures = mutableListOf<String>()
        UiStyle.entries.forEach { s ->
            val t = studioTokens(s)
            distinct(failures, "$s ok vs warning (level, focus lock vs clipping)", t.ok, t.warning)
            distinct(failures, "$s accent vs warning (Director chip icon)", t.accent, t.warning)
            distinct(failures, "$s ok vs white (level indicator, focus ring)", t.ok, Color.White)
        }
        assertTrue("Colours that colour-blind users cannot tell apart:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun errorStandsOutFromPrimary() {
        val failures = mutableListOf<String>()
        UiStyle.entries.forEach { s -> listOf(true, false).forEach { dark ->
            val c = studioColorScheme(s, dark)
            distinct(failures, "$s dark=$dark error vs primary", c.error, c.primary)
        } }
        assertTrue("Colours that colour-blind users cannot tell apart:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    // The self-test dialog now states each result in words ("✓ Pass", "✗ Fail"), so colour is no
    // longer the only cue there; errorStandsOutFromPrimary covers the colours it uses.
}
