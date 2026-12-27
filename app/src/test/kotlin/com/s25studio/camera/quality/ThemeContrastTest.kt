package com.s25studio.camera.quality

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.s25studio.camera.data.UiStyle
import com.s25studio.camera.ui.theme.studioColorScheme
import com.s25studio.camera.ui.theme.studioTokens
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WCAG 2.2 AA contrast for every colour pair the app draws text or controls with, in both interface
 * styles and both themes. Text needs 4.5:1, large text and UI component boundaries 3:1.
 */
class ThemeContrastTest {
    private val combos = UiStyle.entries.flatMap { s -> listOf(true, false).map { d -> Triple(s, d, studioColorScheme(s, d)) } }

    private fun check(failures: MutableList<String>, name: String, fg: Color, bg: Color, min: Double) {
        val r = ColorMath.contrast(fg, bg)
        if (r < min) failures += "%s: %.2f:1 (needs %.1f:1)".format(name, r, min)
    }

    private fun textPairs(c: ColorScheme) = listOf(
        "onBackground/background" to (c.onBackground to c.background),
        "onSurface/surface" to (c.onSurface to c.surface),
        "onSurfaceVariant/surface" to (c.onSurfaceVariant to c.surface),
        "onSurfaceVariant/surfaceVariant" to (c.onSurfaceVariant to c.surfaceVariant),
        "onSurface/surfaceContainer (nav bar)" to (c.onSurface to c.surfaceContainer),
        "onSurfaceVariant/surfaceContainer (nav labels)" to (c.onSurfaceVariant to c.surfaceContainer),
        "onSurface/surfaceContainerHigh (dialogs)" to (c.onSurface to c.surfaceContainerHigh),
        "onSurfaceVariant/surfaceContainerHigh (dialog text)" to (c.onSurfaceVariant to c.surfaceContainerHigh),
        "onSurface/surfaceContainerLow (sheets)" to (c.onSurface to c.surfaceContainerLow),
        "primary/background (section titles)" to (c.primary to c.background),
        "primary/surface (text buttons)" to (c.primary to c.surface),
        "onSurface/surfaceContainerHighest (chips)" to (c.onSurface to c.surfaceContainerHighest),
        "surface/onSurface (selected chips)" to (c.surface to c.onSurface),
        "onSurfaceVariant/surfaceContainerLow (setting summaries)" to (c.onSurfaceVariant to c.surfaceContainerLow),
        "primary/surfaceContainerHigh (dialog buttons)" to (c.primary to c.surfaceContainerHigh),
        "onPrimary/primary (filled buttons)" to (c.onPrimary to c.primary),
        "onPrimaryContainer/primaryContainer" to (c.onPrimaryContainer to c.primaryContainer),
        "onSecondaryContainer/secondaryContainer (selected chips, nav indicator)" to (c.onSecondaryContainer to c.secondaryContainer),
        "onTertiaryContainer/tertiaryContainer" to (c.onTertiaryContainer to c.tertiaryContainer),
        "error/surface" to (c.error to c.surface),
        "error/surfaceContainerHigh (delete in dialogs)" to (c.error to c.surfaceContainerHigh),
        "onError/error" to (c.onError to c.error),
        "onErrorContainer/errorContainer" to (c.onErrorContainer to c.errorContainer),
        "inverseOnSurface/inverseSurface (snackbar)" to (c.inverseOnSurface to c.inverseSurface),
        "inversePrimary/inverseSurface (snackbar action)" to (c.inversePrimary to c.inverseSurface),
    )

    @Test fun textColoursMeetAA() {
        val failures = mutableListOf<String>()
        combos.forEach { (style, dark, c) ->
            textPairs(c).forEach { (n, p) -> check(failures, "$style ${if (dark) "dark" else "light"} $n", p.first, p.second, 4.5) }
        }
        assertTrue("Text contrast below WCAG AA:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun controlBoundariesMeetNonTextContrast() {
        val failures = mutableListOf<String>()
        combos.forEach { (style, dark, c) ->
            val tag = "$style ${if (dark) "dark" else "light"}"
            check(failures, "$tag outline/surface (outlined buttons, text fields)", c.outline, c.surface, 3.0)
            check(failures, "$tag outline/background", c.outline, c.background, 3.0)
            check(failures, "$tag primary/surface (switch track, slider)", c.primary, c.surface, 3.0)
        }
        assertTrue("UI component contrast below 3:1 (WCAG 1.4.11):\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /** Camera overlays sit on the live preview, so check them over the worst case: a pure white scene. */
    @Test fun overlayTextStaysReadableOverABrightScene() {
        val failures = mutableListOf<String>()
        UiStyle.entries.forEach { style ->
            val t = studioTokens(style)
            listOf(Color.White, Color(0xFFFFF4D6), Color(0xFFBFD9FF)).forEach { scene ->
                val bg = ColorMath.scrimOver(t.overlayScrim, scene)
                check(failures, "$style white text on overlay scrim over $scene", Color.White, bg, 4.5)
                check(failures, "$style selected pill text", t.accentOn, t.accent, 4.5)
            }
        }
        assertTrue("Overlay contrast below WCAG AA:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /** ReadoutRow keys are 80% white (was 60%, 2.8:1 over a bright scene). */
    @Test fun readoutKeysOverBrightScene() {
        UiStyle.entries.forEach { style ->
            val bg = ColorMath.scrimOver(studioTokens(style).overlayScrim, Color.White)
            val r = ColorMath.contrast(Color.White.copy(alpha = 0.8f), bg)
            assertTrue("$style readout key contrast %.2f:1".format(r), r >= 4.5)
        }
    }

    /** Mode names (the selected one is white on a soft capsule, the others slightly dimmed) over a bright scene. */
    @Test fun modeBarWhiteTextOverBrightScene() {
        val bar = ColorMath.scrimOver(Color(0xA6000000), Color.White)
        val r = ColorMath.contrast(Color.White, bar)
        assertTrue("white on the mode bar %.2f:1".format(r), r >= 4.5)
        val dim = ColorMath.contrast(ColorMath.scrimOver(Color.White.copy(alpha = com.s25studio.camera.ui.components.MODE_ALPHA), bar), bar)
        assertTrue("unselected mode names on the mode bar %.2f:1".format(dim), dim >= 4.5)
    }
}
