package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.s25studio.camera.BuildConfig
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.data.ThemeMode
import com.s25studio.camera.data.UiStyle
import com.s25studio.camera.graph
import com.s25studio.camera.ui.SettingsViewModel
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
        TopAppBar(expandedHeight = scaledAppBarHeight(), title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section("Shutter")
            Toggle("Fast shutter", s.fastShutter) { v -> vm.update { it.copy(fastShutter = v) } }
            Text("On: the photo is taken the moment you press, using the frame the camera already has ready where the phone supports it. " +
                "Off: the camera re-meters and settles before each shot, which can take up to a second but gives it the most time to process. " +
                "RAW and Ultra HDR always use the slower, maximum-quality capture.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Low light and bright backgrounds")
            Toggle("Sharp low-light shots (merge short frames)", s.lowLightMerge) { v -> vm.update { it.copy(lowLightMerge = v) } }
            Text("On: in dim light, instead of one slow frame that blurs from hand shake or moving people, the camera takes 4 to 8 short frames " +
                "(1/50 s, or 1/60 s with people) and merges them, in every mode and preset except Pro Manual, RAW and Astro. The shot takes a moment longer.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Toggle("Auto HDR for bright backgrounds", s.autoHdr) { v -> vm.update { it.copy(autoHdr = v) } }
            Text("On: in Auto Scene, when a bright window or sky would wash out to white, the camera takes the normal exposure and two darker ones " +
                "and merges them, so faces stay bright and the background keeps its detail. The shot takes about a second longer.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Selfies and portraits")
            Choice("Background blur in Portrait mode", com.s25studio.engine.imaging.PortraitBlur.entries, s.portraitBlur, { it.title }) { v -> vm.update { it.copy(portraitBlur = v) } }
            Text("People stay sharp and the background blurs more the farther it is behind them. The blur is added while the photo is saved, so the live view " +
                "doesn't show it. You can change or remove it later in the editor, under Lens blur. Bursts, group and pet presets stay sharp throughout.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Choice("Skin", com.s25studio.engine.imaging.SkinFinish.entries, s.skinFinish, { it.title }) { v -> vm.update { it.copy(skinFinish = v) } }
            Text("Natural keeps skin as it is. Soft evens it out a little and tones down shine, on both cameras. Neither changes the shape of a face.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Toggle("Save selfies as previewed", s.mirrorSelfies) { v -> vm.update { it.copy(mirrorSelfies = v) } }
            Text("On: front-camera photos are saved mirrored, as you see yourself on the screen, so writing reads backwards. " +
                "Off: they are saved as other people see you. Ultra HDR and RAW files are never mirrored.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Telephoto")
            Toggle("Always use the telephoto lens at 3× and above", s.forceTelephoto && !s.telephotoIgnored, enabled = !s.telephotoIgnored) { v -> vm.update { it.copy(forceTelephoto = v) } }
            if (s.telephotoIgnored) Text("Not available on this phone: when the app asked for the telephoto directly, the phone ignored the request " +
                "(the telephoto sent no frames) and the view stayed at 1×. The camera's own lens choice is used instead.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text("Normally the camera picks the lens. Indoors, in dim light or close up, the S25 stays on the main camera and crops it, " +
                "even at 3×. With this on, the app streams directly from the telephoto. It is sharper at a distance but darker (smaller " +
                "aperture) and can't focus closer than about half a metre. Run the settings self-test to check it on your phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Processing")
            Choice("Image processing", com.s25studio.core.model.ProcessingLevel.entries, s.processing, { it.title }) { v -> vm.update { it.copy(processing = v) } }
            Text(s.processing.description + " Also on the camera screen: tap the chip next to the look to switch.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // The S25's main back camera (logical camera 0) doesn't offer apps an OIS switch, though its
            // lenses are stabilised: a switch here would do nothing, so say how it is instead.
            val mainBack = device.defaultBackCameraId?.let(device::lens) ?: device.backLenses.firstOrNull()
            if (mainBack == null || mainBack.opticalStabilization) {
                Toggle("Optical stabilisation", s.opticalStabilization) { v -> vm.update { it.copy(opticalStabilization = v) } }
                Text("Keep on for handheld shots. Turn off on a tripod, where stabilisation can add slight blur to long exposures.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Optical stabilisation: set by the phone", style = MaterialTheme.typography.bodyLarge)
                Text("This phone's back camera doesn't let apps switch stabilisation, so it stays as the phone sets it" +
                    (if (device.backLenses.any { it.opticalStabilization }) " (its stabilised lenses keep it on)." else "."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Section("Auto Scene")
            Toggle("Scene analysis and suggestions", s.smartDirector) { v -> vm.update { it.copy(smartDirector = v) } }
            Toggle("Apply suggestions automatically", s.directorAutoApply, enabled = s.smartDirector) { v -> vm.update { it.copy(directorAutoApply = v) } }
            Text("Names the scene with the app's own on-phone scene model, helped by ML Kit labels, objects and faces, light readings, camera data and the gyroscope. " +
                "Each suggestion says why. Anything you lock by hand is never changed.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Toggle("On-phone AI scene check (Gemini Nano)", s.aiSceneCheck) { v -> vm.update { it.copy(aiSceneCheck = v) } }
            Text("On: when the scene models are unsure and you hold the view steady, Android's on-phone language model looks at a small copy of the view, " +
                "at most every 20 seconds, and names the scene. Nothing leaves the phone. It only advises the scene and tips; exposure, focus and " +
                "shutter stay with the camera's real-time code. Phones without Gemini Nano, or when Android limits its use, keep the usual scene detection.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Toggle("Auto Scene finishing touches", s.autoTouches, enabled = s.smartDirector) { v -> vm.update { it.copy(autoTouches = v) } }
            Text("On: with the Natural look, Auto Scene softly blurs the background of a selfie or portrait, and makes food, skies, water and plants a little richer. " +
                "Groups, parties and people in front of a view stay sharp all over. The editor can undo each part.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Live calibration")
            Toggle("Calibrate to the live view", s.liveCalibration) { v -> vm.update { it.copy(liveCalibration = v) } }
            Text("Every mode meters the scene from the live preview twice a second. When the light changes by half a stop or more " +
                "(confirmed over a second, so a passing light is ignored), the mode's exposure, white balance, metering and focus are " +
                "re-solved within your camera's real limits. Lens, format, drive and look stay as you set them, settings you lock are never " +
                "changed, and Pro Manual is left fully manual.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Section("Viewfinder")
            Choice("Grid", GridType.entries, s.grid, ::gridTitle) { v -> vm.update { it.copy(grid = v) } }
            Toggle("Histogram", s.histogram) { v -> vm.update { it.copy(histogram = v) } }
            Toggle("Level indicator", s.level) { v -> vm.update { it.copy(level = v) } }
            Toggle("Zebra stripes (clipping)", s.zebra) { v -> vm.update { it.copy(zebra = v) } }
            if (s.zebra) LabeledSlider("Zebra threshold", s.zebraThreshold, 0.8f..1f, { "${(it * 100).toInt()}%" }) { v -> vm.update { it.copy(zebraThreshold = v) } }
            Toggle("Focus peaking", s.focusPeaking) { v -> vm.update { it.copy(focusPeaking = v) } }
            Toggle("Haptic feedback", s.haptics) { v -> vm.update { it.copy(haptics = v) } }

            Section("Capture and storage")
            LabeledSlider("JPEG quality", s.jpegQuality.toFloat(), 70f..100f, { "${it.toInt()}" }) { v -> vm.update { it.copy(jpegQuality = v.toInt()) } }
            Toggle("Save as PNG (lossless)", s.capturePng) { v -> vm.update { it.copy(capturePng = v) } }
            Text("Photos with a look are saved as lossless PNG files (about 5 times larger). Photos without a look stay exactly as the camera made them.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Toggle("Keep untouched originals for re-editing", s.keepOriginals) { v -> vm.update { it.copy(keepOriginals = v) } }
            Toggle("Remove location from saved photos", s.stripLocation) { v -> vm.update { it.copy(stripLocation = v) } }

            Section("Appearance")
            Choice("Interface style", UiStyle.entries, s.uiStyle, { it.title }) { v -> vm.update { it.copy(uiStyle = v) } }
            Text(if (s.uiStyle == UiStyle.GALAXY_NATIVE) "Rounded, airy layout with large touch targets." else "Dense, high-contrast layout with monospaced readouts for manual shooting.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Choice("Theme", ThemeMode.entries, s.theme, { it.title }) { v -> vm.update { it.copy(theme = v) } }

            Section("Privacy")
            Text("Everything runs on this phone. No account, no analytics, no network access: the app does not request the Internet permission. " +
                "Permissions: Camera (required). Photos are saved through the system media store, so no storage permission is needed on Android 10 and later. " +
                "Location is never requested. The AI coach uses Gemini Nano, which Android runs on the phone; if Android still has to download that model, " +
                "Android does it, not this app.", style = MaterialTheme.typography.bodySmall)

            Section("Device compatibility")
            Text("${device.manufacturer} ${device.model} · ${device.lenses.size} camera(s) reported", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showReport = !showReport }) { Text(if (showReport) "Hide report" else "Show report") }
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }, "Share report"))
                }) { Text("Share report") }
            }
            Text("Settings self-test: the camera steps through manual ISO, shutter, focus, white balance, exposure compensation, each lens and the flash, " +
                "and checks what the camera reports it actually used for every frame. Point it at a dim scene a metre or two away. Takes about half a minute; results are added to this report.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            OutlinedButton(onClick = onRunSelfTest) { Text(if (selfTestReport == null) "Run settings self-test" else "Run self-test again") }
            if (showReport) SelectionContainer { Text(report, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 8.dp)) }

            Section("About")
            Text("S25 Camera Studio ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall)
            Text("An independent app. Not affiliated with or endorsed by Samsung. Uses only public Android camera APIs.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var confirmReset by remember { mutableStateOf(false) }
            TextButton(onClick = { confirmReset = true }) { Text("Reset settings") }
            if (confirmReset) AlertDialog(
                onDismissRequest = { confirmReset = false },
                title = { Text("Reset all settings?") },
                text = { Text("Every setting goes back to its default. Your photos, presets and what the self-test learned about this phone (flash method, telephoto) are kept.") },
                confirmButton = { TextButton(onClick = { confirmReset = false; vm.update { AppSettings(telephotoIgnored = it.telephotoIgnored, flashMethod = it.flashMethod) } }) { Text("Reset") } },
                dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(16.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
    HorizontalDivider(Modifier.padding(vertical = 6.dp))
}

@Composable
private fun Toggle(label: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // The whole row is one switch: TalkBack reads "<label>, switch, on" and the row is a large target.
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = value, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
        Switch(value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun <T> Choice(label: String, options: List<T>, value: T, name: (T) -> String, onChange: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(o == value, { onChange(o) }, label = { Text(name(o)) },
            modifier = Modifier.semantics { contentDescription = "$label: ${name(o)}" }) }
    }
}

private fun gridTitle(g: GridType): String = when (g) {
    GridType.NONE -> "Off"
    GridType.THIRDS -> "Rule of thirds"
    GridType.GOLDEN -> "Golden ratio"
    GridType.SQUARE -> "Square"
    GridType.DIAGONAL -> "Diagonals"
    GridType.CENTER_CROSS -> "Centre cross"
}
