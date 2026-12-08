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

/** A bottom navigation tab, found by its visible label (the merged, clickable tab node). */
internal fun androidx.compose.ui.test.junit4.ComposeTestRule.tab(label: String) =
    onNode(androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.hasClickAction() and
        androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected))
