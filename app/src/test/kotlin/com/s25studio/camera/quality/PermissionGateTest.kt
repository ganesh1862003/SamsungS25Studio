package com.s25studio.camera.quality

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.s25studio.camera.MainActivity
import com.s25studio.camera.S25App
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** First launch without camera permission: the app explains why and offers a clear way forward. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = S25App::class, qualifiers = "w384dp-h832dp-port-xxhdpi")
class PermissionGateTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun withoutPermissionTheAppExplainsAndAsks() {
        compose.waitForIdle()
        compose.onNodeWithText("Camera access is needed", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow camera").assertIsDisplayed().assertHasClickAction()
        val issues = A11yAudit.run(compose)
        assertTrue("Permission screen accessibility issues:\n - " + issues.joinToString("\n - "), issues.isEmpty())
    }
}
