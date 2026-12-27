package com.s25studio.camera

import android.Manifest
import android.app.Activity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import com.s25studio.camera.data.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * What only the running app can show: how it sits between the system bars, that Back works
 * everywhere, and Google's accessibility checks on settings, sheets, menus and dialogs. Each step
 * also takes a real screenshot (/sdcard/Download/s25shots, collected by emulator_quality.sh).
 */
@RunWith(AndroidJUnit4::class)
class UiStandardsTest {
    private val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(permission).around(compose)

    private val graph get() = InstrumentationRegistry.getInstrumentation().targetContext.graph
    private fun theme(m: ThemeMode) { runBlocking { graph.settings.update { it.copy(theme = m) } }; compose.waitForIdle() }

    @After fun restore() = theme(com.s25studio.camera.data.AppSettings().theme)

    private fun shell(cmd: String) {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(700) // let the window's own fade finish
        shell("mkdir -p /sdcard/Download/s25shots")
        shell("screencap -p /sdcard/Download/s25shots/$name.png")
    }

    private fun waitForText(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Checks the top-most window (sheet, menu or dialog), or the screen. */
    private fun check(name: String) {
        shot(name)
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().size - 1].tryPerformAccessibilityChecks()
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription("Menu:", substring = true).performClick()
        waitForText("Settings")
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        waitForText("Fast shutter")
    }

    @Test fun cameraSheetsMenusAndSettingsPassAccessibilityChecks() {
        compose.enableAccessibilityChecks(
            AccessibilityValidator().setRunChecksFromRootView(true).setThrowExceptionFor(AccessibilityCheckResultType.ERROR)
        )
        compose.waitUntil(20_000) { compose.onAllNodes(hasContentDescription("Zoom", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        check("camera")
        compose.onNodeWithContentDescription("Menu:", substring = true).performClick()
        waitForText("Settings")
        check("camera_menu")
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        waitForText("Fast shutter")
        check("settings")
        compose.onNode(hasText("Grid") and hasClickAction()).performScrollTo().performClick()
        waitForText("Rule of thirds")
        check("settings_grid")
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        back()
        compose.onNodeWithContentDescription("Photo style:", substring = true).performClick()
        waitForText("Photo style")
        check("photo_style")
        shell("input keyevent 4") // Back closes the sheet, not the app
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Photo style").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Manual controls").performClick()
        compose.waitForIdle()
        check("manual_controls")
        compose.onNodeWithContentDescription("Manual controls").performClick()
    }

    @Test fun textDialogsNameTheirFields() {
        compose.enableAccessibilityChecks(
            AccessibilityValidator().setRunChecksFromRootView(true).setThrowExceptionFor(AccessibilityCheckResultType.ERROR)
        )
        compose.tab("Presets").performClick()
        compose.onNodeWithContentDescription("Import, export and restore").performClick()
        waitForText("Import preset code")
        check("presets_menu")
        compose.onNodeWithText("Import preset code").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction() and hasText("Code, starts with S25P1:")).fetchSemanticsNodes().isNotEmpty() }
        check("import_code")
        compose.onNodeWithText("Cancel").performClick()
    }

    /** The title sits right under the status bar: no second gap, and nothing under the clock. */
    @Test fun appBarsSitDirectlyUnderTheStatusBar() {
        fun statusBar(a: Activity) = ViewCompat.getRootWindowInsets(a.window.decorView)!!.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top / a.resources.displayMetrics.density
        for (screen in listOf("Presets", "Looks", "Library", "Settings")) {
            if (screen == "Settings") { compose.tab("Camera").performClick(); compose.waitForIdle(); openSettings() } else compose.tab(screen).performClick()
            compose.waitForIdle()
            shot("bars_" + screen.lowercase())
            var status = 0f
            compose.activityRule.scenario.onActivity { status = statusBar(it) }
            assertTrue("The emulator reports no status bar", status > 0f)
            val top = compose.onNode(hasText(screen) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).getBoundsInRoot().top.value
            assertTrue("$screen title starts at $top dp; the status bar ends at $status dp", top >= status && top < status + 30f)
        }
    }

    /** Clock and battery stay readable: light icons on the camera in any theme, dark ones on a light screen. */
    @Test fun systemBarIconsFollowTheScreenNotThePhone() {
        fun darkIcons(): Boolean {
            compose.waitForIdle()
            var r = false
            compose.activityRule.scenario.onActivity { r = WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars }
            return r
        }
        theme(ThemeMode.LIGHT)
        shot("light_camera")
        assertEquals("camera, light theme", false, darkIcons())
        compose.tab("Presets").performClick()
        shot("light_presets")
        assertEquals("presets, light theme", true, darkIcons())
        theme(ThemeMode.DARK)
        assertEquals("presets, dark theme", false, darkIcons())
    }

    @Test fun backReturnsToTheCamera() {
        for (screen in listOf("Presets", "Looks", "Editor", "Library")) {
            compose.tab(screen).performClick()
            compose.waitForIdle()
            back()
            compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Take photo")).fetchSemanticsNodes().isNotEmpty() }
        }
        openSettings()
        back()
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Take photo")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The lowest text field in the app: the keyboard must not cover it. */
    @Test fun keyboardDoesNotCoverTheFieldBeingTyped() {
        shell("settings put secure show_ime_with_hard_keyboard 1")
        compose.tab("Looks").performClick()
        compose.waitForIdle()
        val field = compose.onNode(hasSetTextAction())
        field.performScrollTo().performClick()
        Thread.sleep(2500)
        shot("keyboard")
        var imeTop = Float.MAX_VALUE
        compose.activityRule.scenario.onActivity { a ->
            val i = ViewCompat.getRootWindowInsets(a.window.decorView)!!.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (i > 0) imeTop = (a.window.decorView.height - i) / a.resources.displayMetrics.density
        }
        org.junit.Assume.assumeTrue("The emulator showed no keyboard", imeTop < Float.MAX_VALUE)
        val bottom = field.getBoundsInRoot().bottom.value
        assertTrue("The field ends at $bottom dp, under the keyboard that starts at $imeTop dp", bottom <= imeTop + 1f)
    }
}
