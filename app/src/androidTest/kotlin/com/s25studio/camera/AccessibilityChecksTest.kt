package com.s25studio.camera

import android.Manifest
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Google's Accessibility Test Framework (the engine behind Accessibility Scanner) on the real app:
 * every screen is checked for touch target size, missing labels, duplicate descriptions, clickable
 * text spans, text contrast and traversal order. Any ERROR fails the test with the offending view.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityChecksTest {
    private val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(permission).around(compose)

    private fun check() {
        compose.waitForIdle()
        compose.onRoot().tryPerformAccessibilityChecks()
    }

    @Test fun everyTabPassesAccessibilityChecks() {
        compose.enableAccessibilityChecks(
            AccessibilityValidator().setRunChecksFromRootView(true).setThrowExceptionFor(AccessibilityCheckResultType.ERROR)
        )
        check() // Camera
        for ((tab, marker) in listOf("Presets" to null, "Looks" to "Export as .cube LUT", "Editor" to "No photo open", "Library" to null)) {
            compose.tab(tab).performClick()
            marker?.let { m -> compose.waitUntil(10_000) { compose.onAllNodesWithText(m).fetchSemanticsNodes().isNotEmpty() } }
            check()
        }
    }

    /** A library with photos (favourite, RAW badge) and the long-press actions dialog. */
    @Test fun libraryWithPhotos() {
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val dir = java.io.File(ctx.cacheDir, "a11y").apply { mkdirs() }
        kotlinx.coroutines.runBlocking {
            repeat(4) { i ->
                val f = java.io.File(dir, "p$i.jpg")
                val bmp = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1E88E5.toInt() + i * 0x202000) }
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                ctx.graph.db.photos().insert(com.s25studio.camera.data.PhotoEntity(displayUri = android.net.Uri.fromFile(f).toString(), originalPath = f.absolutePath,
                    rawUri = if (i == 2) "content://a11y/raw" else null, createdAt = 1_765_000_000_000L + i, width = 400, height = 300, mode = "AUTO_SCENE",
                    look = "NAT", recipeJson = com.s25studio.engine.imaging.EditRecipe.NONE.toJson(), summary = "ISO 100 · 1/120 s · Wide", favourite = i == 1))
            }
        }
        compose.enableAccessibilityChecks(
            AccessibilityValidator().setRunChecksFromRootView(true).setThrowExceptionFor(AccessibilityCheckResultType.ERROR)
        )
        compose.tab("Library").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("ISO 100", substring = true)).fetchSemanticsNodes().size >= 4 }
        check()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("ISO 100", substring = true))[0]
            .performTouchInput { longClick() }
        // Long-press selects; the batch bar (Look, Paste edits, Favourite, Export, Details, Delete) appears.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 selected").fetchSemanticsNodes().isNotEmpty() }
        check()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("ISO 100", substring = true))[1].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("2 selected").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Look").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Apply a look to 2 photos").fetchSemanticsNodes().isNotEmpty() }
        check()
        compose.onNodeWithText("Classic Mono 400").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("2 selected").fetchSemanticsNodes().isEmpty() }
        // Details of a single photo are one tap away.
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("ISO 100", substring = true))[0]
            .performTouchInput { longClick() }
        compose.onNodeWithText("Details").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Close").fetchSemanticsNodes().isNotEmpty() }
        check()
        // Open the photo in the editor and save its edits as a named look, typing the name.
        compose.onNodeWithText("Edit").performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("More", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(androidx.compose.ui.test.hasContentDescription("More", substring = true)).performClick()
        compose.onNode(androidx.compose.ui.test.hasText("Save as look") and androidx.compose.ui.test.SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsProperties.Role)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Name").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Blue hour")
        check()
        compose.onNode(androidx.compose.ui.test.hasText("Save") and androidx.compose.ui.test.hasClickAction()).performClick()
        compose.waitUntil(10_000) { ctx.graph.looks.looks.value.any { it.name == "Blue hour" } }
    }
}
