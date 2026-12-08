package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.core.model.LookId
import com.s25studio.engine.color.GlobalGrade
import com.s25studio.engine.color.GradeWheel
import com.s25studio.engine.color.HueBand
import com.s25studio.engine.imaging.EditRecipe
import com.s25studio.engine.imaging.ExportFormat
import com.s25studio.engine.imaging.ExportOptions
import com.s25studio.engine.imaging.HealSpot
import com.s25studio.engine.imaging.MaskAdjustment
import com.s25studio.engine.imaging.MaskShape
import com.s25studio.engine.imaging.SocialTarget
import java.util.UUID

private enum class EditTab(val title: String) { LOOK("Look"), LIGHT("Light"), COLOUR("Colour"), HSL("HSL"), GRADING("Grading"),
    DETAIL("Detail"), EFFECTS("Effects"), GEOMETRY("Crop & rotate"), MASKS("Masks"), HEAL("Heal") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel, onPickPhoto: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val snack = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(EditTab.LOOK) }
    var exportSheet by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    if (ui.photo == null) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No photo open", style = MaterialTheme.typography.titleLarge)
            Text("Pick a photo from the library, or take one with the camera. Edits never change the original.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = onPickPhoto) { Text("Open library") }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(expandedHeight = scaledAppBarHeight(), title = { Text(if (ui.dirty) "Editor • unsaved" else "Editor") }, actions = {
                IconButton(onClick = vm::undo, enabled = ui.undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                IconButton(onClick = vm::redo, enabled = ui.redo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                IconButton(onClick = { vm.save() }, enabled = ui.dirty) { Icon(Icons.Filled.Save, "Save edits") }
                IconButton(onClick = { exportSheet = true }) { Icon(Icons.Filled.IosShare, "Export") }
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            // ---- Preview: hold to see the original; tap to place heal spots on the Heal tab.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
                val bmp = if (ui.showOriginal) ui.original else ui.preview ?: ui.original
                val iw = bmp?.width ?: 1; val ih = bmp?.height ?: 1
                val boxW = constraints.maxWidth.toFloat(); val boxH = constraints.maxHeight.toFloat()
                val scale = minOf(boxW / iw, boxH / ih)
                val offX = (boxW - iw * scale) / 2f; val offY = (boxH - ih * scale) / 2f
                bmp?.let { Image(it.asImageBitmap(), "Photo preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                Box(Modifier.fillMaxSize().pointerInput(tab, iw, ih) {
                    detectTapGestures(
                        onPress = { tryAwaitRelease(); vm.setShowOriginal(false) },
                        onLongPress = { vm.setShowOriginal(true) },
                        onTap = { o ->
                            if (tab == EditTab.HEAL) {
                                val nx = ((o.x - offX) / (iw * scale)); val ny = ((o.y - offY) / (ih * scale))
                                if (nx in 0f..1f && ny in 0f..1f) vm.edit { r -> r.copy(heals = r.heals + HealSpot(nx, ny, 0.025f)) }
                            }
                        },
                    )
                })
                if (ui.rendering || ui.exporting || ui.segmenting) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp))
                Text(if (ui.showOriginal) "ORIGINAL" else "Hold to compare", Modifier.align(Alignment.BottomStart).padding(8.dp),
                    color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
            }
            ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                // Unselected tabs in a muted colour so the current tab is not shown by the underline alone.
                EditTab.entries.forEach { t -> Tab(t == tab, { tab = t }, text = { Text(t.title) },
                    selectedContentColor = MaterialTheme.colorScheme.primary, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                EditPanel(tab, ui.recipe, vm, ui.subjectMaskReady, ui.segmenting)
            }
        }
    }

    if (exportSheet) {
        ModalBottomSheet(onDismissRequest = { exportSheet = false }) {
            ExportSheet(hasRaw = ui.photo?.rawUri != null, busy = ui.exporting) { opts, share ->
                vm.export(opts) { uri -> if (share) shareImage(ctx, uri, opts.format.mime) }
                exportSheet = false
            }
        }
    }
}

private fun shareImage(ctx: android.content.Context, uri: Uri, mime: String) {
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Share photo"))
}

@Composable
private fun EditPanel(tab: EditTab, r: EditRecipe, vm: EditorViewModel, subjectReady: Boolean, segmenting: Boolean) {
    // Slider helper: live preview while dragging, one undo step per drag.
    @Composable
    fun s(label: String, v: Float, range: ClosedFloatingPointRange<Float> = -1f..1f, fmt: (Float) -> String = { "%+d".format((it * 100).toInt()) }, set: (EditRecipe, Float) -> EditRecipe) =
        LabeledSlider(label, v, range, fmt, onFinished = vm::commitGesture) { x -> vm.edit(commit = false) { set(it, x) } }
    fun g(r: EditRecipe, f: (GlobalGrade) -> GlobalGrade) = r.copy(grade = f(r.grade))

    when (tab) {
        EditTab.LOOK -> {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LookId.entries.forEach { l -> FilterChip(r.look == l, { vm.edit { it.copy(look = l) } }, label = { Text(if (l == LookId.NONE) "None" else l.code) }) }
            }
            if (r.look != LookId.NONE) s("${r.look.title} intensity", r.lookIntensity, 0f..1.5f, { "${(it * 100).toInt()}%" }) { x, v -> x.copy(lookIntensity = v) }
            TextButton(onClick = vm::reset) { Text("Reset all edits") }
        }
        EditTab.LIGHT -> {
            s("Exposure", r.grade.exposureEv, -3f..3f, { "%+.2f EV".format(it) }) { x, v -> g(x) { it.copy(exposureEv = v) } }
            s("Contrast", r.grade.contrast) { x, v -> g(x) { it.copy(contrast = v) } }
            s("Highlights", r.grade.highlights) { x, v -> g(x) { it.copy(highlights = v) } }
            s("Shadows", r.grade.shadows) { x, v -> g(x) { it.copy(shadows = v) } }
            s("Whites", r.grade.whites) { x, v -> g(x) { it.copy(whites = v) } }
            s("Blacks", r.grade.blacks) { x, v -> g(x) { it.copy(blacks = v) } }
            s("Highlight roll-off", r.grade.highlightRolloff, 0f..1f) { x, v -> g(x) { it.copy(highlightRolloff = v) } }
            s("Black lift (fade)", r.grade.blackLift, 0f..0.3f) { x, v -> g(x) { it.copy(blackLift = v) } }
        }
        EditTab.COLOUR -> {
            s("Temperature", r.grade.temperature) { x, v -> g(x) { it.copy(temperature = v) } }
            s("Tint", r.grade.tint) { x, v -> g(x) { it.copy(tint = v) } }
            s("Vibrance", r.grade.vibrance) { x, v -> g(x) { it.copy(vibrance = v) } }
            s("Saturation", r.grade.saturation) { x, v -> g(x) { it.copy(saturation = v) } }
            s("Skin protection", r.grade.skinProtection, 0f..1f, { "${(it * 100).toInt()}%" }) { x, v -> g(x) { it.copy(skinProtection = v) } }
            s("Highlight desaturation", r.grade.highlightDesaturation, 0f..1f, { "${(it * 100).toInt()}%" }) { x, v -> g(x) { it.copy(highlightDesaturation = v) } }
        }
        EditTab.HSL -> HueBand.entries.forEach { b ->
            val h = r.grade.hslFor(b)
            Text(b.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            s("Hue", h.hueShiftDeg, -30f..30f, { "%+.0f°".format(it) }) { x, v -> g(x) { gr -> gr.copy(hsl = gr.hsl + (b to gr.hslFor(b).copy(hueShiftDeg = v))) } }
            s("Saturation", h.saturation) { x, v -> g(x) { gr -> gr.copy(hsl = gr.hsl + (b to gr.hslFor(b).copy(saturation = v))) } }
            s("Luminance", h.luminance) { x, v -> g(x) { gr -> gr.copy(hsl = gr.hsl + (b to gr.hslFor(b).copy(luminance = v))) } }
        }
        EditTab.GRADING -> {
            @Composable fun wheel(name: String, w: GradeWheel, set: (GlobalGrade, GradeWheel) -> GlobalGrade) {
                Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                s("Hue", w.hueDeg, 0f..360f, { "%.0f°".format(it) }) { x, v -> g(x) { set(it, w.copy(hueDeg = v)) } }
                s("Strength", w.strength, 0f..1f, { "${(it * 100).toInt()}%" }) { x, v -> g(x) { set(it, w.copy(strength = v)) } }
                s("Luminance", w.luminance) { x, v -> g(x) { set(it, w.copy(luminance = v)) } }
            }
            wheel("Shadows", r.grade.shadowsWheel) { gr, w -> gr.copy(shadowsWheel = w) }
            wheel("Midtones", r.grade.midtonesWheel) { gr, w -> gr.copy(midtonesWheel = w) }
            wheel("Highlights", r.grade.highlightsWheel) { gr, w -> gr.copy(highlightsWheel = w) }
            s("Balance", r.grade.gradeBalance) { x, v -> g(x) { it.copy(gradeBalance = v) } }
        }
        EditTab.DETAIL -> {
            s("Sharpening", r.detail.sharpening, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(detail = x.detail.copy(sharpening = v)) }
            s("Sharpen radius", r.detail.sharpenRadius, 0.5f..3f, { "%.1f px".format(it) }) { x, v -> x.copy(detail = x.detail.copy(sharpenRadius = v)) }
            s("Edge masking", r.detail.sharpenMasking, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(detail = x.detail.copy(sharpenMasking = v)) }
            s("Noise reduction", r.detail.noiseReduction, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(detail = x.detail.copy(noiseReduction = v)) }
            s("Colour noise reduction", r.detail.colorNoiseReduction, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(detail = x.detail.copy(colorNoiseReduction = v)) }
            s("Texture", r.detail.texture) { x, v -> x.copy(detail = x.detail.copy(texture = v)) }
            s("Clarity", r.detail.clarity) { x, v -> x.copy(detail = x.detail.copy(clarity = v)) }
            Text("Preview is rendered at reduced size; detail is applied at full resolution on export.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        EditTab.EFFECTS -> {
            s("Dehaze", r.effects.dehaze) { x, v -> x.copy(effects = x.effects.copy(dehaze = v)) }
            s("Vignette", r.effects.vignette) { x, v -> x.copy(effects = x.effects.copy(vignette = v)) }
            s("Vignette midpoint", r.effects.vignetteMidpoint, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(effects = x.effects.copy(vignetteMidpoint = v)) }
            s("Grain", r.effects.grain, 0f..1f, { "${(it * 100).toInt()}" }) { x, v -> x.copy(effects = x.effects.copy(grain = v)) }
            s("Grain size", r.effects.grainSize, 0.5f..3f, { "%.1f".format(it) }) { x, v -> x.copy(effects = x.effects.copy(grainSize = v)) }
        }
        EditTab.GEOMETRY -> {
            val geo = r.geometry
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.edit { it.copy(geometry = geo.copy(quarterTurns = (geo.quarterTurns + 1) % 4)) } }) { Text("Rotate 90°") }
                OutlinedButton(onClick = { vm.edit { it.copy(geometry = geo.copy(flipHorizontal = !geo.flipHorizontal)) } }) { Text("Flip") }
                OutlinedButton(onClick = vm::autoStraighten) { Text("Auto level") }
            }
            s("Straighten", geo.straightenDeg, -45f..45f, { "%+.1f°".format(it) }) { x, v -> x.copy(geometry = x.geometry.copy(straightenDeg = v)) }
            s("Vertical perspective", geo.perspectiveVertical) { x, v -> x.copy(geometry = x.geometry.copy(perspectiveVertical = v)) }
            s("Horizontal perspective", geo.perspectiveHorizontal) { x, v -> x.copy(geometry = x.geometry.copy(perspectiveHorizontal = v)) }
            Text("Crop", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf<Pair<String, Pair<Float, Float>?>>("Free" to null, "1:1" to (1f to 1f), "4:5" to (4f to 5f), "3:2" to (3f to 2f), "16:9" to (16f to 9f), "9:16" to (9f to 16f)).forEach { (label, ar) ->
                    FilterChip(false, { vm.edit { it.copy(geometry = it.geometry.copy(crop = centreCrop(ar, vm.aspect()))) } }, label = { Text(label) })
                }
            }
        }
        EditTab.MASKS -> MasksPanel(r, vm, subjectReady, segmenting)
        EditTab.HEAL -> {
            Text("Tap the photo to remove a spot. Texture is copied from a nearby area automatically.", style = MaterialTheme.typography.bodySmall)
            Text("${r.heals.size} spot(s)", style = MaterialTheme.typography.labelMedium)
            if (r.heals.isNotEmpty()) {
                s("Last spot size", r.heals.last().radius, 0.005f..0.08f, { "${(it * 1000).toInt()}" }) { x, v -> x.copy(heals = x.heals.dropLast(1) + x.heals.last().copy(radius = v)) }
                Row { TextButton(onClick = { vm.edit { it.copy(heals = it.heals.dropLast(1)) } }) { Text("Remove last") }
                    TextButton(onClick = { vm.edit { it.copy(heals = emptyList()) } }) { Text("Clear all") } }
            }
        }
    }
}

private fun centreCrop(ar: Pair<Float, Float>?, imageAspect: Float): com.s25studio.engine.imaging.NormRect {
    if (ar == null) return com.s25studio.engine.imaging.NormRect()
    val target = ar.first / ar.second
    return if (imageAspect > target) { val w = target / imageAspect; com.s25studio.engine.imaging.NormRect((1 - w) / 2, 0f, (1 + w) / 2, 1f) }
    else { val h = imageAspect / target; com.s25studio.engine.imaging.NormRect(0f, (1 - h) / 2, 1f, (1 + h) / 2) }
}

@Composable
private fun MasksPanel(r: EditRecipe, vm: EditorViewModel, subjectReady: Boolean, segmenting: Boolean) {
    fun add(name: String, shape: MaskShape) = vm.edit { it.copy(masks = it.masks + MaskAdjustment(UUID.randomUUID().toString().take(8), name, shape)) }
    Text("Add a mask", style = MaterialTheme.typography.labelLarge)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { vm.segmentSubject(); add("Subject", MaskShape.Subject) }) { Text("Person") }
        OutlinedButton(onClick = { vm.segmentSubject(); add("Background", MaskShape.Background) }) { Text("Background") }
        OutlinedButton(onClick = { add("Sky", MaskShape.Sky) }) { Text("Sky") }
        OutlinedButton(onClick = { add("Radial", MaskShape.Radial(0.5f, 0.5f, 0.3f, 0.3f)) }) { Text("Radial") }
        OutlinedButton(onClick = { add("Graduated", MaskShape.Linear(0.5f, 0f, 0.5f, 0.5f)) }) { Text("Linear") }
        OutlinedButton(onClick = { add("Highlights", MaskShape.LuminanceRange(0.7f, 1f)) }) { Text("Luminance") }
        OutlinedButton(onClick = { add("Colour", MaskShape.ColorRange(258f)) }) { Text("Colour") }
    }
    if (segmenting) Text("Finding people on device…", style = MaterialTheme.typography.bodySmall)
    Text("Person and background masks use on-device ML and detect people only. Sky is a colour-and-position heuristic.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    r.masks.forEachIndexed { i, m ->
        fun upd(f: (MaskAdjustment) -> MaskAdjustment): (EditRecipe) -> EditRecipe = { x -> x.copy(masks = x.masks.toMutableList().also { l -> l[i] = f(l[i]) }) }
        @Composable fun ms(label: String, v: Float, range: ClosedFloatingPointRange<Float> = -1f..1f, set: (MaskAdjustment, Float) -> MaskAdjustment) =
            LabeledSlider(label, v, range, { "%+d".format((it * 100).toInt()) }, onFinished = vm::commitGesture) { nv -> vm.edit(commit = false, upd { set(it, nv) }) }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("Invert", style = MaterialTheme.typography.labelSmall); Switch(m.invert, { vm.edit(true, upd { it.copy(invert = !it.invert) }) })
                Switch(m.enabled, { vm.edit(true, upd { it.copy(enabled = !it.enabled) }) })
                TextButton(onClick = { vm.edit { x -> x.copy(masks = x.masks.filterIndexed { j, _ -> j != i }) } }) { Text("Delete") }
            }
            if ((m.shape is MaskShape.Subject || m.shape is MaskShape.Background) && !subjectReady && !segmenting)
                Text("No person detected; this mask has no effect.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            when (val sh = m.shape) {
                is MaskShape.Radial -> {
                    ms("Centre X", sh.cx, 0f..1f) { a, v -> a.copy(shape = sh.copy(cx = v)) }
                    ms("Centre Y", sh.cy, 0f..1f) { a, v -> a.copy(shape = sh.copy(cy = v)) }
                    ms("Size", sh.rx, 0.05f..0.8f) { a, v -> a.copy(shape = sh.copy(rx = v, ry = v)) }
                    ms("Feather", sh.feather, 0f..1f) { a, v -> a.copy(shape = sh.copy(feather = v)) }
                }
                is MaskShape.Linear -> {
                    ms("Start", sh.y0, 0f..1f) { a, v -> a.copy(shape = sh.copy(y0 = v)) }
                    ms("End", sh.y1, 0f..1f) { a, v -> a.copy(shape = sh.copy(y1 = v)) }
                }
                is MaskShape.LuminanceRange -> {
                    ms("Low", sh.low, 0f..1f) { a, v -> a.copy(shape = sh.copy(low = v)) }
                    ms("High", sh.high, 0f..1f) { a, v -> a.copy(shape = sh.copy(high = v)) }
                }
                is MaskShape.ColorRange -> {
                    ms("Hue", sh.hueDeg / 360f, 0f..1f) { a, v -> a.copy(shape = sh.copy(hueDeg = v * 360f)) }
                    ms("Tolerance", sh.toleranceDeg / 90f, 0.05f..1f) { a, v -> a.copy(shape = sh.copy(toleranceDeg = v * 90f)) }
                }
                else -> Unit
            }
            ms("Amount", m.amount, 0f..1f) { a, v -> a.copy(amount = v) }
            ms("Exposure", m.grade.exposureEv / 2f) { a, v -> a.copy(grade = a.grade.copy(exposureEv = v * 2f)) }
            ms("Contrast", m.grade.contrast) { a, v -> a.copy(grade = a.grade.copy(contrast = v)) }
            ms("Shadows", m.grade.shadows) { a, v -> a.copy(grade = a.grade.copy(shadows = v)) }
            ms("Temperature", m.grade.temperature) { a, v -> a.copy(grade = a.grade.copy(temperature = v)) }
            ms("Saturation", m.grade.saturation) { a, v -> a.copy(grade = a.grade.copy(saturation = v)) }
            ms("Clarity", m.clarity) { a, v -> a.copy(clarity = v) }
        }
    }
}

@Composable
private fun ExportSheet(hasRaw: Boolean, busy: Boolean, onExport: (ExportOptions, Boolean) -> Unit) {
    var format by remember { mutableStateOf(ExportFormat.JPEG) }
    var quality by remember { mutableIntStateOf(95) }
    var size by remember { mutableStateOf<Int?>(null) }
    var social by remember { mutableStateOf<SocialTarget?>(null) }
    var keepMeta by remember { mutableStateOf(true) }
    var stripLoc by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Export", style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ExportFormat.entries.filter { it != ExportFormat.DNG || hasRaw }.forEach { f ->
                FilterChip(format == f, { format = f }, label = { Text(if (f == ExportFormat.DNG) "DNG (original RAW)" else f.name) })
            }
        }
        if (format == ExportFormat.JPEG) LabeledSlider("Quality", quality.toFloat(), 60f..100f, { "${it.toInt()}" }) { quality = it.toInt() }
        if (format != ExportFormat.DNG) {
            Text("Size", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf<Pair<String, Int?>>("Original" to null, "4096" to 4096, "2048" to 2048, "1080" to 1080).forEach { (l, v) ->
                    FilterChip(size == v && social == null, { size = v; social = null }, label = { Text(l) })
                }
            }
            Text("Social", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SocialTarget.entries.forEach { s -> FilterChip(social == s, { social = if (social == s) null else s }, label = { Text(s.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Keep camera metadata", Modifier.weight(1f)); Switch(keepMeta, { keepMeta = it }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("Remove location", Modifier.weight(1f)); Switch(stripLoc, { stripLoc = it }) }
        } else Text("The DNG is exported unchanged. Edits are not applied to RAW files.", style = MaterialTheme.typography.bodySmall)
        val opts = ExportOptions(format = format, quality = quality, longEdge = size, social = social, keepMetadata = keepMeta, stripLocation = stripLoc)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { onExport(opts, false) }) { Text("Save to gallery") }
            OutlinedButton(enabled = !busy, onClick = { onExport(opts, true) }) { Text("Save and share") }
        }
    }
}
