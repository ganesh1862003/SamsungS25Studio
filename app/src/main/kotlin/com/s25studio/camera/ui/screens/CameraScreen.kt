package com.s25studio.camera.ui.screens

import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.processing.CaptureProgress
import com.s25studio.camera.ui.CameraViewModel
import com.s25studio.camera.ui.components.FocusRing
import com.s25studio.camera.ui.components.GridOverlay
import com.s25studio.camera.ui.components.ZoomTray
import com.s25studio.camera.ui.components.LabeledChip
import com.s25studio.camera.ui.components.Histogram
import com.s25studio.camera.ui.components.LevelIndicator
import com.s25studio.camera.ui.components.Pill
import com.s25studio.camera.ui.components.ReadoutRow
import com.s25studio.camera.ui.components.ShutterButton
import com.s25studio.camera.ui.components.portraitLockedIconRotation
import com.s25studio.camera.ui.theme.LocalStudio
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.ShutterFormat
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.director.Severity
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    vm: CameraViewModel,
    settings: AppSettings,
    proLayout: Boolean,
    onOpenLibrary: (Long?) -> Unit,
    onOpenSettings: () -> Unit,
    /** Other screens (label, icon, route), shown in the top-bar menu because the camera has no tab bar. */
    screens: List<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, String>> = emptyList(),
    onOpenScreen: (String) -> Unit = {},
) {
    val ui by vm.ui.collectAsState()
    val cam by vm.cameraState.collectAsState()
    val motion by vm.motion.collectAsState()
    val camNow by rememberUpdatedState(cam)
    val t = LocalStudio.current
    val haptic = LocalHapticFeedback.current
    val owner = LocalLifecycleOwner.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val previewView = remember { PreviewView(ctx).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FIT_CENTER
    } }
    var showDirector by remember { mutableStateOf(false) }
    var showLooks by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(proLayout) }
    var focusPoint by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    DisposableEffect(owner) {
        vm.bind(owner, previewView.surfaceProvider)
        onDispose { vm.unbind() }
    }
    // Viewfinder stays portrait (no sideways preview); icons turn with the phone and photos are saved upright.
    val iconAngle = portraitLockedIconRotation { vm.setDeviceRotation(it) }
    LaunchedEffect(focusPoint) { if (focusPoint != null) { delay(2500); focusPoint = null } }
    LaunchedEffect(ui.message) { if (ui.message != null) { delay(3500); vm.consumeMessage() } }
    LaunchedEffect(ui.selfTest.pending, cam.bound) { if (ui.selfTest.pending && cam.bound && !ui.selfTest.running && ui.selfTest.results.isEmpty()) { delay(1000); vm.runSelfTest() } }

    if (proLayout) LaunchedEffect(Unit) { if (ui.mode != CameraMode.PRO_MANUAL && ui.availability[CameraMode.PRO_MANUAL]?.available == true) vm.setMode(CameraMode.PRO_MANUAL) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // ---- Viewfinder ----
        Box(Modifier.fillMaxSize()
            .pointerInputCompat(
                onTap = { x, y -> focusPoint = x to y; vm.tapFocus(x, y); if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                onZoom = { z -> vm.setZoom((camNow.zoomRatio * z).coerceIn(camNow.minZoom, camNow.maxZoom)) },
            )
            .semantics { contentDescription = "Camera viewfinder. Tap to focus, pinch to zoom." }) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            ui.overlay?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            // Grid only over the picture (4:3, fitted), not over the black bars above and below it.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GridOverlay(settings.grid, Modifier.fillMaxWidth().aspectRatio(3f / 4f))
            }
            if (settings.level) LevelIndicator(motion.rollDegrees)
            focusPoint?.let { FocusRing(it.first, it.second, cam.afLocked) }
        }

        // Live calibration note (shown briefly after the mode re-tunes itself)
        var shownCalibration by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(ui.calibration) { shownCalibration = ui.calibration; if (ui.calibration != null) { delay(4000); shownCalibration = null } }

        // ---- Top bar ----
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
            // Very narrow screens: icon buttons at the 48 dp minimum, so each chip also keeps a 48 dp touch target.
            val iconTarget = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) 48.dp else t.touchTarget
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (screens.isNotEmpty()) Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(iconTarget)) {
                        Icon(Icons.Filled.Apps, "Menu: library, editor, presets, looks and settings", tint = Color.White, modifier = Modifier.rotate(iconAngle))
                    }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        screens.forEach { (label, icon, route) ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) },
                                onClick = { menu = false; onOpenScreen(route) })
                        }
                        androidx.compose.material3.HorizontalDivider()
                        // Settings lives in this menu so the top row has room for the three chips' full labels.
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Filled.Settings, null) },
                            onClick = { menu = false; onOpenSettings() })
                    }
                }
                if (screens.isEmpty()) IconButton(onClick = onOpenSettings, modifier = Modifier.size(iconTarget)) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White, modifier = Modifier.rotate(iconAngle)) }
                // No flash on the front camera, and none with manual exposure or multi-frame drives: the
                // button says why instead of switching on a flash that would never fire.
                val flashWhyNot = vm.availability(cam)[com.s25studio.core.model.Control.FLASH]
                IconButton(onClick = { if (flashWhyNot != null) vm.showMessage(flashWhyNot) else vm.updateSettings { it.copy(flash = !it.flash) } }, modifier = Modifier.size(iconTarget)) {
                    val on = ui.settings.flash && flashWhyNot == null
                    Icon(if (on) Icons.Filled.FlashOn else Icons.Filled.FlashOff, if (flashWhyNot != null) "Flash unavailable" else if (on) "Flash on" else "Flash off",
                        tint = if (flashWhyNot != null) Color.White.copy(alpha = 0.4f) else Color.White, modifier = Modifier.rotate(iconAngle))
                }
                // The three chips share the space equally, so all three are always fully on screen
                // (a scrolling row hid "Format" behind the Tune button on the S25).
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // Processing level: the one new chip. Stock matches the stock camera; Natural is the clean, unsharpened file.
                    // Each chip says what it is (caption) and its current value, at the same size and spacing.
                    LabeledChip("Process", ui.processing.title, { vm.cycleProcessing() },
                        "Processing: ${ui.processing.title}. ${ui.processing.description} Tap to change", Modifier.weight(1f))
                    LabeledChip("Look", lookChip(ui.settings.look) + ((ui.settings.lookIntensity * 100).toInt().takeIf { it < 100 }?.let { " $it%" } ?: ""), { showLooks = true },
                        "Look: ${ui.settings.look.title} at ${(ui.settings.lookIntensity * 100).toInt()}% strength; tap to choose", Modifier.weight(1f))
                    LabeledChip("Format", shortFormat(ui.settings.format), { vm.updateSettings({ l -> l.copy(format = true) }) { it.copy(format = nextFormat(it.format, cam.supportsRawJpeg, cam.supportsUltraHdr)) } },
                        "Image format: ${ui.settings.format.label}; tap to change", Modifier.weight(1f))
                } }
                IconButton(onClick = { showManual = !showManual }, modifier = Modifier.size(iconTarget)) { Icon(Icons.Filled.Tune, "Manual controls", tint = if (showManual) t.accent else Color.White, modifier = Modifier.rotate(iconAngle)) }
            }
            Row(verticalAlignment = Alignment.Top) {
                if (settings.histogram) Histogram(ui.stats)
                val r = cam.readout
                val wb = when (val w = ui.settings.whiteBalance) {
                    is WhiteBalance.Kelvin -> "WB" to "${w.kelvin}K"
                    is WhiteBalance.Auto -> "AWB" to (r.awbCct?.let { "~${it}K" } ?: "auto")
                    is WhiteBalance.Preset -> "WB" to w.mode.name.lowercase().replace('_', ' ')
                }
                Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.TopEnd) {
                    ReadoutRow(listOfNotNull(
                        r.iso?.let { "ISO" to it.toString() }, r.exposureNs?.let { "S" to ShutterFormat.format(it) },
                        wb, "Z" to "%.1fx".format(cam.zoomRatio),
                        // Fixed ISO and shutter: chosen by you (Pro Manual or locks), or by the preset, for example
                        // a faster shutter while the phone is moving. Saying which avoids "MANUAL" in HDR or Auto.
                        if (cam.manualActive) (if (ui.mode == CameraMode.PRO_MANUAL || ui.locks.iso || ui.locks.shutter) "MANUAL" to "" else "EXP" to "preset") else null,
                        ui.meteredEv?.let { "EV" to "%.1f".format(it) },
                    ))
                }
            }
            // Calibration note and setting warnings stack under the top bar.
            Spacer(Modifier.height(8.dp))
            shownCalibration?.let { note ->
                Text(note, Modifier.padding(top = 6.dp).clip(RoundedCornerShape(t.cornerSmall))
                    .background(t.overlayScrim).padding(horizontal = 10.dp, vertical = 6.dp),
                    color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
            // Settings the camera did not apply (verified against CaptureResult)
            if (ui.settingWarnings.isNotEmpty()) {
                Column(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(t.cornerSmall))
                    .background(Color(0xCC5A1010)).padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Camera did not apply: ${ui.settingWarnings.joinToString()}" }) {
                    ui.settingWarnings.take(3).forEach { Text("\u26A0 $it", color = Color.White, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }

        // ---- Bottom controls ----
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x66000000)).padding(bottom = 8.dp)) {
            ui.message?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterHorizontally).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(t.overlayScrim).padding(horizontal = 10.dp, vertical = 6.dp)) }
            ui.progress?.let { p ->
                val txt = when (p) {
                    is CaptureProgress.Countdown -> "${p.secondsLeft}"
                    is CaptureProgress.Frames -> if (p.total > 0) "${p.label} ${p.done + 1}/${p.total}" else p.label
                    is CaptureProgress.Processing -> p.label
                }
                Text(txt, color = t.accent, style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                // Long exposures and stacks: the viewfinder stays live, and this bar shows how far along the shot is.
                if (p is CaptureProgress.Frames && p.total > 1) androidx.compose.material3.LinearProgressIndicator(
                    progress = { ((p.done + 1).toFloat() / p.total).coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.CenterHorizontally).width(200.dp).padding(vertical = 4.dp)
                        .semantics { stateDescription = "${p.label}, frame ${p.done + 1} of ${p.total}" },
                    color = t.accent)
            }
            // Smart Director chip sits just above the lens buttons, out of the middle of the frame.
            if (settings.smartDirector && !showManual && ui.report != null) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
            // Hidden while the manual panel is open, so the two don't stack over the viewfinder.
            if (settings.smartDirector && !showManual) ui.report?.let { rep ->
                // While Auto already merges short frames for low light, "use Night mode" / "shake will blur" don't apply.
                val merging = ui.mode != CameraMode.NIGHT && cam.readout.iso != null && vm.autoMergesLowLight()
                // Faces in decent light: the shot will use 1/125 s, so a shake warning for the slow live-view shutter is moot.
                val freezing = !merging && cam.readout.iso != null && vm.autoFreezesPeople()
                // A bright background that Auto will merge exposures for: say so instead of warning.
                val hdring = !merging && cam.readout.iso != null && vm.autoHdrs()
                // The moon and a sunset get their own exposure, so the tips that ask for it by hand are moot.
                val mooning = cam.readout.iso != null && vm.autoMoon()
                val sunsetting = !mooning && cam.readout.iso != null && vm.autoSunset()
                val warn = rep.warnings.firstOrNull { it.severity == Severity.WARNING && !(mooning && (it.shake || it.action == com.s25studio.engine.director.QuickFix.NIGHT_MODE || it.action == com.s25studio.engine.director.QuickFix.ZOOM_1X)) && !(merging && it.action == com.s25studio.engine.director.QuickFix.NIGHT_MODE) && !(freezing && it.shake) && !(hdring && it.action == com.s25studio.engine.director.QuickFix.HDR_MODE) }
                // With nothing wrong, the card shows the photographer's best tip for this frame instead.
                fun usable(a: com.s25studio.engine.director.QuickFix?, m: CameraMode? = null): Boolean = when (a) {
                    null -> true
                    com.s25studio.engine.director.QuickFix.NIGHT_MODE -> ui.mode != CameraMode.NIGHT && ui.availability[CameraMode.NIGHT]?.available == true
                    com.s25studio.engine.director.QuickFix.ZOOM_1X -> cam.zoomRatio > 1.2f || cam.zoomRatio < 0.9f
                    com.s25studio.engine.director.QuickFix.ZOOM_2X -> kotlin.math.abs(cam.zoomRatio - 2f) > 0.2f && ui.lensOptions.any { kotlin.math.abs(it.zoomRatio - 2f) < 0.1f }
                    com.s25studio.engine.director.QuickFix.ZOOM_3X -> cam.zoomRatio < 2.5f && ui.lensOptions.any { kotlin.math.abs(it.zoomRatio - 3f) < 0.1f }
                    com.s25studio.engine.director.QuickFix.HDR_MODE -> ui.mode != CameraMode.HDR && ui.availability[CameraMode.HDR]?.available == true
                    com.s25studio.engine.director.QuickFix.MATCH_LIGHT, com.s25studio.engine.director.QuickFix.EXPOSE_MOON,
                    com.s25studio.engine.director.QuickFix.EV_UP, com.s25studio.engine.director.QuickFix.EV_DOWN -> true
                    com.s25studio.engine.director.QuickFix.SWITCH_MODE -> m != null && m != ui.mode && ui.availability[m]?.available == true
                    com.s25studio.engine.director.QuickFix.SPORTS_MODE -> ui.mode != CameraMode.SPORTS && ui.availability[CameraMode.SPORTS]?.available == true
                }
                // A tip whose one-tap fix can't run here (that mode is unavailable, already at 3x) is skipped,
                // unless it is advice without a button.
                val tip = if (warn == null) rep.expert.firstOrNull { !(hdring && it.action == com.s25studio.engine.director.QuickFix.HDR_MODE) && !(mooning && it.action == com.s25studio.engine.director.QuickFix.EXPOSE_MOON) && !(sunsetting && it.action == com.s25studio.engine.director.QuickFix.EV_DOWN) && (it.action == null || usable(it.action, it.mode)) } else null
                val tipAction = tip?.action?.takeIf { usable(it, tip.mode) }
                // One card size and place in every state (suggestion, warning, unsure): full width, fixed height,
                // text on the left, the optional fix button on the right.
                Row(Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(min = 64.dp).clip(RoundedCornerShape(t.cornerLarge))
                    .background(t.overlayScrim).clickable(onClickLabel = "Open recommendations", role = Role.Button) { showDirector = true }.padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Smart Director: ${rep.subject.value.label}, ${rep.lighting.value.label}. ${warn?.message ?: tip?.message ?: ""}" },
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (warn != null) Icons.Filled.Warning else if (tip != null) Icons.Filled.Lightbulb else Icons.Filled.AutoAwesome, null, tint = if (warn != null) t.warning else t.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        // When unsure, the title says so too, instead of naming a subject the line below disowns.
                        val unsure = rep.preset == null && rep.overallConfidence < com.s25studio.engine.director.SmartDirector.MIN_SUGGEST_CONFIDENCE
                        Text("${if (unsure) "Scene unclear" else rep.subject.value.label} · ${rep.lighting.value.label}", color = Color.White, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(warn?.message ?: tip?.message ?: (if (mooning) "Bright spot in a dark sky: if it is the moon, it gets its own exposure" else if (sunsetting) "Sunset: Auto will merge 3 exposures to keep the sky's colours" else if (merging) "Low light: several short frames will be merged for a sharp photo" else if (hdring && vm.autoSunInSky()) "Sun in the sky: Auto will merge 3 exposures to keep the clouds and the ground" else if (hdring) "Bright background: Auto will merge 3 exposures to keep it, and the face bright" else if (freezing) (if (rep.subject.value == com.s25studio.core.model.SubjectType.SCREEN) "Screen: one frame at about 1/50 s so the picture stays sharp" else "Faces: a faster shutter will be used to keep them sharp") else if (vm.autoPortrait()) "Portrait: the background will be softly blurred as the photo is saved" else null) ?: (rep.preset?.name?.let { "Suggests $it · ${(rep.overallConfidence * 100).toInt()}%" }
                        ?: if (rep.overallConfidence < com.s25studio.engine.director.SmartDirector.MIN_SUGGEST_CONFIDENCE) "Not sure what this is · no suggestion" else "Analysing…"),
                            color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    // One-tap fix for the warning (Night mode, back to 1x), when it applies here.
                    val fix = warn?.action?.takeIf { usable(it) } ?: tipAction
                    if (fix != null) {
                        Spacer(Modifier.width(8.dp))
                        Pill(if (fix == com.s25studio.engine.director.QuickFix.SWITCH_MODE) tip?.mode?.title ?: fix.label else fix.label, true, {
                            when (fix) {
                                com.s25studio.engine.director.QuickFix.NIGHT_MODE -> vm.setMode(CameraMode.NIGHT, owner, previewView.surfaceProvider)
                                com.s25studio.engine.director.QuickFix.ZOOM_1X -> vm.setZoom(1f)
                                com.s25studio.engine.director.QuickFix.MATCH_LIGHT -> vm.matchLight()
                                com.s25studio.engine.director.QuickFix.EXPOSE_MOON -> vm.exposeMoon()
                                com.s25studio.engine.director.QuickFix.ZOOM_2X -> vm.setZoom(2f)
                                com.s25studio.engine.director.QuickFix.ZOOM_3X -> vm.setZoom(3f)
                                com.s25studio.engine.director.QuickFix.HDR_MODE -> vm.setMode(CameraMode.HDR, owner, previewView.surfaceProvider)
                                com.s25studio.engine.director.QuickFix.EV_UP -> vm.nudgeEv(0.7f)
                                com.s25studio.engine.director.QuickFix.EV_DOWN -> vm.nudgeEv(-0.7f)
                                com.s25studio.engine.director.QuickFix.SWITCH_MODE -> tip?.mode?.let { vm.setMode(it, owner, previewView.surfaceProvider) }
                                com.s25studio.engine.director.QuickFix.SPORTS_MODE -> vm.setMode(CameraMode.SPORTS, owner, previewView.surfaceProvider)
                            }
                            if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }, sub = warn?.fix ?: tip?.why ?: fix.label)
                    }
                }
            }
            }
            if (showManual) ManualPanel(vm, ui, cam)
            // Lens selector
            if (ui.lensOptions.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                ZoomTray(ui.lensOptions.map { it.label to it.detail }, ui.lensOptions.indexOfFirst { kotlin.math.abs(cam.zoomRatio - it.zoomRatio) < 0.08f }, { i ->
                    vm.setZoom(ui.lensOptions[i].zoomRatio); if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                })
            }
            // Which camera is really taking the picture, and whether the viewfinder is brightened for the dark.
            if (ui.lensStatus != null || ui.previewBoostStops > 0f) Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) { Row(
                Modifier.clip(RoundedCornerShape(50)).background(t.overlayScrim).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ui.lensStatus?.let { Text(it, color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.semantics { contentDescription = "Lens in use: $it" }) }
                if (ui.previewBoostStops > 0f) {
                    Spacer(Modifier.width(10.dp))
                    Icon(Icons.Filled.DarkMode, null, tint = t.accent, modifier = Modifier.size(16.dp))
                    Text(" Bright view", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.semantics { contentDescription = "Viewfinder brightened for the dark; the photo is not affected" })
                }
            } }
            // Mode carousel: tabs with 48dp targets, a clear selected state, and unsupported modes disabled.
            Row(Modifier.fillMaxWidth().background(Color(0xA6000000)).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp)
                .selectableGroup()) {
                CameraMode.entries.forEach { m ->
                    val av = ui.availability[m]
                    val enabled = av?.available != false
                    val selected = m == ui.mode
                    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                        .selectable(selected = selected, enabled = enabled, role = Role.Tab) { vm.setMode(m, owner, previewView.surfaceProvider) }
                        .padding(horizontal = 10.dp)
                        .semantics { if (!enabled) contentDescription = "${m.title}, not supported on this device: ${av?.note}" },
                        contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(m.title, color = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.Bold else null)
                            // Always laid out (transparent when not selected) so every label sits on the same line.
                            Box(Modifier.padding(top = 2.dp).size(width = 18.dp, height = 3.dp).clip(RoundedCornerShape(2.dp)).background(if (selected) t.accent else Color.Transparent))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(Color.DarkGray).clickable { onOpenLibrary(ui.lastPhotoId) }
                    .semantics { contentDescription = "Open last photo" }) {
                    ui.lastThumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().rotate(iconAngle), contentScale = ContentScale.Crop) }
                    if (ui.savingCount > 0) androidx.compose.material3.CircularProgressIndicator(
                        Modifier.fillMaxSize().semantics { stateDescription = "Saving ${ui.savingCount} photo" + if (ui.savingCount > 1) "s" else "" },
                        color = Color.White, strokeWidth = 3.dp)
                }
                ShutterButton(ui.busy, ui.panoramaRunning, {
                    if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.shutter()
                })
                IconButton(onClick = { vm.flipCamera(owner, previewView.surfaceProvider) }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.Cameraswitch, "Switch camera", tint = Color.White, modifier = Modifier.size(30.dp).rotate(iconAngle))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (showLooks) {
        ModalBottomSheet(onDismissRequest = { showLooks = false }) {
            LookPickerSheet(ui.settings.look, ui.settings.lookIntensity) { look, intensity -> vm.setLook(look, intensity) }
        }
    }
    if (showDirector) {
        ModalBottomSheet(onDismissRequest = { showDirector = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
            DirectorSheet(ui.report, ui.presetNotes, onApply = { vm.applyDirector(); showDirector = false })
        }
    }
    SelfTestDialog(vm, ui.selfTest)
}

private fun lookChip(l: com.s25studio.core.model.LookId) = if (l.film) l.code else l.title.substringBefore(' ')

/** Camera look picker: signature looks, film looks and the strength, all live on the viewfinder. */
@Composable
fun LookPickerSheet(current: com.s25studio.core.model.LookId, intensity: Float, onPick: (com.s25studio.core.model.LookId, Float) -> Unit) {
    var strength by remember(intensity) { mutableStateOf(intensity) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Look", style = MaterialTheme.typography.titleLarge)
        Text("Shown live in the viewfinder. You can change or remove it later in the editor.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Signature", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf(com.s25studio.core.model.LookId.NONE) + com.s25studio.core.model.LookId.signature).forEach { l ->
                androidx.compose.material3.FilterChip(l == current, { onPick(l, strength) },
                    label = { Text(if (l == com.s25studio.core.model.LookId.NONE) "None" else l.title) })
            }
        }
        Text("Film", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.s25studio.core.model.LookId.filmLooks.forEach { l ->
                androidx.compose.material3.FilterChip(l == current, { onPick(l, strength) }, label = { Text(l.title) })
            }
        }
        if (current != com.s25studio.core.model.LookId.NONE) LabeledSlider("Strength", strength, 0f..1f, { "${(it * 100).toInt()}%" },
            onFinished = { onPick(current, strength) }) { strength = it }
        Spacer(Modifier.height(16.dp))
    }
}

private fun nextFormat(f: com.s25studio.core.model.ImageFormat, raw: Boolean, uhdr: Boolean): com.s25studio.core.model.ImageFormat {
    val opts = buildList {
        add(com.s25studio.core.model.ImageFormat.JPEG); add(com.s25studio.core.model.ImageFormat.JPEG_MAX)
        if (uhdr) add(com.s25studio.core.model.ImageFormat.ULTRA_HDR)
        if (raw) add(com.s25studio.core.model.ImageFormat.RAW_PLUS_JPEG)
    }
    val i = opts.indexOf(f)
    return opts[(i + 1).mod(opts.size)]
}

/** Tap and pinch handling for the viewfinder. */
private fun Modifier.pointerInputCompat(onTap: (Float, Float) -> Unit, onZoom: (Float) -> Unit): Modifier =
    this.pointerInput("tap") { detectTapGestures { o -> onTap(o.x / size.width, o.y / size.height) } }
        .pointerInput("zoom") { detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) onZoom(zoom) } }

/** Progress and results of the settings self-test, shown over the camera. */
@Composable
fun SelfTestDialog(vm: CameraViewModel, state: com.s25studio.camera.ui.SelfTestState) {
    if (!state.running && state.results.isEmpty()) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!state.running) vm.dismissSelfTest() },
        title = { Text(if (state.running) "Testing camera settings\u2026" else "Settings self-test") },
        text = {
            if (state.running) Text("${state.step ?: ""}\nKeep the phone still and pointed at a normal scene.")
            else androidx.compose.foundation.lazy.LazyColumn(Modifier.height(380.dp)) {
                item { Text(state.report?.lineSequence()?.firstOrNull() ?: "", style = MaterialTheme.typography.titleMedium) }
                items(state.results.size) { i ->
                    val c = state.results[i]
                    val color = when (c.status) {
                        com.s25studio.core.model.SettingsVerifier.Status.OK -> MaterialTheme.colorScheme.primary
                        com.s25studio.core.model.SettingsVerifier.Status.MISMATCH -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Column(Modifier.padding(vertical = 4.dp)) {
                        val status = when (c.status) {
                            com.s25studio.core.model.SettingsVerifier.Status.OK -> "\u2713 Pass"
                            com.s25studio.core.model.SettingsVerifier.Status.MISMATCH -> "\u2717 Fail"
                            com.s25studio.core.model.SettingsVerifier.Status.NOT_REPORTED -> "? Not reported"
                            else -> "\u2013 Not applicable"
                        }
                        Text("$status \u00b7 ${c.setting}", color = color, style = MaterialTheme.typography.labelLarge)
                        Text("asked ${c.requested} \u00b7 camera used ${c.actual}" + (c.note?.let { " \u00b7 $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { if (!state.running) androidx.compose.material3.TextButton(onClick = vm::dismissSelfTest) { Text("Done") } },
        dismissButton = {
            if (!state.running && state.report != null) androidx.compose.material3.TextButton(onClick = {
                ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, state.report) }, "Share self-test"))
            }) { Text("Share") }
        },
    )
}

/** Short label for the format pill so it never truncates in the top bar. */
private fun shortFormat(f: com.s25studio.core.model.ImageFormat): String = when (f) {
    com.s25studio.core.model.ImageFormat.JPEG -> "JPEG"
    com.s25studio.core.model.ImageFormat.JPEG_MAX -> "MAX"
    com.s25studio.core.model.ImageFormat.ULTRA_HDR -> "UHDR"
    com.s25studio.core.model.ImageFormat.RAW_PLUS_JPEG -> "RAW+J"
    com.s25studio.core.model.ImageFormat.RAW_DNG -> "RAW"
}
