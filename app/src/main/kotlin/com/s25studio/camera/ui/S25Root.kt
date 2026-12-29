package com.s25studio.camera.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.s25studio.camera.ui.theme.SystemBarIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.s25studio.camera.AppGraph
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.graph
import com.s25studio.camera.ui.screens.CameraScreen
import com.s25studio.camera.ui.screens.EditorScreen
import com.s25studio.camera.ui.screens.LibraryScreen
import com.s25studio.camera.ui.screens.LooksScreen
import com.s25studio.camera.ui.screens.PresetsScreen
import com.s25studio.camera.ui.screens.SettingsScreen

/** The camera's top-left menu, most used first: your photos, then editing, then shooting setups. Settings comes last, after a divider. */
private val cameraMenu = listOf(Tab.LIBRARY, Tab.EDITOR, Tab.PRESETS, Tab.LOOKS).map { Triple(it.label, it.icon, it.route) }

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    CAMERA("camera", "Camera", Icons.Outlined.PhotoCamera),
    PRESETS("presets", "Presets", Icons.Outlined.Style),
    /** Pro manual viewfinder: reached from the camera's Tune button and the self-test, not a bottom tab. */
    MANUAL("manual", "Manual", Icons.Outlined.Tune),
    LOOKS("looks", "Looks", Icons.Outlined.Contrast),
    EDITOR("editor", "Editor", Icons.Outlined.AutoFixHigh),
    LIBRARY("library", "Library", Icons.Outlined.Collections),
}

/** Simple factory: every ViewModel takes the app graph. */
class GraphViewModelFactory(private val g: AppGraph) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        CameraViewModel::class.java -> CameraViewModel(g)
        PresetsViewModel::class.java -> PresetsViewModel(g)
        EditorViewModel::class.java -> EditorViewModel(g)
        LibraryViewModel::class.java -> LibraryViewModel(g)
        SettingsViewModel::class.java -> SettingsViewModel(g)
        else -> throw IllegalArgumentException("Unknown ViewModel $modelClass")
    } as T
}

@Composable
fun S25Root(settings: AppSettings) {
    val ctx = LocalContext.current
    val factory = GraphViewModelFactory(ctx.graph)
    // Activity-scoped so the camera session and editor survive tab switches.
    val cameraVm: CameraViewModel = viewModel(factory = factory)
    val presetsVm: PresetsViewModel = viewModel(factory = factory)
    val editorVm: EditorViewModel = viewModel(factory = factory)
    val libraryVm: LibraryViewModel = viewModel(factory = factory)
    val settingsVm: SettingsViewModel = viewModel(factory = factory)

    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route ?: Tab.CAMERA.route
    val immersive = current == Tab.CAMERA.route || current == Tab.MANUAL.route

    fun go(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    SystemBarIcons(onDark = immersive || MaterialTheme.colorScheme.surface.luminance() < 0.5f)

    Scaffold(
        // The camera is black in every theme, also behind the navigation bar.
        containerColor = if (immersive) Color.Black else MaterialTheme.colorScheme.background,
        // Sideways, the camera hole is at the left or right edge: keep text out of it.
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        bottomBar = {
            // The camera is full screen like a stock camera app: no tab bar there. Other screens are in
            // the camera's top-bar menu (and the thumbnail opens Library); they show the tab bar.
            val route = current.substringBefore("?")
            if (current != "settings" && route != Tab.CAMERA.route && route != Tab.MANUAL.route) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                // Five destinations (Material 3: 3 to 5). Manual is the camera with the Pro panel open,
                // so the Camera tab stays selected there.
                Tab.entries.filter { it != Tab.MANUAL }.forEach { tab ->
                    NavigationBarItem(
                        selected = current.substringBefore("?").let { r -> r == tab.route || (tab == Tab.CAMERA && r == Tab.MANUAL.route) },
                        onClick = { go(tab.route) },
                        // The visible label names the tab for TalkBack; a description on the icon as
                        // well would make it say "Camera, Camera". Labels stay visible on every tab
                        // (Material 3: icons alone are ambiguous for most destinations).
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1) },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { pad ->
        // Each screen has its own app bar that also makes room for the status bar. Saying that this room is
        // already taken (consumeWindowInsets) stops it being added twice; imePadding keeps text fields above the keyboard.
        Box(Modifier.fillMaxSize().then(if (immersive) Modifier.padding(bottom = pad.calculateBottomPadding())
            else Modifier.padding(pad).consumeWindowInsets(pad).imePadding())) {
            NavHost(nav, startDestination = Tab.CAMERA.route) {
                composable(Tab.CAMERA.route) {
                    CameraScreen(cameraVm, settings, proLayout = false,
                        onOpenLibrary = { id -> if (id != null) { editorVm.open(id); go(Tab.EDITOR.route) } else go(Tab.LIBRARY.route) },
                        onOpenSettings = { nav.navigate("settings") },
                        screens = cameraMenu,
                        onOpenScreen = { go(it) })
                }
                composable(Tab.MANUAL.route) {
                    CameraScreen(cameraVm, settings, proLayout = true,
                        onOpenLibrary = { id -> if (id != null) { editorVm.open(id); go(Tab.EDITOR.route) } else go(Tab.LIBRARY.route) },
                        onOpenSettings = { nav.navigate("settings") },
                        screens = cameraMenu,
                        onOpenScreen = { go(it) })
                }
                composable(Tab.PRESETS.route) {
                    PresetsScreen(presetsVm, onUse = { p -> cameraVm.applyPreset(p); go(Tab.CAMERA.route) })
                }
                composable(Tab.LOOKS.route) {
                    LooksScreen(settings, settingsVm, onUseInCamera = { look, k -> cameraVm.setLook(look, k); go(Tab.CAMERA.route) })
                }
                composable(Tab.EDITOR.route) {
                    EditorScreen(editorVm, onPickPhoto = { go(Tab.LIBRARY.route) })
                }
                composable(Tab.LIBRARY.route) {
                    LibraryScreen(libraryVm, onOpen = { id -> editorVm.open(id); go(Tab.EDITOR.route) }, onImported = { id -> editorVm.open(id); go(Tab.EDITOR.route) })
                }
                composable("settings") {
                    val camUi by cameraVm.ui.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
                    SettingsScreen(settings, settingsVm, device = ctx.graph.device, selfTestReport = camUi.selfTest.report,
                        onRunSelfTest = { cameraVm.requestSelfTest(); go(Tab.MANUAL.route) }, onBack = { nav.popBackStack() })
                }
            }
        }
    }
}
