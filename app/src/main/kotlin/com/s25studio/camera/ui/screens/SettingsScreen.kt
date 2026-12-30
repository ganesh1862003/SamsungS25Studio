package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.components.ScreenTitle
import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.s25studio.camera.BuildConfig
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.data.ThemeMode
import com.s25studio.camera.data.UiStyle
import com.s25studio.camera.graph
import com.s25studio.camera.ui.SettingsViewModel
import com.s25studio.camera.ui.components.GroupCard
import com.s25studio.camera.ui.components.RowText
import com.s25studio.camera.ui.components.SwitchRow
import com.s25studio.core.model.CompatibilityReport
import com.s25studio.core.model.DeviceCapabilities
import com.s25studio.core.model.GridType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(s: AppSettings, vm: SettingsViewModel, device: DeviceCapabilities, selfTestReport: String?, onRunSelfTest: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var showReport by remember { mutableStateOf(false) }
    val report = remember(device, selfTestReport) {
        CompatibilityReport.render(device, ctx.graph.compatibility, ctx.graph.motion.hasGyroscope) + (selfTestReport?.let { "\n\n" + it } ?: "")
    }

    Scaffold(topBar = {
        TopAppBar(expandedHeight = scaledAppBarHeight(), title = { ScreenTitle("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp)) {
            GroupCard("Taking photos") {
                Toggle("Fast shutter", s.fastShutter, "Takes the photo the moment you press. Off: up to a second slower, with the most processing. RAW and Ultra HDR always use the slower way.") { v -> vm.update { it.copy(fastShutter = v) } }
                Toggle("Sharp low-light shots", s.lowLightMerge, "In dim light, merges 4 to 8 short frames instead of one blurry one. Not in Pro Manual, RAW or Astro.") { v -> vm.update { it.copy(lowLightMerge = v) } }
                // Known once the camera has been opened; until then the switch only stores the wish.
                val phoneModes by ctx.graph.camera.phoneModes.collectAsState(context = kotlinx.coroutines.Dispatchers.Main.immediate)
                val noPhoneNight = phoneModes.isNotEmpty() && phoneModes.values.none { com.s25studio.core.model.CameraExtension.NIGHT in it.cameraX }
                Toggle("Phone's own night processing", s.phoneNight && !noPhoneNight,
                    if (noPhoneNight) "Not available: this phone doesn't offer it to other apps, so the app merges its own frames."
                    else "In dim light, the phone takes and processes the photo, and the look adds only its colours. Takes a few seconds. Not with settings you set by hand.",
                    enabled = !noPhoneNight) { v -> vm.update { it.copy(phoneNight = v) } }
                Toggle("Auto HDR for bright backgrounds", s.autoHdr, "In Auto Scene, merges three exposures so faces stay bright and skies keep their detail.") { v -> vm.update { it.copy(autoHdr = v) } }
                Toggle("Clean and balance every photo", s.photoFinish, "Takes out grain in dim light, opens dark areas and holds back bright ones. Not with the Standard look; the light stays as it is when you set the exposure. The editor can undo it.") { v -> vm.update { it.copy(photoFinish = v) } }
                Toggle("Calibrate to the live view", s.liveCalibration, "Keeps exposure, colour and focus matched as the light changes. Never touches what you lock, or Pro Manual.") { v -> vm.update { it.copy(liveCalibration = v) } }
                Choice("Image processing", com.s25studio.core.model.ProcessingLevel.entries, s.processing, { it.title }, { it.description }) { v -> vm.update { it.copy(processing = v) } }
                Toggle("Always use the telephoto at 3× and above", s.forceTelephoto && !s.telephotoIgnored,
                    if (s.telephotoIgnored) "Not available: this phone ignored the request when it was tried, so the camera picks the lens."
                    else "Sharper at a distance, but darker, and it can't focus closer than about half a metre. Off: the camera picks the lens.",
                    enabled = !s.telephotoIgnored) { v -> vm.update { it.copy(forceTelephoto = v) } }
                // The S25's main back camera (logical camera 0) doesn't offer apps an OIS switch, though its
                // lenses are stabilised: a switch here would do nothing, so say how it is instead.
                val mainBack = device.defaultBackCameraId?.let(device::lens) ?: device.backLenses.firstOrNull()
                if (mainBack == null || mainBack.opticalStabilization)
                    Toggle("Optical stabilisation", s.opticalStabilization, "Keep on for handheld shots. Turn off on a tripod.") { v -> vm.update { it.copy(opticalStabilization = v) } }
                else RowText("Optical stabilisation", "Set by the phone: this back camera doesn't let apps switch it" +
                    (if (device.backLenses.any { it.opticalStabilization }) ". Its stabilised lenses keep it on." else "."), modifier = Modifier.padding(horizontal = 16.dp))
            }

            GroupCard("Auto Scene") {
                Toggle("Scene suggestions", s.smartDirector, "Names the scene and suggests settings. What you lock by hand is never changed.") { v -> vm.update { it.copy(smartDirector = v) } }
                Toggle("Apply suggestions automatically", s.directorAutoApply, enabled = s.smartDirector) { v -> vm.update { it.copy(directorAutoApply = v) } }
                Toggle("Finishing touches", s.autoTouches, "With the Natural look: soft background blur on portraits, slightly richer food, skies and plants, a clearer moon by day. The editor can undo each part except the moon.", enabled = s.smartDirector) { v -> vm.update { it.copy(autoTouches = v) } }
                Toggle("Second opinion from Gemini Nano", s.aiSceneCheck, "When a scene is unclear, asks Android's on-phone AI, at most every 20 seconds. Nothing leaves the phone.") { v -> vm.update { it.copy(aiSceneCheck = v) } }
            }

            GroupCard("Selfies and portraits") {
                Choice("Background blur in Portrait mode", com.s25studio.engine.imaging.PortraitBlur.entries, s.portraitBlur, { it.title }) { v -> vm.update { it.copy(portraitBlur = v) } }
                Choice("Skin", com.s25studio.engine.imaging.SkinFinish.entries, s.skinFinish, { it.title }) { v -> vm.update { it.copy(skinFinish = v) } }
                Toggle("Save selfies as previewed", s.mirrorSelfies, "Mirrored, as you see yourself, so writing reads backwards. Not for Ultra HDR or RAW.") { v -> vm.update { it.copy(mirrorSelfies = v) } }
            }

            GroupCard("Viewfinder") {
                Choice("Grid", GridType.entries, s.grid, ::gridTitle) { v -> vm.update { it.copy(grid = v) } }
                Toggle("Level", s.level, "Shows a line when the phone is nearly level.") { v -> vm.update { it.copy(level = v) } }
                Toggle("Histogram", s.histogram) { v -> vm.update { it.copy(histogram = v) } }
                Toggle("Zebra stripes", s.zebra, "Marks areas that are too bright to keep detail.") { v -> vm.update { it.copy(zebra = v) } }
                if (s.zebra) Box(Modifier.padding(horizontal = 16.dp)) { LabeledSlider("Zebra threshold", s.zebraThreshold, 0.8f..1f, { "${(it * 100).toInt()}%" }) { v -> vm.update { it.copy(zebraThreshold = v) } } }
                Toggle("Focus peaking", s.focusPeaking, "Outlines what is in focus.") { v -> vm.update { it.copy(focusPeaking = v) } }
                Toggle("Haptic feedback", s.haptics) { v -> vm.update { it.copy(haptics = v) } }
            }

            GroupCard("Saving") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { LabeledSlider("JPEG quality", s.jpegQuality.toFloat(), 70f..100f, { "${it.toInt()}" }) { v -> vm.update { it.copy(jpegQuality = v.toInt()) } } }
                Toggle("Save as PNG", s.capturePng, "Lossless, about 5 times larger. Only for photos with a look.") { v -> vm.update { it.copy(capturePng = v) } }
                Toggle("Keep originals", s.keepOriginals, "So edits can always start from the untouched photo.") { v -> vm.update { it.copy(keepOriginals = v) } }
                Toggle("Remove location from photos", s.stripLocation) { v -> vm.update { it.copy(stripLocation = v) } }
            }

            GroupCard("Appearance") {
                Choice("Theme", ThemeMode.entries, s.theme, { it.title }) { v -> vm.update { it.copy(theme = v) } }
                Choice("Style", UiStyle.entries, s.uiStyle, { it.title }, { if (it == UiStyle.GALAXY_NATIVE) "Blue accent, roomier controls" else "Amber accent, denser controls" }) { v -> vm.update { it.copy(uiStyle = v) } }
            }

            GroupCard("This phone") {
                Action("Settings self-test", "Checks ISO, shutter, focus, colour, every lens and the flash. Takes about half a minute; point it at a dim scene a metre or two away.", onRunSelfTest)
                Action(if (showReport) "Hide compatibility report" else "Compatibility report", "${device.manufacturer} ${device.model} · ${device.lenses.size} cameras") { showReport = !showReport }
                if (showReport) SelectionContainer { Text(report, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                Action("Share report", if (selfTestReport != null) "Includes the last self-test" else null) {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }, "Share report"))
                }
            }

            GroupCard("About") {
                RowText("Private by design", "Everything runs on this phone: no account, no analytics, no internet permission. Location is never requested. " +
                    "If Android needs to download Gemini Nano, Android does it, not this app.", modifier = Modifier.padding(horizontal = 16.dp))
                RowText("S25 Camera Studio ${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE}. An independent app, not affiliated with or endorsed by Samsung.", modifier = Modifier.padding(horizontal = 16.dp))
                var confirmReset by remember { mutableStateOf(false) }
                Action("Reset settings", null) { confirmReset = true }
                if (confirmReset) AlertDialog(
                    onDismissRequest = { confirmReset = false },
                    title = { Text("Reset all settings?") },
                    text = { Text("Every setting goes back to its default. Your photos, presets and what the self-test learned about this phone (flash method, telephoto) are kept.") },
                    confirmButton = { TextButton(onClick = { confirmReset = false; vm.update { AppSettings(telephotoIgnored = it.telephotoIgnored, flashMethod = it.flashMethod) } }) { Text("Reset") } },
                    dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
                )
            }
        }
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, summary: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    SwitchRow(label, value, Modifier.padding(horizontal = 16.dp), summary, enabled, onChange)

/** A row that does something when tapped. */
@Composable
private fun Action(label: String, summary: String?, onClick: () -> Unit) =
    RowText(label, summary, modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp).wrapContentHeight())

/** Shows the current value; tapping opens the choices, like Android's own settings. */
@Composable
private fun <T> Choice(label: String, options: List<T>, value: T, name: (T) -> String, detail: ((T) -> String)? = null, onChange: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Action(label, name(value)) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { o ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = o == value, role = Role.RadioButton) { open = false; onChange(o) },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = o == value, onClick = null)
                        RowText(name(o), detail?.invoke(o), modifier = Modifier.weight(1f).padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

private fun gridTitle(g: GridType): String = when (g) {
    GridType.NONE -> "Off"
    GridType.THIRDS -> "Rule of thirds"
    GridType.GOLDEN -> "Golden ratio"
    GridType.SQUARE -> "Square"
    GridType.DIAGONAL -> "Diagonals"
    GridType.CENTER_CROSS -> "Centre cross"
}
