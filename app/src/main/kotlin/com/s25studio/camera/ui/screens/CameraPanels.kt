package com.s25studio.camera.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.s25studio.camera.camera.CameraState
import com.s25studio.camera.ui.CameraUiState
import com.s25studio.camera.ui.CameraViewModel
import com.s25studio.camera.ui.components.Pill
import com.s25studio.camera.ui.theme.LocalStudio
import com.s25studio.core.model.DriveMode
import com.s25studio.core.model.FocusStrategy
import com.s25studio.core.model.MeteringMode
import com.s25studio.core.model.ShutterFormat
import com.s25studio.core.model.WhiteBalance
import com.s25studio.engine.director.DirectorReport
import com.s25studio.engine.director.Severity
import com.s25studio.engine.exposure.ExposureEngine
import kotlin.math.roundToInt

private enum class ManualTab(val title: String) { ISO("ISO"), SHUTTER("Shutter"), EV("EV"), WB("WB"), FOCUS("Focus"), METER("Meter"), DRIVE("Drive") }

@Composable
fun ManualPanel(vm: CameraViewModel, ui: CameraUiState, cam: CameraState) {
    val t = LocalStudio.current
    var chosen by remember { mutableStateOf(ManualTab.ISO) }
    val lens = cam.activeLens
    val s = ui.settings
    // EV only does something in auto exposure, so its tab is hidden while ISO/shutter are manual
    // (instead of a tab that only says it doesn't apply).
    val tabs = ManualTab.entries.filter { it != ManualTab.EV || !s.isManualExposure }
    val tab = if (chosen in tabs) chosen else ManualTab.ISO
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(t.cornerLarge)).background(t.overlayScrim).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            tabs.forEach { m ->
                val locked = when (m) { ManualTab.ISO -> ui.locks.iso; ManualTab.SHUTTER -> ui.locks.shutter; ManualTab.EV -> ui.locks.ev; ManualTab.WB -> ui.locks.whiteBalance; ManualTab.FOCUS -> ui.locks.focus; ManualTab.METER -> ui.locks.metering; else -> false }
                Pill(m.title + if (locked) " •" else "", tab == m, { chosen = m }, Modifier.padding(end = 6.dp), sub = if (locked) "locked by you" else null)
            }
        }
        if (ui.locks.any) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Settings marked • are yours: presets, Smart Director and live calibration won't change them.",
                Modifier.weight(1f), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
            Pill("Reset to auto", false, { vm.resetToAuto() }, Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.height(2.dp))
        if (lens == null) { Text("Camera not ready", color = Color.White); return@Column }
        when (tab) {
            ManualTab.ISO -> {
                val stops = ExposureEngine.isoStopsFor(lens)
                if (stops.isEmpty()) Unsupported("Manual ISO is not exposed to apps on this lens (no MANUAL_SENSOR capability).")
                else StopSlider("ISO", stops.map { it.toString() }, stops.indexOfNearest(s.iso ?: cam.readout.iso ?: stops.first()), auto = s.iso == null,
                    onAuto = { vm.updateSettings({ it.copy(iso = false, shutter = false) }) { it.copy(iso = null, shutterNs = null) } }) { i ->
                    vm.updateSettings({ it.copy(iso = true, shutter = true) }) { it.copy(iso = stops[i], shutterNs = it.shutterNs ?: cam.readout.exposureNs ?: 10_000_000L) }
                }
            }
            ManualTab.SHUTTER -> {
                val stops = ExposureEngine.shutterStopsFor(lens)
                if (stops.isEmpty()) Unsupported("Manual shutter is not exposed to apps on this lens (no MANUAL_SENSOR capability).")
                else StopSlider("Shutter", stops.map { ShutterFormat.format(it) }, stops.indexOfNearestL(s.shutterNs ?: cam.readout.exposureNs ?: stops.first()), auto = s.shutterNs == null,
                    onAuto = { vm.updateSettings({ it.copy(iso = false, shutter = false) }) { it.copy(iso = null, shutterNs = null) } }) { i ->
                    vm.updateSettings({ it.copy(iso = true, shutter = true) }) { it.copy(shutterNs = stops[i], iso = it.iso ?: cam.readout.iso ?: 100) }
                }
                lens.maxExposureNs?.let { Text("Longest sensor exposure on this lens: ${ShutterFormat.format(it)}. Longer looks use frame stacking.", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall) }
            }
            ManualTab.EV -> {
                val evs = ExposureEngine.evStopsFor(lens)
                if (evs.size < 2) Unsupported("Exposure compensation is not supported on this lens.")
                else if (s.isManualExposure) Text("Exposure compensation applies in auto exposure. Set ISO/Shutter to Auto to use it.", color = Color.White, style = MaterialTheme.typography.bodySmall)
                else StopSlider("EV", evs.map { "%+.1f".format(it) }, evs.indexOfNearestF(s.exposureCompensationEv), auto = false, onAuto = null) { i ->
                    vm.updateSettings({ it.copy(ev = true) }) { it.copy(exposureCompensationEv = evs[i]) }
                }
            }
            ManualTab.WB -> {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Pill("Auto", s.whiteBalance == WhiteBalance.Auto, { vm.setWhiteBalanceKelvin(null) }, Modifier.padding(end = 6.dp))
                    // Keep what Auto is using now, so the colour stays the same while the scene changes.
                    if (s.whiteBalance == WhiteBalance.Auto && cam.readout.awbCct != null)
                        Pill("Lock ${cam.readout.awbCct}K", false, { vm.lockAutoWhiteBalance() }, Modifier.padding(end = 6.dp), sub = "Lock the white balance Auto is using now")
                    listOf("Tungsten" to 3200, "Fluor." to 4200, "Daylight" to 5500, "Cloudy" to 6500, "Shade" to 7500).forEach { (n, k) ->
                        Pill(n, (s.whiteBalance as? WhiteBalance.Kelvin)?.kelvin == k, { vm.setWhiteBalanceKelvin(k) }, Modifier.padding(end = 6.dp), sub = "${k}K")
                    }
                }
                val k = (s.whiteBalance as? WhiteBalance.Kelvin)?.kelvin ?: cam.readout.awbCct ?: 5500
                Text("${k}K" + if (!lens.supportsManualPostProcessing) " (nearest camera preset; precise Kelvin needs MANUAL_POST_PROCESSING)" else "", color = Color.White, style = MaterialTheme.typography.labelMedium)
                Slider(value = k.toFloat(), onValueChange = { vm.setWhiteBalanceKelvin(((it / 100).roundToInt() * 100)) }, valueRange = 2300f..10000f,
                    modifier = Modifier.semantics { contentDescription = "White balance $k Kelvin" })
            }
            ManualTab.FOCUS -> {
                // The range of the lens taking the picture now: fixed focus on the ultra-wide, about
                // 40 cm and beyond on the 3x telephoto, 10 cm on the main lens.
                val fr = vm.focusRange(cam)
                val manualOk = fr?.manual == true
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Pill("AF-C", s.focus == FocusStrategy.Continuous, { vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.Continuous) } }, Modifier.padding(end = 6.dp))
                    Pill("AF-S", s.focus == FocusStrategy.Single, { vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.Single) } }, Modifier.padding(end = 6.dp))
                    Pill("Track", s.focus == FocusStrategy.SubjectTracking, { vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.SubjectTracking) } }, Modifier.padding(end = 6.dp))
                    if (manualOk) {
                        Pill("∞", s.focus == FocusStrategy.Infinity, { vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.Infinity) } }, Modifier.padding(end = 6.dp), sub = "Infinity")
                        Pill("Hyperfocal", s.focus == FocusStrategy.Hyperfocal, { vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.Hyperfocal) } }, Modifier.padding(end = 6.dp))
                    }
                }
                if (fr != null && manualOk) {
                    val maxD = fr.maxDiopters
                    val d = ((s.focus as? FocusStrategy.Manual)?.diopters ?: cam.readout.focusDistanceDiopters ?: 0f).coerceIn(0f, maxD)
                    val dist = if (d <= 0.01f) "∞" else "%.2f m".format(1f / d)
                    Text("Manual focus: $dist · ${fr.lens.role.label} lens focuses from %.0f cm".format(100f / maxD) + if (!fr.calibrated) " (uncalibrated scale)" else "",
                        color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(value = d, onValueChange = { v -> vm.updateSettings({ it.copy(focus = true) }) { it.copy(focus = FocusStrategy.Manual(v)) } },
                        valueRange = 0f..maxD, modifier = Modifier.semantics { contentDescription = "Manual focus distance $dist" })
                } else Unsupported(fr?.reason ?: "Manual focus distance is not available on this lens.")
            }
            ManualTab.METER -> vm.availability(cam)[com.s25studio.core.model.Control.METERING]?.let { Unsupported(it) } ?: Row {
                MeteringMode.entries.forEach { m -> Pill(m.label, s.metering == m, { vm.updateSettings({ it.copy(metering = true) }) { it.copy(metering = m) } }, Modifier.padding(end = 6.dp)) }
            }
            ManualTab.DRIVE -> Column {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf(DriveMode.SINGLE to "Single", DriveMode.BURST to "Burst", DriveMode.BRACKET to "Bracket", DriveMode.INTERVAL to "Interval",
                        DriveMode.HDR_STACK to "HDR", DriveMode.NIGHT_STACK to "Night stack", DriveMode.LONG_EXPOSURE_STACK to "Long exp.").forEach { (d, n) ->
                        Pill(n, s.drive == d, { vm.setDrive(d) }, Modifier.padding(end = 6.dp))
                    }
                }
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) {
                    listOf(0, 2, 3, 5, 10).forEach { sec -> Pill(if (sec == 0) "No timer" else "${sec}s", s.timerSeconds == sec, { vm.updateSettings { it.copy(timerSeconds = sec) } }, Modifier.padding(end = 6.dp)) }
                }
                when (s.drive) {
                    DriveMode.BURST -> StopSlider("Frames", (2..30).map { it.toString() }, s.burstCount - 2, false, null) { i -> vm.updateSettings { it.copy(burstCount = i + 2) } }
                    DriveMode.BRACKET -> Row(Modifier.padding(top = 6.dp)) {
                        listOf(listOf(-1f, 0f, 1f), listOf(-2f, 0f, 2f), listOf(-2f, -1f, 0f, 1f, 2f)).forEach { b ->
                            Pill(b.joinToString("/") { "%+.0f".format(it) }, s.bracketEvs == b, { vm.updateSettings { it.copy(bracketEvs = b) } }, Modifier.padding(end = 6.dp))
                        }
                    }
                    DriveMode.INTERVAL -> StopSlider("Interval", listOf(2, 3, 5, 10, 15, 30, 60).map { "${it}s" }, listOf(2, 3, 5, 10, 15, 30, 60).indexOf(s.intervalSeconds).coerceAtLeast(0), false, null) { i ->
                        vm.updateSettings { it.copy(intervalSeconds = listOf(2, 3, 5, 10, 15, 30, 60)[i]) }
                    }
                    DriveMode.NIGHT_STACK, DriveMode.LONG_EXPOSURE_STACK -> StopSlider("Frames", (4..16).map { it.toString() }, s.stackFrames - 4, false, null) { i -> vm.updateSettings { it.copy(stackFrames = i + 4) } }
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun Unsupported(msg: String) = Text(msg, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)

@Composable
private fun StopSlider(label: String, labels: List<String>, index: Int, auto: Boolean, onAuto: (() -> Unit)?, onIndex: (Int) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$label  ${if (auto) "Auto" else labels.getOrElse(index) { "" }}", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            onAuto?.let { Pill("Auto", auto, it) }
        }
        Slider(
            value = index.coerceIn(0, (labels.size - 1).coerceAtLeast(0)).toFloat(),
            onValueChange = { onIndex(it.roundToInt().coerceIn(0, labels.size - 1)) },
            valueRange = 0f..(labels.size - 1).coerceAtLeast(1).toFloat(),
            steps = (labels.size - 2).coerceAtLeast(0),
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = if (auto) "Auto" else labels.getOrElse(index) { "" }
            },
        )
    }
}

private fun List<Int>.indexOfNearest(v: Int) = indices.minByOrNull { kotlin.math.abs(this[it] - v) } ?: 0
private fun List<Long>.indexOfNearestL(v: Long) = indices.minByOrNull { kotlin.math.abs(kotlin.math.ln(this[it].toDouble()) - kotlin.math.ln(v.coerceAtLeast(1).toDouble())) } ?: 0
private fun List<Float>.indexOfNearestF(v: Float) = indices.minByOrNull { kotlin.math.abs(this[it] - v) } ?: 0

@Composable
fun DirectorSheet(report: DirectorReport?, presetNotes: List<String>, onApply: () -> Unit) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Text("Smart Director", style = MaterialTheme.typography.titleLarge)
        if (report == null) { Text("Point the camera at a scene to start analysis.", style = MaterialTheme.typography.bodyMedium); return@Column }
        Spacer(Modifier.height(8.dp))
        Text("${report.subject.value.label} · ${report.lighting.value.label} · ${report.environment.value.label}", style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(progress = { report.overallConfidence }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Text("Confidence ${(report.overallConfidence * 100).toInt()}%" + (report.sceneEv100?.let { " · scene EV100 %.1f".format(it) } ?: ""), style = MaterialTheme.typography.bodySmall)
        (report.subject.evidence + report.lighting.evidence).take(5).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        if (report.warnings.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); Text("Warnings", style = MaterialTheme.typography.titleMedium)
            report.warnings.forEach { w ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text((if (w.severity == Severity.WARNING) "⚠ " else "• ") + w.message, color = if (w.severity == Severity.WARNING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                    w.fix?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (report.expert.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); Text("Photographer's tips", style = MaterialTheme.typography.titleMedium)
            report.expert.forEach { t ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text("• " + t.message, style = MaterialTheme.typography.bodyMedium)
                    Text("Seen: " + t.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(12.dp)); Text("Recommendations", style = MaterialTheme.typography.titleMedium)
        report.recommendations.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(110.dp))
                    Text(r.value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    Text("${(r.confidence * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                }
                Text(r.explanation, style = MaterialTheme.typography.bodySmall)
                Text(r.source, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (report.composition.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); Text("Composition", style = MaterialTheme.typography.titleMedium)
            report.composition.forEach { Text("• ${it.message}", style = MaterialTheme.typography.bodyMedium) }
        }
        if (report.skippedBecauseLocked.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Your locked settings stay as they are: ${report.skippedBecauseLocked.joinToString()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        presetNotes.takeIf { it.isNotEmpty() }?.let { notes ->
            Spacer(Modifier.height(8.dp)); Text("Current preset notes", style = MaterialTheme.typography.titleMedium)
            notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = onApply, enabled = report.proposed != null, modifier = Modifier.fillMaxWidth().height(LocalStudio.current.touchTarget)) { Text("Apply recommendations") }
        Text("Scene labels, objects and faces come from on-device ML Kit models (no network). Camera settings are derived from those results, the camera's exposure metadata and the gyroscope by S25 Studio's explainable rule engine.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
    }
}

@Composable
fun PermissionScreen(denied: Boolean, onRequest: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        // Scrollable so nothing is cut off at large font sizes on small screens.
        Column(Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("S25 Camera Studio", style = MaterialTheme.typography.titleLarge)
            Text("Camera access is needed to take photos. All scene analysis runs on this phone; nothing is uploaded and no account is required.",
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            if (denied) Text("Permission was denied. You can grant it in system Settings > Apps > S25 Camera Studio > Permissions.", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            Button(onClick = onRequest) { Text("Allow camera") }
            if (denied) androidx.compose.material3.OutlinedButton(onClick = {
                val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", ctx.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(intent) }
            }) { Text("Open settings") }
        }
    }
}
