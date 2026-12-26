package com.s25studio.camera

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.s25studio.engine.preset.PresetLibrary
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** UI smoke test on the emulator: the app opens with the camera, and every tab can be reached. */
@RunWith(AndroidJUnit4::class)
class NavigationUiTest {
    private val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(permission).around(compose)

    @Test fun tabsOpen() {
        compose.waitForIdle()
        compose.tab("Presets").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(PresetLibrary.all.first().name).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(PresetLibrary.all.first().name).onFirst().assertIsDisplayed()

        compose.tab("Looks").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Export as .cube LUT").fetchSemanticsNodes().isNotEmpty() }

        compose.tab("Editor").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No photo open").fetchSemanticsNodes().isNotEmpty() }

        compose.tab("Library").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty() }

        compose.tab("Camera").performClick()
    }
}

/**
 * Opens a screen by its label. Other screens show the bottom bar; the camera is full screen,
 * so from there the screen is picked from its top-left menu. Returns the node to click.
 */
internal fun androidx.compose.ui.test.junit4.ComposeTestRule.tab(label: String): androidx.compose.ui.test.SemanticsNodeInteraction {
    val barTab = androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.hasClickAction() and
        androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)
    waitForIdle()
    if (onAllNodes(barTab).fetchSemanticsNodes().isNotEmpty()) return onNode(barTab)
    val menu = androidx.compose.ui.test.hasContentDescription("Menu: library, editor, presets, looks and settings") and androidx.compose.ui.test.hasClickAction()
    waitUntil(10_000) { onAllNodes(menu).fetchSemanticsNodes().isNotEmpty() }
    onNode(menu).performClick()
    val item = androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.hasClickAction()
    waitUntil(5_000) { onAllNodes(item).fetchSemanticsNodes().isNotEmpty() }
    return onNode(item)
}
