package com.s25studio.camera.quality

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.s25studio.camera.S25App
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.ui.SettingsViewModel
import com.s25studio.camera.ui.components.ActionChip
import com.s25studio.camera.ui.components.CameraMenu
import com.s25studio.camera.ui.components.ModeStrip
import com.s25studio.camera.ui.components.Pill
import com.s25studio.camera.ui.components.StudioChip
import com.s25studio.camera.ui.components.ZoomTray
import com.s25studio.camera.ui.components.announced
import com.s25studio.camera.ui.screens.SettingsScreen
import com.s25studio.camera.ui.screens.TextInputDialog
import com.s25studio.camera.ui.theme.S25Theme
import com.s25studio.core.model.CameraMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * What opens on top of a screen (menus and dialogs), audited like the screens themselves, and what
 * TalkBack is told about each kind of control. On the S25 upright, at 200% font size, and sideways,
 * where a dialog has the least height.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = S25App::class)
class DialogsAndMenusTest(private val name: String, private val qualifiers: String, private val fontScale: Float) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = listOf(
            arrayOf<Any>("s25_dark", "w384dp-h832dp-port-xxhdpi", 1f),
            arrayOf<Any>("s25_font200", "w384dp-h832dp-port-xxhdpi", 2f),
            arrayOf<Any>("s25_landscape", "w832dp-h384dp-land-xxhdpi", 1f),
        )

        private val outDir: File by lazy {
            File(System.getProperty("s25.screenshotDir") ?: "build/outputs/ui-screenshots").apply { mkdirs() }
        }
    }

    private val compose = createComposeRule()
    private val sizeRule = TestRule { base, _ ->
        object : Statement() { override fun evaluate() { RuntimeEnvironment.setQualifiers(qualifiers); base.evaluate() } }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(sizeRule).around(compose)

    private val app get() = ApplicationProvider.getApplicationContext<S25App>()

    @org.junit.After fun closeDatabase() { runCatching { app.graph.db.close() } }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            S25Theme(AppSettings().uiStyle, AppSettings().theme) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun audit(step: String, window: SemanticsMatcher) {
        compose.waitForIdle()
        compose.onNode(window).captureRoboImage(File(outDir, "popup_${step}__$name.png").path)
        val issues = A11yAudit.run(compose)
        assertTrue("$step [$name] accessibility issues:\n - " + issues.joinToString("\n - "), issues.isEmpty())
    }

    private fun role(r: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, r)

    @Test fun cameraMenu() {
        var opened = ""
        show { Box(Modifier.fillMaxSize()) { CameraMenu(listOf(Triple("Library", Icons.Outlined.Collections, "library")), { opened = it }, { opened = "settings" }) } }
        compose.onNodeWithContentDescription("Menu:", substring = true).performClick()
        audit("camera_menu", isPopup())
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        compose.waitForIdle()
        assertTrue(opened == "settings")
        compose.onNodeWithText("Library").assertDoesNotExist()
    }

    @Test fun everySettingsDialogOpensAndCloses() {
        show { SettingsScreen(AppSettings(), SettingsViewModel(app.graph), device = Fixtures.device, selfTestReport = null, onRunSelfTest = {}, onBack = {}) }
        for (row in listOf("Image processing", "Background blur in Portrait mode", "Skin", "Grid", "Theme", "Style", "Reset settings")) {
            compose.onNode(hasText(row) and hasClickAction()).performScrollTo().performClick()
            audit("settings_" + row.lowercase().replace(' ', '_'), isDialog())
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Cancel").assertDoesNotExist()
        }
    }

    @Test fun textInputDialogIsLabelled() {
        show { TextInputDialog("Rename preset", "Evening", "Name", {}) {} }
        compose.onNode(hasText("Name") and hasText("Evening")).assertExists()
        audit("rename", isDialog())
    }

    @Test fun controlsSayWhatTheyAre() {
        var zoom by mutableStateOf(1)
        show {
            androidx.compose.foundation.layout.Column {
                StudioChip(true, {}, label = { androidx.compose.material3.Text("One of a group") })
                StudioChip(true, {}, label = { androidx.compose.material3.Text("On or off") }, role = Role.Checkbox)
                ActionChip({}, { androidx.compose.material3.Text("Does something") })
                Pill("Choice", true, {})
                Pill("Fix it", true, {}, action = true)
                ZoomTray(listOf("0.6x" to null, "1x" to null, "9.5x" to null, "10x" to null), zoom, { zoom = it })
                ModeStrip(CameraMode.AUTO_SCENE, emptyMap(), true, {})
                androidx.compose.material3.Text("Photo saved", Modifier.announced())
            }
        }
        val noState = SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)
        compose.onNodeWithText("One of a group").assert(role(Role.RadioButton)).assertIsSelected()
        compose.onNodeWithText("On or off").assert(role(Role.Checkbox)).assertIsSelected()
        compose.onNodeWithText("Does something").assert(role(Role.Button)).assert(noState)
        compose.onNodeWithText("Choice").assert(role(Role.RadioButton)).assertIsSelected()
        compose.onNodeWithText("Fix it").assert(role(Role.Button)).assert(noState)
        compose.onNodeWithText(CameraMode.AUTO_SCENE.title).assert(role(Role.Tab)).assertIsSelected()
        compose.onNodeWithContentDescription("Zoom 9.5x").performClick()
        compose.onNodeWithContentDescription("Zoom 9.5x").assert(role(Role.RadioButton)).assertIsSelected()
        compose.onNodeWithText("Photo saved").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val issues = A11yAudit.run(compose)
        assertTrue(issues.joinToString("\n"), issues.isEmpty())
    }
}
