package com.s25studio.camera.ui.screens

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.layout.heightIn
import com.s25studio.camera.ui.components.SheetTitle
import com.s25studio.camera.ui.components.announced
import com.s25studio.camera.ui.components.readingTime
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.processing.CaptureProgress
import com.s25studio.camera.ui.CameraViewModel
import com.s25studio.camera.ui.components.CameraLayout
import com.s25studio.camera.ui.components.CameraMenu
import com.s25studio.camera.ui.components.CameraTopRow
import com.s25studio.camera.ui.components.DirectorCard
import com.s25studio.camera.ui.components.FocusRing
import com.s25studio.camera.ui.components.ModeStrip
import com.s25studio.camera.ui.components.ShutterRow
import com.s25studio.camera.ui.components.StudioChip
import com.s25studio.camera.ui.components.GridOverlay
import com.s25studio.camera.ui.components.ZoomTray
import com.s25studio.camera.ui.components.Histogram
import com.s25studio.camera.ui.components.LevelIndicator
import com.s25studio.camera.ui.components.Pill
import com.s25studio.camera.ui.components.ReadoutRow
import com.s25studio.camera.ui.components.ShutterButton
import com.s25studio.camera.ui.components.portraitLockedIconRotation
import com.s25studio.camera.ui.theme.LocalStudio
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.ImageFormat
import com.s25studio.core.model.LookId
import com.s25studio.core.model.ProcessingLevel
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
    val ui by vm.ui.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val cam by vm.cameraState.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val motion by vm.motion.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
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
    // The lens in use is news only when it changes, so it shows briefly (and always next to the manual controls).
    var shownLens by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.lensStatus) { shownLens = ui.lensStatus; delay(2500); shownLens = null }
    // Live calibration note (shown briefly after the mode re-tunes itself)
    var shownCalibration by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ui.calibration) { shownCalibration = ui.calibration; if (ui.calibration != null) { delay(4000); shownCalibration = null } }
    var focusPoint by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    DisposableEffect(owner) {
        vm.bind(owner, previewView.surfaceProvider)
        // Taps go through the preview's own factory: it knows the sensor's rotation, the front camera's mirroring and the bars around the picture.
        vm.setViewPoint { x, y, size -> if (previewView.width > 0 && previewView.height > 0) previewView.meteringPointFactory.createPoint(x * previewView.width, y * previewView.height, size) else null }
        onDispose { vm.setViewPoint(null); vm.unbind() }
    }
    // Viewfinder stays portrait (no sideways preview); icons turn with the phone and photos are saved upright.
    val iconAngle = portraitLockedIconRotation { vm.setDeviceRotation(it) }
    LaunchedEffect(focusPoint) { if (focusPoint != null) { delay(2500); focusPoint = null } }
    val messageTime = readingTime(3500)
    LaunchedEffect(ui.message) { if (ui.message != null) { delay(messageTime); vm.consumeMessage() } }
    LaunchedEffect(ui.selfTest.pending, cam.bound) { if (ui.selfTest.pending && cam.bound && !ui.selfTest.running && ui.selfTest.results.isEmpty()) { delay(1000); vm.runSelfTest() } }

    if (proLayout) LaunchedEffect(Unit) { if (ui.mode != CameraMode.PRO_MANUAL && ui.availability[CameraMode.PRO_MANUAL]?.available == true) vm.setMode(CameraMode.PRO_MANUAL) }

    CameraLayout(
        viewfinder = {
            Box(Modifier.fillMaxSize()
                .pointerInputCompat(
                    onTap = { x, y -> focusPoint = x to y; vm.tapFocus(x, y); if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                    onZoom = { z -> vm.setZoom((camNow.zoomRatio * z).coerceIn(camNow.minZoom, camNow.maxZoom)) },
                )
                .semantics {
                    contentDescription = "Camera viewfinder. Tap to focus, pinch to zoom."
                    // With TalkBack or a switch a tap has no position, so it focuses on the middle. Zoom has its own buttons.
                    onClick("Focus on the middle") { focusPoint = 0.5f to 0.5f; vm.tapFocus(0.5f, 0.5f); true }
                }) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                ui.overlay?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                GridOverlay(settings.grid)
                if (settings.level) LevelIndicator(motion.rollDegrees)
                focusPoint?.let { FocusRing(it.first, it.second, cam.afLocked) }
            }
        },
        top = { overlaps ->
            // Very narrow screens: icon buttons at the 48 dp minimum, so the style button keeps its room.
            val iconTarget = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) 48.dp else 52.dp
            val s = ui.settings
            CameraTopRow(
                style = styleLabel(s.look, s.lookIntensity, s.format),
                styleDescription = "Photo style: ${s.look.title} look at ${(s.lookIntensity * 100).toInt()}%, ${ui.processing.title} processing, ${s.format.label}. Tap to change",
                onStyle = { showLooks = true },
                start = {
                    if (screens.isNotEmpty()) CameraMenu(screens, onOpenScreen, onOpenSettings, Modifier.size(iconTarget), iconAngle)
                    else IconButton(onClick = onOpenSettings, modifier = Modifier.size(iconTarget)) { Icon(Icons.Outlined.Settings, "Settings", tint = Color.White, modifier = Modifier.rotate(iconAngle)) }
                    // Balances the two buttons on the right, so the style button is in the middle of the screen.
                    if (iconTarget > 48.dp) Spacer(Modifier.width(iconTarget))
                },
                end = {
                    // No flash on the front camera, and none with manual exposure or multi-frame drives: the
                    // button says why instead of switching on a flash that would never fire.
                    val flashWhyNot = vm.availability(cam)[com.s25studio.core.model.Control.FLASH]
                    IconButton(onClick = { if (flashWhyNot != null) vm.showMessage(flashWhyNot) else vm.updateSettings { it.copy(flash = !it.flash) } }, modifier = Modifier.size(iconTarget)) {
                        val on = s.flash && flashWhyNot == null
                        Icon(if (on) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff, if (flashWhyNot != null) "Flash unavailable" else if (on) "Flash on" else "Flash off",
                            tint = if (flashWhyNot != null) Color.White.copy(alpha = 0.4f) else if (on) t.accent else Color.White, modifier = Modifier.rotate(iconAngle))
                    }
                    IconButton(onClick = { showManual = !showManual }, modifier = Modifier.size(iconTarget).semantics { stateDescription = if (showManual) "Open" else "Closed" }) {
                        Icon(Icons.Outlined.Tune, "Manual controls", tint = if (showManual) t.accent else Color.White, modifier = Modifier.rotate(iconAngle))
                    }
                },
            )
            val r = cam.readout
            val wb = when (val w = s.whiteBalance) {
                is WhiteBalance.Kelvin -> "WB" to "${w.kelvin}K"
                is WhiteBalance.Auto -> "AWB" to (r.awbCct?.let { "~${it}K" } ?: "auto")
                is WhiteBalance.Preset -> "WB" to w.mode.name.lowercase().replace('_', ' ')
            }
            // Everyday shooting shows the three values of the exposure; the rest joins them with the manual controls.
            val values = if (!showManual) listOfNotNull(r.iso?.let { "ISO" to it.toString() }, r.exposureNs?.let { "" to ShutterFormat.format(it) }, "" to wb.second.removePrefix("~"))
            else listOfNotNull(
                r.iso?.let { "ISO" to it.toString() }, r.exposureNs?.let { "S" to ShutterFormat.format(it) }, wb,
                // Fixed ISO and shutter: chosen by you (Pro Manual or locks), or by the preset, for example
                // a faster shutter while the phone is moving. Saying which avoids "MANUAL" in HDR or Auto.
                if (cam.manualActive) (if (ui.mode == CameraMode.PRO_MANUAL || ui.locks.iso || ui.locks.shutter) "MANUAL" to "" else "EXP" to "preset") else null,
                ui.meteredEv?.let { "EV" to "%.1f".format(it) },
            )
            ReadoutRow(values, Modifier.align(Alignment.CenterHorizontally), scrim = overlaps)
            // On the picture: the histogram if you want it, and notes that come and go.
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (settings.histogram) Histogram(ui.stats)
                shownCalibration?.let { CameraNote(it) }
                // Settings the camera did not apply (verified against CaptureResult)
                if (ui.settingWarnings.isNotEmpty()) {
                    Column(Modifier.clip(RoundedCornerShape(t.cornerSmall))
                        .background(Color(0xCC5A1010)).padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { contentDescription = "Camera did not apply: ${ui.settingWarnings.joinToString()}"; liveRegion = LiveRegionMode.Polite }) {
                        ui.settingWarnings.take(3).forEach { Text("\u26A0 $it", color = Color.White, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
        },
        bottom = { overlaps ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.message?.let { CameraNote(it) }
            ui.progress?.let { p ->
                val txt = when (p) {
                    is CaptureProgress.Countdown -> "${p.secondsLeft}"
                    is CaptureProgress.Frames -> if (p.total > 0) "${p.label} ${p.done + 1}/${p.total}" else p.label
                    is CaptureProgress.Processing -> p.label
                }
                // On a scrim like every other label on the picture: accent text alone vanished over bright scenes.
                Column(Modifier.clip(RoundedCornerShape(t.cornerSmall)).background(t.overlayScrim).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(txt, Modifier.announced(), color = Color.White, style = if (p is CaptureProgress.Countdown) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge)
                    // Long exposures and stacks: the viewfinder stays live, and this bar shows how far along the shot is.
                    if (p is CaptureProgress.Frames && p.total > 1) androidx.compose.material3.LinearProgressIndicator(
                        progress = { ((p.done + 1).toFloat() / p.total).coerceIn(0f, 1f) },
                        modifier = Modifier.width(160.dp).padding(top = 6.dp)
                            .semantics { stateDescription = "${p.label}, frame ${p.done + 1} of ${p.total}" },
                        color = t.accent, trackColor = Color.White.copy(alpha = 0.25f), gapSize = 0.dp, drawStopIndicator = {})
                }
            }
            // The Smart Director card sits just above the lens buttons, out of the middle of the frame.
            // Hidden while the manual panel is open, so the two don't stack over the viewfinder.
            if (settings.smartDirector && !showManual) ui.report?.let { rep ->
                // While Auto already merges short frames for low light, "use Night mode" / "shake will blur" don't apply.
                val merging = ui.mode != CameraMode.NIGHT && cam.readout.iso != null && vm.autoMergesLowLight()
                // Faces in decent light: the shot will use 1/125 s, so a shake warning for the slow live-view shutter is moot.
                val freezing = !merging && cam.readout.iso != null && vm.autoFreezesPeople()
                // A bright background that Auto will merge exposures for: say so instead of warning.
                val hdring = !merging && cam.readout.iso != null && vm.autoHdrs()
                // HDR mode takes darker frames itself: "washed out, -0.7 EV" (S25, 28 Dec) would only darken the whole photo.
                val hdrMode = cam.readout.iso != null && vm.hdrMode()
                // The moon and a sunset get their own exposure, so the tips that ask for it by hand are moot.
                val mooning = cam.readout.iso != null && vm.autoMoon()
                val sunsetting = !mooning && cam.readout.iso != null && vm.autoSunset()
                fun usable(a: com.s25studio.engine.director.QuickFix?, m: CameraMode? = null): Boolean =
                    a == null || a.usable(cam.zoomRatio, ui.mode, ui.lensOptions.map { it.zoomRatio }, m) { ui.availability[it]?.available == true }
                // A mode made for this view comes before "-0.7 EV", which would be asked again there anyway. Blur and darkness still come first.
                val otherMode = !mooning && rep.expert.any { it.priority >= com.s25studio.engine.director.ModeFit.PRIORITY && usable(it.action, it.mode) }
                val warn = rep.warnings.firstOrNull { it.severity == Severity.WARNING && !(otherMode && it.action == com.s25studio.engine.director.QuickFix.EV_DOWN) && !(mooning && (it.shake || it.action == com.s25studio.engine.director.QuickFix.NIGHT_MODE || it.action == com.s25studio.engine.director.QuickFix.ZOOM_1X)) && !(merging && it.action == com.s25studio.engine.director.QuickFix.NIGHT_MODE) && !(freezing && it.shake) && !(hdring && it.action == com.s25studio.engine.director.QuickFix.HDR_MODE) && !(hdrMode && (it.action == com.s25studio.engine.director.QuickFix.EV_DOWN || it.action == com.s25studio.engine.director.QuickFix.HDR_MODE)) }
                // With nothing wrong, the card shows the photographer's best tip for this frame instead.
                // A tip whose one-tap fix can't run here (that mode is unavailable, already at 3x) is skipped,
                // unless it is advice without a button.
                // The moon in view comes before advice about the lamps around it (S25, 27 Dec: a glare tip hid that it was seen).
                val tip = if (warn == null) rep.expert.firstOrNull { (!mooning || it.action == com.s25studio.engine.director.QuickFix.ZOOM_3X) && !(hdring && it.action == com.s25studio.engine.director.QuickFix.HDR_MODE) && !((sunsetting || hdrMode) && it.action == com.s25studio.engine.director.QuickFix.EV_DOWN) && (it.action == null || usable(it.action, it.mode)) } else null
                val tipAction = tip?.action?.takeIf { usable(it, tip.mode) }
                // When unsure, the title says so, instead of naming a subject it isn't sure of.
                val unsure = rep.preset == null && rep.overallConfidence < com.s25studio.engine.director.SmartDirector.MIN_SUGGEST_CONFIDENCE
                val seen = if (unsure) "Scene unclear" else rep.subject.value.label
                // A warning, a tip, or what Auto will do with this shot. Nothing to say: no second line.
                val message = warn?.message ?: tip?.message ?: if (mooning) "This may be the moon: it gets its own exposure"
                    else if (sunsetting) "Sunset: Auto will merge several exposures to keep the colours of the sky and the sun"
                    else if (merging) "Low light: several short frames will be merged for a sharp photo"
                    else if (hdring && vm.autoSunInSky()) "Bright sun or moon: Auto will merge several exposures to keep it and the sky around it"
                    else if (hdring) "Bright background: Auto will merge 3 exposures to keep it, and the face bright"
                    else if (freezing) (if (rep.subject.value == com.s25studio.core.model.SubjectType.SCREEN) "Screen: one frame at about 1/50 s so the picture stays sharp" else "Faces: a faster shutter will be used to keep them sharp")
                    else if (vm.autoPortrait()) "Portrait: the background will be softly blurred as the photo is saved"
                    else if (vm.autoDayMoon()) "Moon by day: it will get a little more contrast"
                    else if (hdrMode && rep.preset == null) "HDR: several exposures will be merged to keep the bright and the dark parts"
                    else null
                val suggestion = rep.preset?.name?.takeIf { message == null && !settings.directorAutoApply }
                val title = if (suggestion != null) "$seen · try $suggestion" else "$seen · ${rep.lighting.value.label}"
                // One-tap fix for the warning (Night mode, back to 1x), when it applies here.
                val fix = warn?.action?.takeIf { usable(it) } ?: tipAction
                DirectorCard(
                    icon = if (warn != null) Icons.Outlined.WarningAmber else if (tip != null) Icons.Outlined.Lightbulb else Icons.Outlined.AutoAwesome,
                    iconTint = if (warn != null) t.warning else Color.White,
                    title = title, message = message,
                    description = "Smart Director: ${rep.subject.value.label}, ${rep.lighting.value.label}. ${message ?: suggestion?.let { "Suggests $it" } ?: ""}",
                    onClick = { showDirector = true },
                    action = if (fix == null) null else ({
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
                        }, sub = warn?.fix ?: tip?.why ?: fix.label, action = true)
                    }))
            }
            if (showManual) ManualPanel(vm, ui, cam)
            // Which camera is really taking the picture, and whether the viewfinder is brightened for the dark.
            val lensNote = if (showManual) ui.lensStatus else shownLens
            if (lensNote != null || ui.previewBoostStops > 0f) Row(
                Modifier.clip(RoundedCornerShape(50)).background(t.overlayScrim).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                lensNote?.let { Text(it, color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.semantics { contentDescription = "Lens in use: $it" }) }
                if (ui.previewBoostStops > 0f) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Outlined.DarkMode, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text("Bright view", color = Color.White, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.semantics { contentDescription = "Viewfinder brightened for the dark; the photo is not affected" })
                }
            }
            // Lens selector. Between two lens steps (after a pinch) the step you came past shows the real zoom.
            if (ui.lensOptions.isNotEmpty()) {
                val z = cam.zoomRatio
                val exact = ui.lensOptions.indexOfFirst { kotlin.math.abs(z - it.zoomRatio) < 0.08f }
                val active = if (exact >= 0) exact else ui.lensOptions.indexOfLast { it.zoomRatio <= z }
                ZoomTray(ui.lensOptions.mapIndexed { i, o -> (if (i == active && exact < 0) "%.1fx".format(z) else o.label) to o.detail }, active, { i ->
                    vm.setZoom(ui.lensOptions[i].zoomRatio); if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                })
            }
            }
            ModeStrip(ui.mode, ui.availability, overlaps, { m -> vm.setMode(m, owner, previewView.surfaceProvider) })
            ShutterRow(Modifier.background(if (overlaps) Color(0xA6000000) else Color.Transparent)) {
                Box(Modifier.size(SIDE_BUTTON).clip(CircleShape).background(SIDE_FILL).clickable(role = Role.Button) { onOpenLibrary(ui.lastPhotoId) }
                    .semantics { contentDescription = "Open last photo" }) {
                    ui.lastThumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().rotate(iconAngle), contentScale = ContentScale.Crop) }
                    if (ui.savingCount > 0) androidx.compose.material3.CircularProgressIndicator(
                        Modifier.fillMaxSize().semantics { stateDescription = "Saving ${ui.savingCount} photo" + if (ui.savingCount > 1) "s" else "" },
                        color = Color.White, strokeWidth = 2.dp)
                }
                ShutterButton(ui.busy, ui.panoramaRunning, {
                    if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    vm.shutter()
                })
                IconButton(onClick = { vm.flipCamera(owner, previewView.surfaceProvider) }, modifier = Modifier.size(SIDE_BUTTON).clip(CircleShape).background(SIDE_FILL)) {
                    Icon(Icons.Outlined.Cameraswitch, "Switch camera", tint = Color.White, modifier = Modifier.size(24.dp).rotate(iconAngle))
                }
            }
        },
    )

    if (showLooks) {
        ModalBottomSheet(onDismissRequest = { showLooks = false }) {
            LookPickerSheet(ui.settings.look, ui.settings.lookIntensity, ui.processing, { vm.setProcessing(it) }, ui.settings.format,
                formatsFor(cam.supportsRawJpeg, cam.supportsUltraHdr), { f -> vm.updateSettings({ l -> l.copy(format = true) }) { it.copy(format = f) } }) { look, intensity -> vm.setLook(look, intensity) }
        }
    }
    if (showDirector) {
        ModalBottomSheet(onDismissRequest = { showDirector = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
            DirectorSheet(ui.report, ui.presetNotes, onApply = { vm.applyDirector(); showDirector = false })
        }
    }
    SelfTestDialog(vm, ui.selfTest)
}

/** The two buttons beside the shutter. */
private val SIDE_BUTTON = 52.dp
private val SIDE_FILL = Color.White.copy(alpha = 0.14f)

/** A short message on the picture. */
@Composable
private fun CameraNote(text: String) = Text(text, Modifier.clip(RoundedCornerShape(LocalStudio.current.cornerSmall))
    .background(LocalStudio.current.overlayScrim).padding(horizontal = 12.dp, vertical = 6.dp).announced(), color = Color.White, style = MaterialTheme.typography.bodySmall)

/** What the style button reads: the look, and the format only when it isn't an ordinary JPEG. */
internal fun styleLabel(look: LookId, intensity: Float, format: ImageFormat): String = listOfNotNull(
    if (look == LookId.NONE) "No look" else if (look.film) look.title else look.title.substringBefore(' ') + (if (intensity < 0.995f) " ${(intensity * 100).toInt()}%" else ""),
    when (format) { ImageFormat.JPEG, ImageFormat.JPEG_MAX -> null; ImageFormat.ULTRA_HDR -> "Ultra HDR"; ImageFormat.RAW_PLUS_JPEG -> "RAW+J"; ImageFormat.RAW_DNG -> "RAW" },
).joinToString(" · ")

/** Everything about how the photo will look, in one sheet: look and strength (live on the viewfinder), processing and file format. */
@Composable
fun LookPickerSheet(
    current: LookId, intensity: Float,
    processing: ProcessingLevel? = null, onProcessing: (ProcessingLevel) -> Unit = {},
    format: ImageFormat? = null, formats: List<ImageFormat> = emptyList(), onFormat: (ImageFormat) -> Unit = {},
    onPick: (LookId, Float) -> Unit,
) {
    var strength by remember(intensity) { mutableStateOf(intensity) }
    @Composable fun <T> row(title: String, options: List<T>, selected: T?, name: (T) -> String, pick: (T) -> Unit) {
        Text(title, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> StudioChip(o == selected, { pick(o) }, label = { Text(name(o)) }) }
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SheetTitle("Photo style", Modifier.padding(horizontal = 20.dp))
        row("Look", listOf(LookId.NONE) + LookId.signature, current, { if (it == LookId.NONE) "None" else it.title }) { onPick(it, strength) }
        row("Film", LookId.filmLooks, current, { it.title }) { onPick(it, strength) }
        if (current != LookId.NONE) Box(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp)) {
            LabeledSlider("Strength", strength, 0f..1f, { "${(it * 100).toInt()}%" }, onFinished = { onPick(current, strength) }) { strength = it }
        }
        if (processing != null) {
            row("Processing", ProcessingLevel.entries, processing, { it.title }, onProcessing)
            Text(processing.description, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (format != null) row("Format", formats, format, { it.label }, onFormat)
    }
}

private fun formatsFor(raw: Boolean, uhdr: Boolean): List<ImageFormat> = buildList {
    add(ImageFormat.JPEG); add(ImageFormat.JPEG_MAX)
    if (uhdr) add(ImageFormat.ULTRA_HDR)
    if (raw) add(ImageFormat.RAW_PLUS_JPEG)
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
            else androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 380.dp)) {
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
