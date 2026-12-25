package com.s25studio.camera.quality

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.s25studio.camera.S25App
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.processing.AiStatus
import com.s25studio.camera.processing.PhotoAi
import com.s25studio.camera.processing.PhotoAiException
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.camera.ui.LibraryViewModel
import com.s25studio.camera.ui.SettingsViewModel
import com.s25studio.camera.ui.screens.EditorScreen
import com.s25studio.camera.ui.screens.LookPickerSheet
import com.s25studio.camera.ui.screens.LooksScreen
import com.s25studio.camera.ui.theme.S25Theme
import com.s25studio.core.model.LookId
import com.s25studio.engine.imaging.ApplyTarget
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.EditorTool
import com.s25studio.engine.imaging.SavedLook
import com.s25studio.engine.imaging.ToolGroup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
 * Drives every new editor, looks and library feature the way a person would (tap groups and tools,
 * swipe the photo, pin a fave, open history, save and share a look, batch edit) and audits
 * accessibility after each step: labels, 48dp touch targets and clipped text. Runs at the normal
 * font size and at 200%, where layouts break first.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = S25App::class)
class FeatureFlowTest(private val fontScale: Float) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "font{0}")
        fun scales() = listOf(1f, 2f)

        private val outDir: File by lazy {
            File(System.getProperty("s25.screenshotDir") ?: "build/outputs/ui-screenshots").apply { mkdirs() }
        }
    }

    private val compose = createComposeRule()
    private val sizeRule = TestRule { base, _ ->
        object : Statement() { override fun evaluate() { RuntimeEnvironment.setQualifiers("w384dp-h832dp-port-xxhdpi"); base.evaluate() } }
    }
    @get:Rule val chain: RuleChain = RuleChain.outerRule(sizeRule).around(compose)

    private val app get() = ApplicationProvider.getApplicationContext<S25App>()
    private val tag get() = "font${(fontScale * 100).toInt()}"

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

    /** Screenshot plus accessibility audit of whatever is on screen now. */
    private fun audit(step: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(outDir, "flow_${step}__$tag.png").path)
        val issues = A11yAudit.run(compose)
        assertTrue("$step [$tag] accessibility issues:\n - " + issues.joinToString("\n - "), issues.isEmpty())
    }

    private fun pump(what: String = "condition", until: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000L
        while (!until()) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            if (System.nanoTime() > end) throw AssertionError("Timed out waiting for $what")
        }
    }

    private fun openPhoto(ai: PhotoAi = app.graph.photoAi): EditorViewModel {
        val dir = File(app.cacheDir, "fixtures").apply { mkdirs() }
        kotlin.concurrent.thread { app.graph.db.clearAllTables() }.join()
        // Settings outlive a test in this process: start each one with no fave history.
        runBlocking { app.graph.settings.update { it.copy(editorUsage = "", editorPinned = "") } }
        val id = runBlocking { app.graph.db.photos().insert(Fixtures.photo(dir, 3)) }
        val vm = EditorViewModel(app.graph, ai)
        vm.open(id)
        pump("photo to open") { vm.ui.value.photo != null && vm.ui.value.preview != null }
        return vm
    }

    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
    private val notFave = SemanticsMatcher("not a Faves chip") { n ->
        n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.none { it.startsWith("Fave:") }
    }

    private fun selectTool(t: EditorTool) {
        compose.onNode(hasText(t.group.label) and isTab).performScrollTo().performClick()
        if (EditorTool.inGroup(t.group).size > 1)
            compose.onNode(hasText(t.label) and hasClickAction() and notFave and !isTab).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(t.description).assertExists()
    }

    @Test fun everyEditorToolOpensAndPassesAudit() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        // Four groups, not ten tabs.
        ToolGroup.entries.forEach { compose.onNode(hasText(it.label) and isTab).assertExists() }
        for (t in EditorTool.entries) {
            selectTool(t)
            audit("editor_${t.name.lowercase()}")
        }
    }

    /** Stands in for Gemini Nano, which only runs on supported phones. */
    private class FakeAi(var state: AiStatus = AiStatus.Ready, var answer: () -> String = { "" }) : PhotoAi {
        var prompt = ""
        override suspend fun status() = state
        override fun download() = kotlinx.coroutines.flow.flow { emit(120_000_000L); state = AiStatus.Ready }
        override suspend fun modelName(): String? = "nano-test"
        override suspend fun warmUp() = Unit
        override fun close() = Unit
        override suspend fun ask(prompt: String, photo: android.graphics.Bitmap): String { this.prompt = prompt; return answer() }
    }

    @Test fun coachDownloadsThenAdvisesAndItsEditsCanBeUndone() {
        val ai = FakeAi(AiStatus.NeedsDownload) { "GOOD: Strong diagonal colour.\nTIP: Keep the horizon level.\nEDIT: contrast | whole | +20 | more punch\nEDIT: vibrance | whole | +15 | livelier colours" }
        val vm = openPhoto(ai)
        show { EditorScreen(vm) {} }
        selectTool(EditorTool.COACH)
        pump("status") { vm.ui.value.coach.status == AiStatus.NeedsDownload }
        audit("editor_coach_download")
        vm.downloadCoach()
        pump("model ready") { vm.ui.value.coach.status == AiStatus.Ready }
        vm.coachPhoto()
        pump("advice") { vm.ui.value.coach.advice != null }
        assertTrue("ISO 100" in ai.prompt)
        compose.waitForIdle()
        compose.onNodeWithText("Keep the horizon level.").assertExists()
        audit("editor_coach_advice")
        compose.onNodeWithContentDescription("Apply Contrast +20").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        pump("contrast") { vm.ui.value.recipe.grade.contrast == 0.2f }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Contrast +20, applied").assertExists()
        audit("editor_coach_applied")
        vm.undo()
        assertEquals(0f, vm.ui.value.recipe.grade.contrast, 0f)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Apply Contrast +20").assertExists()
    }

    @Test fun coachTurnsPlainWordsIntoOneUndoableEdit() {
        val ai = FakeAi { "EDIT: warmth | whole | +30\nEDIT: contrast | whole | +10" }
        val vm = openPhoto(ai)
        val before = vm.ui.value.recipe
        vm.askForEdit("make it warmer")
        pump("edit") { vm.ui.value.recipe != before }
        assertTrue(ai.prompt.endsWith("make it warmer"))
        assertEquals(12f, vm.ui.value.recipe.grade.temperature, 1e-3f)
        pump("idle") { vm.ui.value.coach.busy == null }
        vm.undo()
        assertEquals(before, vm.ui.value.recipe)
        // The test photo has no sky: say so instead of claiming an edit that does nothing.
        ai.answer = { "EDIT: warmth | sky | +30" }
        vm.askForEdit("make the sky warmer")
        pump("no sky") { vm.ui.value.coach.busy == null && vm.ui.value.coach.error?.contains("No sky") == true }
        assertEquals(before, vm.ui.value.recipe)
        // Refusals, nonsense and failures change nothing and say why.
        for ((reply, shown) in listOf<Pair<() -> String, String>>({ "NO: I can't remove people." } to "remove people", { "Sure!" } to "other words",
            { throw PhotoAiException("The model is busy.") } to "busy")) {
            ai.answer = reply
            vm.askForEdit("remove the man")
            pump(shown) { vm.ui.value.coach.busy == null && vm.ui.value.coach.error?.contains(shown) == true }
            assertEquals(before, vm.ui.value.recipe)
        }
    }

    @Test fun applyToOffersWholeSubjectBackgroundSky() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        selectTool(EditorTool.LIGHT)
        ApplyTarget.entries.forEach { compose.onNodeWithContentDescription("Apply to ${it.label}").assertExists() }
        compose.onNodeWithContentDescription("Apply to Sky").performScrollTo().performClick()
        audit("editor_apply_sky")
        // Not offered for tools that cannot be targeted.
        selectTool(EditorTool.DETAIL)
        assertTrue(compose.onAllNodesWithText("Apply to").fetchSemanticsNodes().isEmpty())
    }

    @Test fun swipeOnPhotoChangesTheValueAndAddsHistory() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        selectTool(EditorTool.LIGHT)
        val before = vm.ui.value.recipe
        compose.onNodeWithContentDescription("Edited photo", substring = true).performTouchInput { swipeRight() }
        pump { vm.ui.value.recipe != before }
        assertNotEquals(before.grade.exposureEv, vm.ui.value.recipe.grade.exposureEv)
        assertTrue(vm.ui.value.undo.isNotEmpty())
        // History lists the step and can remove it.
        compose.onNodeWithContentDescription("More", substring = true).performClick()
        compose.onNodeWithText("History", substring = true).performClick()
        compose.waitForIdle()
        audit("editor_history")
        compose.onNodeWithContentDescription("Remove", substring = true).performClick()
        pump { vm.ui.value.recipe.grade.exposureEv == 0f }
    }

    @Test fun pinningAToolPutsItInFaves() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        selectTool(EditorTool.MOTION_BLUR)
        compose.onNodeWithContentDescription("Pin Motion blur to Faves").performScrollTo().performClick()
        pump { EditorTool.MOTION_BLUR in vm.ui.value.faves }
        compose.onNodeWithContentDescription("Fave: Motion blur").assertExists()
        audit("editor_faves_pinned")
    }

    @Test fun curvePresetsAndChannels() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        selectTool(EditorTool.CURVE)
        compose.onNode(hasText("Punchy") and hasClickAction()).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        pump("Punchy curve (curve now ${vm.ui.value.recipe.grade.curve}, masks ${vm.ui.value.recipe.masks.map { it.name }})") {
            !vm.ui.value.recipe.grade.curve.isIdentity || vm.ui.value.recipe.masks.any { !it.grade.curve.isIdentity }
        }
        compose.onNode(hasText("Red") and hasClickAction()).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        audit("editor_curve_red")
    }

    @Test fun copyAndPasteEditsFromTheMenu() {
        val vm = openPhoto()
        show { EditorScreen(vm) {} }
        vm.edit { it.copy(look = LookId.FILM_GOLD, lookIntensity = 0.8f) }
        compose.onNodeWithContentDescription("More", substring = true).performClick()
        compose.onNodeWithText("Copy edits").performClick()
        pump("edits to be copied") { vm.ui.value.hasClipboard }
        vm.reset()
        pump("reset") { vm.ui.value.recipe.look == LookId.NONE }
        compose.onNodeWithContentDescription("More", substring = true).performClick()
        compose.onNodeWithText("Paste edits").performClick()
        pump("paste") { vm.ui.value.recipe.look == LookId.FILM_GOLD }
    }

    /** The Save as look dialog (with its text field) is audited on the emulator; see AccessibilityChecksTest. */
    @Test fun savedLookKeepsColourAndSharesAsCode() {
        val vm = openPhoto()
        vm.edit { it.copy(look = LookId.FILM_GOLD, lookIntensity = 0.8f) }
        vm.saveLook("Gold test")
        pump("look to be saved") { app.graph.looks.looks.value.any { it.name == "Gold test" } }
        val saved = app.graph.looks.looks.value.first { it.name == "Gold test" }
        assertEquals(LookId.FILM_GOLD, saved.recipe.look)
        assertEquals(saved.recipe.look, SavedLook.fromShareCode(saved.toShareCode()).recipe.look)
    }

    @Test fun looksScreenShowsFilmMyLooksAndLuts() {
        runBlocking { app.graph.looks.saveLook("Evening", EditRecipe(look = LookId.FILM_STREET)) }
        show { LooksScreen(AppSettings(), SettingsViewModel(app.graph)) { _, _ -> } }
        pump { app.graph.looks.looks.value.isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Film").assertExists()
        LookId.filmLooks.forEach { compose.onNodeWithText(it.title, substring = true).assertExists() }
        compose.onNodeWithText("Evening").performScrollTo()
        compose.onNodeWithContentDescription("Copy share code for Evening").assertExists()
        compose.onNodeWithText("Import .cube LUT").performScrollTo()
        audit("looks_my_looks")
    }

    @Test fun cameraLookPickerHasFilmAndStrength() {
        var picked: LookId? = null
        show { LookPickerSheet(LookId.NAT, 1f) { l, _ -> picked = l } }
        compose.onNodeWithText("Strength", substring = true).assertExists()
        audit("camera_look_picker")
        compose.onNodeWithText(LookId.FILM_MONO.title).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(LookId.FILM_MONO, picked)
    }

    @Test fun libraryBatchAppliesLookToEverySelectedPhoto() {
        val dir = File(app.cacheDir, "fixtures").apply { mkdirs() }
        kotlin.concurrent.thread { app.graph.db.clearAllTables() }.join()
        val ids = runBlocking { (0 until 3).map { app.graph.db.photos().insert(Fixtures.photo(dir, it)) } }
        val vm = LibraryViewModel(app.graph)
        vm.toggleSelect(ids[0]); vm.toggleSelect(ids[2])
        assertEquals(setOf(ids[0], ids[2]), vm.selection.value)
        vm.batchLook(LookId.FILM_PORTRAIT, 0.7f)
        pump { vm.selection.value.isEmpty() && vm.progress.value == null }
        val rows = runBlocking { ids.map { app.graph.db.photos().get(it)!! } }
        assertEquals(LookId.FILM_PORTRAIT, EditRecipe.fromJson(rows[0].recipeJson).look)
        assertEquals(LookId.FILM_PORTRAIT, EditRecipe.fromJson(rows[2].recipeJson).look)
        assertEquals(LookId.NONE, EditRecipe.fromJson(rows[1].recipeJson).look)
        // Paste keeps each photo's own crop.
        app.graph.looks.clipboard = EditRecipe(look = LookId.FILM_MONO)
        vm.toggleSelect(ids[1])
        vm.batchPaste()
        pump { vm.selection.value.isEmpty() && vm.progress.value == null }
        assertEquals(LookId.FILM_MONO, EditRecipe.fromJson(runBlocking { app.graph.db.photos().get(ids[1])!! }.recipeJson).look)
    }
}
