package com.s25studio.camera

import android.Manifest
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Rotation, large fonts and state survival on the real app with the emulated camera. */
@RunWith(AndroidJUnit4::class)
class LayoutResilienceTest {
    private val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(permission).around(compose)

    private fun shell(cmd: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd).close()
    }

    @After fun restore() {
        shell("settings put system font_scale 1.0")
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    /**
     * The camera screen is a portrait-locked viewfinder (icons rotate instead): turning the device
     * must keep the shutter and main controls on screen and inside the window.
     */
    @Test fun cameraControlsStayPutWhenTheDeviceTurns() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        try {
            for (r in listOf(android.app.UiAutomation.ROTATION_FREEZE_90, android.app.UiAutomation.ROTATION_FREEZE_270, android.app.UiAutomation.ROTATION_FREEZE_0)) {
                ui.setRotation(r)
                Thread.sleep(1500)
                compose.waitForIdle()
                val root = compose.onRoot().getBoundsInRoot()
                assertTrue("Camera screen should stay portrait (rotation $r): $root", root.bottom > root.right)
                for (cd in listOf("Take photo", "Switch camera", "Menu: library, editor, presets, looks and settings", "Open last photo")) {
                    val b = compose.onNodeWithContentDescription(cd).assertIsDisplayed().getBoundsInRoot()
                    assertTrue("$cd is outside the window at rotation $r: $b vs $root",
                        b.left >= root.left - 1.dp && b.right <= root.right + 1.dp && b.top >= root.top - 1.dp && b.bottom <= root.bottom + 1.dp)
                }
            }
        } finally {
            ui.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
    }

    /** The selected tab survives rotation (no state loss on configuration change). */
    @Test fun selectedTabSurvivesRotation() {
        compose.tab("Looks").performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(1500)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Reference chart, original").assertIsDisplayed()
    }

    /** At the largest system font size every tab still opens and shows its controls. */
    @Test fun largestFontKeepsNavigationUsable() {
        // fontScale is not in the activity's configChanges, so the system recreates it by itself;
        // an extra scenario.recreate() on top raced with that.
        shell("settings put system font_scale 2.0")
        Thread.sleep(3000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Take photo").assertIsDisplayed()
        for (t in listOf("Presets", "Looks", "Editor", "Library", "Camera")) {
            compose.tab(t).assertIsDisplayed().performClick()
            compose.waitForIdle()
        }
    }
}
