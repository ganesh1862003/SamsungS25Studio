package com.s25studio.camera.quality

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp

/**
 * Semantics-tree audit run on every screen, at every screen size and font scale in the suite.
 * It encodes the Android accessibility guidelines that a test can decide on its own:
 *  - every clickable, toggleable or adjustable element is at least 48 x 48 dp,
 *  - every such element has a name TalkBack can read,
 *  - text is not clipped (font scaling up to 200% must not hide content),
 *  - text is at least 12 sp (Android design guide),
 *  - a choice is announced as one (radio button, tab, checkbox), not as a plain button,
 *  - a screen or sheet has a heading to jump to.
 * Colour contrast and colour-blind safety are covered by ThemeContrastTest and ColorBlindSafetyTest;
 * the emulator suite adds Google's Accessibility Test Framework on the real app.
 */
object A11yAudit {
    data class Options(
        /** Texts that may be ellipsized by design (e.g. a one-line title with a details view). */
        val mayTruncate: Set<String> = emptySet(),
        val minTouchDp: Float = 48f,
        val requireHeading: Boolean = false,
    )

    fun run(rule: ComposeTestRule, options: Options = Options()): List<String> {
        val issues = mutableListOf<String>()
        val all = SemanticsMatcher("any node") { true }
        val merged = rule.onAllNodes(all, useUnmergedTree = false).fetchSemanticsNodes(atLeastOneRootRequired = true)
        val density = merged.first().layoutInfo.density
        val minPx = with(density) { options.minTouchDp.dp.toPx() } - 1f

        for (n in merged) {
            val c = n.config
            val clickable = SemanticsActions.OnClick in c
            val toggle = SemanticsProperties.ToggleableState in c
            val adjustable = SemanticsActions.SetProgress in c
            if (!(clickable || toggle || adjustable)) continue
            if (n.isHiddenOrZeroSized()) continue
            val name = n.accessibleName()
            val what = when { adjustable -> "Slider"; toggle -> "Toggle"; else -> "Clickable" }
            if (SemanticsProperties.Selected in c && c.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Button)
                issues += "\"$name\" has a selected state but is announced as a plain button"
            if (name.isBlank()) issues += "$what at ${n.boundsDp(density)} has no label for TalkBack"
            val w = maxOf(n.layoutInfo.width.toFloat(), n.touchBoundsInRoot.width)
            val h = maxOf(n.layoutInfo.height.toFloat(), n.touchBoundsInRoot.height)
            if (w < minPx || h < minPx) {
                issues += "$what \"$name\" touch target %.0f x %.0f dp (needs %.0f x %.0f)".format(
                    w / density.density, h / density.density, options.minTouchDp, options.minTouchDp)
            }
        }

        if (options.requireHeading && merged.none { SemanticsProperties.Heading in it.config && !it.isHiddenOrZeroSized() }) issues += "No heading on this screen"

        val window = merged.first().let { var r = it; while (r.parent != null) r = r.parent!!; r.boundsInRoot }
        val textNodes = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        for (n in textNodes) {
            if (n.isHiddenOrZeroSized()) continue
            // Partly scrolled out of the window (e.g. the last tab of a scrollable row): not clipped text.
            val b = n.boundsInRoot
            val partlyOffscreen = b.width < n.layoutInfo.width - 1 && (b.right >= window.right - 1 || b.left <= window.left + 1)
            if (partlyOffscreen) continue
            val results = mutableListOf<TextLayoutResult>()
            n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val r = results.firstOrNull() ?: continue
            val text = r.layoutInput.text.text
            val size = r.layoutInput.style.fontSize
            if (size.isSp && size.value < 12f) issues += "Text \"${text.take(60)}\" is %.0f sp (needs at least 12)".format(size.value)
            // A paragraph is laid out at the full available width, so TextLayoutResult.didOverflowWidth
            // is not a clipping signal on its own. Clipped means: lines cut off at the bottom, an
            // ellipsis, or a line wider than the text's own box.
            val lastLine = r.lineCount - 1
            // Width: a word that cannot fit (wrapping text), or the whole text (single-line text).
            val singleLine = !r.layoutInput.softWrap || r.layoutInput.maxLines == 1
            val needed = if (singleLine) r.multiParagraph.intrinsics.maxIntrinsicWidth else r.multiParagraph.intrinsics.minIntrinsicWidth
            val why = when {
                r.didOverflowHeight -> "height"
                lastLine >= 0 && r.isLineEllipsized(lastLine) -> "ellipsis"
                needed > r.size.width + 1f -> "width"
                else -> null
            }
            if (why != null && text !in options.mayTruncate) issues += "Text \"${text.take(60)}\" is cut off ($why)"
        }
        return issues.distinct()
    }

    private fun SemanticsNode.isHiddenOrZeroSized(): Boolean =
        layoutInfo.width == 0 || layoutInfo.height == 0 || SemanticsProperties.InvisibleToUser in config

    private fun SemanticsNode.accessibleName(): String {
        val cd = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        val text = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        val edit = config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        return listOf(cd, text, edit).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    private fun SemanticsNode.boundsDp(d: androidx.compose.ui.unit.Density): String {
        val b = boundsInRoot
        return "(%.0f,%.0f %.0fx%.0f dp)".format(b.left / d.density, b.top / d.density, b.width / d.density, b.height / d.density)
    }
}
