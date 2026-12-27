package com.s25studio.camera.quality

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.s25studio.camera.S25App
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.data.ThemeMode
import com.s25studio.camera.data.UiStyle
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.camera.ui.LibraryViewModel
import com.s25studio.camera.ui.PresetsViewModel
import com.s25studio.camera.ui.SettingsViewModel
import com.s25studio.camera.ui.components.CameraLayout
import com.s25studio.camera.ui.components.CameraMenu
import com.s25studio.camera.ui.components.CameraTopRow
import com.s25studio.camera.ui.components.DirectorCard
import com.s25studio.camera.ui.components.GridOverlay
import com.s25studio.camera.ui.components.Histogram
import com.s25studio.camera.ui.components.LevelIndicator
import com.s25studio.camera.ui.components.ModeStrip
import com.s25studio.camera.ui.components.ShutterRow
import com.s25studio.camera.ui.components.ZoomTray
import com.s25studio.camera.ui.components.Pill
import com.s25studio.camera.ui.components.ReadoutRow
import com.s25studio.camera.ui.components.ShutterButton
import com.s25studio.camera.ui.screens.DirectorSheet
import com.s25studio.camera.ui.screens.EditorScreen
import com.s25studio.camera.ui.screens.LibraryScreen
import com.s25studio.camera.ui.screens.LookPickerSheet
import com.s25studio.camera.ui.screens.LooksScreen
import com.s25studio.camera.ui.screens.PermissionScreen
import com.s25studio.camera.ui.screens.PresetsScreen
import com.s25studio.camera.ui.screens.SettingsScreen
import com.s25studio.camera.ui.theme.S25Theme
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ProcessingLevel
import com.s25studio.engine.preset.PresetLibrary
import kotlinx.coroutines.runBlocking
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
 * Every screen that can run without a camera, rendered on the JVM (Robolectric) across phone,
 * small phone, landscape, foldable and tablet sizes, at 100% and 200% font size, in dark and light
 * themes and both interface styles. Each render is audited (touch targets, labels, clipped text)
 * and saved as a PNG for visual review (build/outputs/ui-screenshots, uploaded by CI).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = S25App::class)
class ScreenQualityTest(private val v: Variant) {

    data class Variant(val name: String, val qualifiers: String, val fontScale: Float = 1f, val theme: ThemeMode = ThemeMode.DARK, val style: UiStyle = UiStyle.GALAXY_NATIVE) {
        override fun toString() = name
    }

    companion object {
        /** Galaxy S25: 1080 x 2340 px at 450 dpi = 384 x 832 dp. */
        private const val S25 = "w384dp-h832dp-port-xxhdpi"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants() = listOf(
            Variant("s25_dark", S25),
            Variant("s25_light", S25, theme = ThemeMode.LIGHT),
            Variant("s25_pro_dark", S25, style = UiStyle.STUDIO_PRO),
            Variant("s25_pro_light", S25, theme = ThemeMode.LIGHT, style = UiStyle.STUDIO_PRO),
            Variant("s25_font130", S25, fontScale = 1.3f),
            Variant("s25_font200", S25, fontScale = 2f),
            Variant("s25_landscape", "w832dp-h384dp-land-xxhdpi"),
            Variant("small_phone", "w320dp-h568dp-port-xhdpi"),
            Variant("small_phone_font200", "w320dp-h568dp-port-xhdpi", fontScale = 2f),
            Variant("foldable_open", "w673dp-h841dp-port-xhdpi"),
            Variant("tablet_landscape", "w1280dp-h800dp-land-xhdpi"),
        )

        private val outDir: File by lazy {
            File(System.getProperty("s25.screenshotDir") ?: "build/outputs/ui-screenshots").apply { mkdirs() }
        }

        /** Texts that are ellipsized by design; each has a full version elsewhere. */
        private val designedTruncation = setOf<String>()
    }

    private val compose = createComposeRule()
    private val sizeRule = TestRule { base, _ ->
        object : Statement() { override fun evaluate() { RuntimeEnvironment.setQualifiers(v.qualifiers); base.evaluate() } }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(sizeRule).around(compose)

    /**
     * Loads a ViewModel's data before anything is composed, by draining the main looper directly.
     * With the screen already composed, Robolectric spends the wait rendering frames and a Room
     * result resumed on the main thread was sometimes not delivered within 30 s on CI. The load is
     * re-issued every 5 s in case a resume is lost.
     */
    private fun loadBeforeRender(what: String, reload: () -> Unit, done: () -> Boolean) {
        val end = System.nanoTime() + 45_000_000_000L
        var next = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
            if (System.nanoTime() > next) { reload(); next = System.nanoTime() + 5_000_000_000L }
            if (System.nanoTime() > end) throw AssertionError("$what data did not load within 45 s")
        }
    }

    /** Each test starts from an empty database (Room may not be on the main thread). */
    private fun freshDatabase() = kotlin.concurrent.thread { app.graph.db.clearAllTables() }.join()

    @org.junit.After fun closeDatabase() {
        // A fresh app (and Room instance) per test: close this one so no connection outlives the test.
        runCatching { app.graph.db.close() }
    }

    private val app get() = ApplicationProvider.getApplicationContext<S25App>()
    private val settings get() = AppSettings(uiStyle = v.style, theme = v.theme)

    private fun render(screen: String, mayTruncate: Set<String> = emptySet(), waitFor: (() -> Boolean)? = null, content: @Composable () -> Unit) {
        compose.setContent {
            S25Theme(v.style, v.theme) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, v.fontScale)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        compose.waitForIdle()
        waitFor?.let { compose.waitUntil(30_000) { it() } ; compose.waitForIdle() }
        compose.onRoot().captureRoboImage(File(outDir, "${screen}__${v.name}.png").path)
        val issues = A11yAudit.run(compose, A11yAudit.Options(mayTruncate = designedTruncation + mayTruncate, requireHeading = screen != "camera" && screen != "camera_tip" && screen != "camera_overlays"))
        assertTrue("$screen [${v.name}] accessibility issues:\n - " + issues.joinToString("\n - "), issues.isEmpty())
    }

    @Test fun permission() = render("permission") { PermissionScreen(denied = false) {} }

    @Test fun permissionDenied() = render("permission_denied") { PermissionScreen(denied = true) {} }

    @Test fun settings() = render("settings") {
        SettingsScreen(settings, SettingsViewModel(app.graph), device = Fixtures.device, selfTestReport = null, onRunSelfTest = {}, onBack = {})
    }

    @Test fun looks() = render("looks") { LooksScreen(settings, SettingsViewModel(app.graph)) { _, _ -> } }

    @Test fun presets() {
        freshDatabase()
        // Warm the exact query off the main thread first; reports whether Room itself is stuck.
        val warm = java.util.concurrent.atomic.AtomicInteger(-1)
        kotlin.concurrent.thread { runBlocking { warm.set(app.graph.presetManager.all().size) } }.join(15_000)
        check(warm.get() > 0) { "Preset query did not return off the main thread within 15 s (got ${warm.get()})" }
        val vm = PresetsViewModel(app.graph)
        loadBeforeRender("presets", { vm.refresh() }) { vm.ui.value.visible.isNotEmpty() }
        render("presets") { PresetsScreen(vm) {} }
    }

    @Test fun libraryEmpty() = render("library_empty") { LibraryScreen(LibraryViewModel(app.graph), {}, {}) }

    // The populated library is covered on the emulator (AccessibilityChecksTest.libraryWithPhotos):
    // under Robolectric the ViewModel's Room Flow never delivers to the main thread, although the
    // same Flow collected on a background thread returns every row.

    @Test fun editorEmpty() = render("editor_empty") { EditorScreen(EditorViewModel(app.graph)) {} }

    @Test fun editorWithPhoto() {
        val dir = File(app.cacheDir, "fixtures").apply { mkdirs() }
        freshDatabase()
        val id = runBlocking { app.graph.db.photos().insert(Fixtures.photo(dir, 7)) }
        val vm = EditorViewModel(app.graph)
        vm.open(id)
        loadBeforeRender("editor", { vm.open(id) }) { vm.ui.value.photo != null }
        render("editor") { EditorScreen(vm) {} }
    }

    @Test fun smartDirectorSheet() = render("director_sheet") {
        DirectorSheet(Fixtures.directorReport(), PresetLibrary.all.first().let { listOf("${it.name}: ${it.mode.title}") }) {}
    }

    /** The camera screen's layout and controls around a still picture (the live camera is covered by the emulator suite). */
    private fun cameraScreen(name: String, message: String?, scene: List<Color>) = render(name) {
        CameraLayout(
            viewfinder = {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(scene)))
                GridOverlay(com.s25studio.core.model.GridType.THIRDS)
                LevelIndicator(1.5f)
            },
            top = { overlaps ->
                CameraTopRow("Vibrant", "Photo style: Vibrant Professional look", {},
                    start = {
                        CameraMenu(listOf(Triple("Library", Icons.Outlined.Collections, "library")), {}, {}, Modifier.size(48.dp))
                    },
                    end = {
                        IconButton({}, Modifier.size(48.dp)) { Icon(Icons.Outlined.FlashOff, "Flash off", tint = Color.White) }
                        IconButton({}, Modifier.size(48.dp)) { Icon(Icons.Outlined.Tune, "Manual controls", tint = Color.White) }
                    })
                ReadoutRow(listOf("ISO" to "26", "" to "1/14655", "" to "4800K"), Modifier.align(Alignment.CenterHorizontally), scrim = overlaps)
                if (message != null) Histogram(Fixtures.stats(hi = 0.05f), Modifier.padding(top = 12.dp))
            },
            bottom = { overlaps ->
                Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DirectorCard(Icons.Outlined.AutoAwesome, Color.White, if (message == null) "Sky · Sunny" else "Person · Backlit", message, "Smart Director", {},
                        action = if (message == null) null else ({ Pill("HDR", true, {}, action = true) }))
                    ZoomTray(listOf("0.6x" to null, "1x" to null, "2x" to null, "3x" to null, "10x" to null), 2, {})
                }
                ModeStrip(CameraMode.AUTO_SCENE, emptyMap(), overlaps, {})
                ShutterRow(Modifier.background(if (overlaps) Color(0xA6000000) else Color.Transparent)) {
                    Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0xFF6E7F8D)))
                    ShutterButton(busy = false, recordingLike = false, onClick = {})
                    IconButton({}, Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) { Icon(Icons.Outlined.Cameraswitch, "Switch camera", tint = Color.White) }
                }
            },
        )
    }

    @Test fun camera() = cameraScreen("camera", null, listOf(Color(0xFF5B7086), Color(0xFFB9C3CC), Color(0xFF39424A)))

    @Test fun cameraWithTipOnBrightScene() = cameraScreen("camera_tip", "Bright background: Auto will merge 3 exposures to keep it, and the face bright",
        listOf(Color.White, Color(0xFFBFD9FF), Color(0xFFFFF4D6)))

    @Test fun photoStyleSheet() = render("photo_style") {
        LookPickerSheet(LookId.VIB, 0.8f, ProcessingLevel.STOCK, {}, ImageFormat.JPEG_MAX, listOf(ImageFormat.JPEG, ImageFormat.JPEG_MAX, ImageFormat.RAW_PLUS_JPEG), {}) { _, _ -> }
    }

    /**
     * Camera overlay controls (pills, readouts, histogram, shutter) on the worst-case background:
     * a bright, sunlit scene. The live camera itself is covered by the emulator suite.
     */
    @Test fun cameraOverlayKit() = render("camera_overlays") {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.White, Color(0xFFBFD9FF), Color(0xFFFFF4D6))))) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill("NAT 80%", false, {}, sub = "Signature look; tap to cycle")
                    Spacer(Modifier.width(8.dp))
                    Pill("JPEG", false, {}, sub = "Image format")
                }
                Row(verticalAlignment = Alignment.Top) {
                    Histogram(Fixtures.stats(hi = 0.05f))
                    Spacer(Modifier.weight(1f))
                    ReadoutRow(listOf("ISO" to "100", "S" to "1/120", "WB" to "5200K", "Z" to "1.0x"))
                }
                Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    listOf("0.6x" to false, "1x" to true, "3x" to false).forEach { (l, sel) -> Pill(l, sel, {}, Modifier.padding(horizontal = 4.dp)) }
                }
            }
            ShutterButton(busy = false, recordingLike = false, onClick = {}, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
        }
    }
}
