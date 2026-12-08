package com.s25studio.camera

import android.Manifest
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
        for ((tab, marker) in listOf("Presets" to null, "Looks" to "Export as .cube LUT", "Editor" to "No photo open", "Library" to null, "Manual" to null)) {
            compose.tab(tab).performClick()
            marker?.let { m -> compose.waitUntil(10_000) { compose.onAllNodesWithText(m).fetchSemanticsNodes().isNotEmpty() } }
            check()
        }
    }
}
