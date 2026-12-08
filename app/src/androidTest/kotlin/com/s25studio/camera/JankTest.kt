package com.s25studio.camera

import android.Manifest
import android.util.Log
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Frame pacing while switching tabs and scrolling the preset list, read from the system's own
 * frame statistics (dumpsys gfxinfo). The CI emulator renders in software, so the threshold only
 * catches gross regressions; numbers are logged for the report. Real jank must be judged on the S25.
 */
@RunWith(AndroidJUnit4::class)
class JankTest {
    private val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(permission).around(compose)

    private fun shell(cmd: String): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(cmd)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
    }

    @Test fun navigationAndScrollingFramePacing() {
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        compose.waitForIdle()
        shell("dumpsys gfxinfo $pkg reset")
        repeat(2) {
            compose.tab("Presets").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Search presets or tags").fetchSemanticsNodes().isNotEmpty() }
            repeat(3) { compose.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.3f) } }
            repeat(3) { compose.onRoot().performTouchInput { swipeDown(startY = height * 0.3f, endY = height * 0.8f) } }
            for (t in listOf("Looks", "Library", "Editor", "Camera")) { compose.tab(t).performClick(); compose.waitForIdle() }
        }
        val out = shell("dumpsys gfxinfo $pkg")
        val total = Regex("Total frames rendered: (\\d+)").find(out)?.groupValues?.get(1)?.toInt() ?: 0
        val janky = Regex("Janky frames: (\\d+) \\(([\\d.]+)%\\)").find(out)
        val pct = janky?.groupValues?.get(2)?.toDouble() ?: 0.0
        val p90 = Regex("90th percentile: (\\d+)ms").find(out)?.groupValues?.get(1)
        val p99 = Regex("99th percentile: (\\d+)ms").find(out)?.groupValues?.get(1)
        Log.i("S25Quality", "FRAMES total=$total janky=${janky?.groupValues?.get(1)} ($pct%) p90=${p90}ms p99=${p99}ms")
        println("S25Quality FRAMES total=$total janky=$pct% p90=${p90}ms p99=${p99}ms")
        assertTrue("No frames were recorded", total > 0)
        // With software rendering almost every frame misses 16 ms, so the janky-frame share swings
        // between runs (43-60% on unchanged code) and says little about the app. What the emulator
        // can catch is a freeze: assert on frame-time percentiles and only report the share.
        val p90ms = p90?.toInt() ?: 0
        val p99ms = p99?.toInt() ?: 0
        assertTrue("p90 frame time ${p90ms}ms (budget 250ms on the emulator); janky $pct%", p90ms < 250)
        assertTrue("p99 frame time ${p99ms}ms (budget 700ms: a visible freeze); janky $pct%", p99ms < 700)
    }
}
