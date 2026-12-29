package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.components.ScreenTitle
import com.s25studio.camera.ui.components.SheetTitle
import com.s25studio.camera.ui.components.SubHeading
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import com.s25studio.camera.ui.components.EmptyState
import com.s25studio.camera.ui.components.StudioChip
import com.s25studio.camera.ui.components.SwitchRow
import com.s25studio.camera.ui.components.SecondaryButton
import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.engine.imaging.ApplyTarget
import com.s25studio.engine.imaging.EditorTool
import com.s25studio.engine.imaging.ExportFormat
import com.s25studio.engine.imaging.ExportOptions
import com.s25studio.engine.imaging.HealSpot
import com.s25studio.engine.imaging.RecipeStep
import com.s25studio.engine.imaging.SocialTarget
import com.s25studio.engine.imaging.ToolGroup
import kotlin.math.abs

/**
 * Editor. Tools are in four groups (Looks, Adjust, Fix, Style) with a Faves row of the five tools
 * this person uses most. Every slider can also be changed by swiping on the photo: left/right
 * changes the value, up/down picks the slider. Holding the photo shows the original.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel, onPickPhoto: () -> Unit) {
    val ui by vm.ui.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val snack = remember { SnackbarHostState() }
    var tool by remember { mutableStateOf(EditorTool.LOOK) }
    var target by remember { mutableStateOf(ApplyTarget.WHOLE) }
    var curveChannel by remember { mutableStateOf(CurveChannel.MASTER) }
    var swipeIndex by remember { mutableIntStateOf(0) }
    var exportSheet by remember { mutableStateOf(false) }
    var historySheet by remember { mutableStateOf(false) }
    var saveLookDialog by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val compactBar = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    if (ui.photo == null) {
        EmptyState(Icons.Outlined.AutoFixHigh, "No photo open", "Pick one from the library. Edits never change the original.") {
            Button(onClick = onPickPhoto) { Text("Open library") }
        }
        return
    }

    fun selectTool(t: EditorTool) {
        if (t != tool) { tool = t; swipeIndex = 0; vm.noteToolUse(t) }
        if (t !in TARGETED_TOOLS) target = ApplyTarget.WHOLE
    }
    val params = paramsFor(tool, target, curveChannel, ui.recipe)
    val swipe = params.getOrNull(swipeIndex.coerceIn(0, (params.size - 1).coerceAtLeast(0)))

    Scaffold(
        topBar = {
            TopAppBar(expandedHeight = scaledAppBarHeight(), title = { ScreenTitle("Editor") }, actions = {
                IconButton(onClick = vm::undo, enabled = ui.undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                // On narrow screens Redo and Save move into More so the title never clips.
                if (!compactBar) IconButton(onClick = vm::redo, enabled = ui.redo.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                if (!compactBar) IconButton(onClick = { vm.save() }, enabled = ui.dirty) {
                    Icon(Icons.Outlined.Save, if (ui.dirty) "Save edits, unsaved changes" else "Save edits, all saved",
                        tint = if (ui.dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { exportSheet = true }) { Icon(Icons.Outlined.IosShare, "Export") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More: history, copy and paste edits, save as look") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (compactBar) {
                            DropdownMenuItem(text = { Text(if (ui.dirty) "Save edits" else "Edits saved") }, enabled = ui.dirty, onClick = { menu = false; vm.save() })
                            DropdownMenuItem(text = { Text("Redo") }, enabled = ui.redo.isNotEmpty(), onClick = { menu = false; vm.redo() })
                        }
                        DropdownMenuItem(text = { Text("History (${RecipeStep.of(ui.recipe).size})") }, onClick = { menu = false; historySheet = true })
                        DropdownMenuItem(text = { Text("Copy edits") }, onClick = { menu = false; vm.copyEdits() })
                        DropdownMenuItem(text = { Text("Paste edits") }, enabled = ui.hasClipboard, onClick = { menu = false; vm.pasteEdits() })
                        DropdownMenuItem(text = { Text("Save as look") }, onClick = { menu = false; saveLookDialog = true })
                        DropdownMenuItem(text = { Text("Reset all edits") }, onClick = { menu = false; vm.reset() })
                    }
                }
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val controlsMax = maxHeight * 0.5f
            Column(Modifier.fillMaxSize()) {
                PhotoPreview(ui, vm, tool, swipe, params, onSwipeIndex = { swipeIndex = it }, swipeIndex = swipeIndex, modifier = Modifier.fillMaxWidth().weight(1f))
                Column(Modifier.fillMaxWidth().heightIn(max = controlsMax).verticalScroll(rememberScrollState())) {
                    // ---- Faves: the tools this person uses most ----
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Star, "Faves", Modifier.padding(start = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        ui.faves.forEach { f -> StudioChip(f == tool, { selectTool(f) }, label = { Text(f.label) },
                            modifier = Modifier.semantics { contentDescription = "Fave: ${f.label}" }) }
                    }
                    // ---- The four groups ----
                    // Scrollable so group names never clip at large font sizes.
                    ScrollableTabRow(selectedTabIndex = tool.group.ordinal, edgePadding = 0.dp, containerColor = MaterialTheme.colorScheme.surface, divider = {}) {
                        ToolGroup.entries.forEach { gr -> Tab(gr == tool.group, { selectTool(EditorTool.inGroup(gr).first()) }, text = { Text(gr.label) },
                            selectedContentColor = MaterialTheme.colorScheme.primary, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (EditorTool.inGroup(tool.group).size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EditorTool.inGroup(tool.group).forEach { t -> StudioChip(t == tool, { selectTool(t) }, label = { Text(t.label) }) }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        ToolHeader(tool, pinned = tool in ui.pinned, onPin = { vm.togglePin(tool) },
                            onAuto = when (tool) { EditorTool.ENHANCE -> ({ vm.edit { it.copy(enhance = it.enhance.copy(accent = 0.6f)) } }); EditorTool.LIGHT -> ({ vm.autoLight(target) }); EditorTool.COLOUR -> ({ vm.autoColour(target) }); else -> null })
                        if (tool in TARGETED_TOOLS) ApplyToRow(target, ui.subjectMaskReady, ui.segmenting) { t -> target = t; if (t.needsPersonMask) vm.segmentSubject() }
                        // Until the first edit: after that you know how it works.
                        if (swipe != null && ui.undo.isEmpty()) Text("Swipe left or right on the photo to change ${swipe.label}, up or down to pick another slider.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ToolPanel(tool, target, curveChannel, { curveChannel = it }, params, ui, vm, onSaveLook = { saveLookDialog = true })
                        Spacer(Modifier.height(12.dp))
                    }
                }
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
    if (historySheet) {
        ModalBottomSheet(onDismissRequest = { historySheet = false }) {
            HistorySheet(RecipeStep.of(ui.recipe), onEdit = { s -> historySheet = false; selectTool(s.tool) }, onRemove = vm::removeStep)
        }
    }
    if (saveLookDialog) SaveLookDialog(onDismiss = { saveLookDialog = false }) { name -> saveLookDialog = false; vm.saveLook(name) }
}

/** Tools that offer the Apply to selector (whole photo, subject, background, sky). */
internal val TARGETED_TOOLS = setOf(EditorTool.LIGHT, EditorTool.COLOUR, EditorTool.CURVE)

@Composable
private fun PhotoPreview(
    ui: com.s25studio.camera.ui.EditorUiState, vm: EditorViewModel, tool: EditorTool, swipe: Param?, params: List<Param>,
    swipeIndex: Int, onSwipeIndex: (Int) -> Unit, modifier: Modifier,
) {
    var dragLabel by remember { mutableStateOf<String?>(null) }
    val density = LocalDensity.current
    val stepPx = with(density) { 40.dp.toPx() }
    val currentParams by rememberUpdatedState(params)
    val currentIndex by rememberUpdatedState(swipeIndex)
    val recipe by rememberUpdatedState(ui.recipe)
    BoxWithConstraints(modifier.background(Color.Black)) {
        val bmp = if (ui.showOriginal) ui.original else ui.preview ?: ui.original
        val iw = bmp?.width ?: 1; val ih = bmp?.height ?: 1
        val boxW = constraints.maxWidth.toFloat(); val boxH = constraints.maxHeight.toFloat()
        val scale = minOf(boxW / iw, boxH / ih)
        val offX = (boxW - iw * scale) / 2f; val offY = (boxH - ih * scale) / 2f
        bmp?.let { Image(it.asImageBitmap(), if (ui.showOriginal) "Original photo" else "Edited photo",
            // The same comparison for people who can't press and hold (TalkBack, switches).
            Modifier.fillMaxSize().semantics { customActions = listOf(CustomAccessibilityAction(if (ui.showOriginal) "Show edited photo" else "Show original photo") { vm.setShowOriginal(!ui.showOriginal); true }) },
            contentScale = ContentScale.Fit) }
        Box(Modifier.fillMaxSize()
            .pointerInput(tool, iw, ih) {
                detectTapGestures(
                    onPress = { tryAwaitRelease(); vm.setShowOriginal(false) },
                    onLongPress = { vm.setShowOriginal(true) },
                    onTap = { o ->
                        if (tool == EditorTool.ERASE) {
                            val nx = ((o.x - offX) / (iw * scale)); val ny = ((o.y - offY) / (ih * scale))
                            if (nx in 0f..1f && ny in 0f..1f) vm.edit { r -> r.copy(erases = r.erases + com.s25studio.engine.imaging.EraseStroke(listOf(nx, ny), vm.eraseRadius)) }
                        }
                        if (tool == EditorTool.HEAL) {
                            val nx = ((o.x - offX) / (iw * scale)); val ny = ((o.y - offY) / (ih * scale))
                            if (nx in 0f..1f && ny in 0f..1f) vm.edit { r -> r.copy(heals = r.heals + HealSpot(nx, ny, 0.025f)) }
                        }
                    },
                )
            }
            .pointerInput(tool, iw, ih) {
                // Erase: one-finger strokes on the photo, stored as normalised points.
                if (tool != EditorTool.ERASE) return@pointerInput
                val pts = ArrayList<Float>()
                fun add(o: androidx.compose.ui.geometry.Offset) {
                    val nx = (o.x - offX) / (iw * scale); val ny = (o.y - offY) / (ih * scale)
                    if (nx in 0f..1f && ny in 0f..1f) { pts += nx; pts += ny }
                }
                detectDragGestures(
                    onDragStart = { o -> pts.clear(); add(o) },
                    onDrag = { change, _ -> change.consume(); add(change.position) },
                    onDragEnd = { if (pts.size >= 2) { val stroke = com.s25studio.engine.imaging.EraseStroke(pts.toList(), vm.eraseRadius); vm.edit { r -> r.copy(erases = r.erases + stroke) } } },
                    onDragCancel = { pts.clear() },
                )
            }
            .pointerInput(tool) {
                // Swipe to edit: the first 16 px decide the axis, like Snapseed.
                var axis = 0 // 0 undecided, 1 horizontal (value), 2 vertical (which slider)
                var accX = 0f; var accY = 0f; var startValue = 0f; var startIndex = 0
                detectDragGestures(
                    onDragStart = {
                        axis = 0; accX = 0f; accY = 0f; startIndex = currentIndex
                        startValue = currentParams.getOrNull(currentIndex)?.get?.invoke(recipe) ?: 0f
                    },
                    onDragEnd = { if (axis == 1) vm.commitGesture(); dragLabel = null },
                    onDragCancel = { if (axis == 1) vm.commitGesture(); dragLabel = null },
                    onDrag = { change, d ->
                        val ps = currentParams
                        if (ps.isEmpty()) return@detectDragGestures
                        change.consume()
                        accX += d.x; accY += d.y
                        if (axis == 0 && (abs(accX) > 16f || abs(accY) > 16f)) axis = if (abs(accX) >= abs(accY)) 1 else 2
                        if (axis == 1) {
                            val p = ps[currentIndex.coerceIn(0, ps.size - 1)]
                            val span = p.range.endInclusive - p.range.start
                            val v = (startValue + accX / size.width * span).coerceIn(p.range.start, p.range.endInclusive)
                            vm.edit(commit = false) { p.set(it, v) }
                            dragLabel = "${p.label} ${p.fmt(v)}"
                        } else if (axis == 2) {
                            val i = (startIndex + (accY / stepPx).toInt()).coerceIn(0, ps.size - 1)
                            if (i != currentIndex) onSwipeIndex(i)
                            dragLabel = ps.mapIndexed { k, p -> if (k == i) "▶ ${p.label}" else p.label }.joinToString("\n")
                        }
                    },
                )
            })
        if (ui.rendering || ui.exporting || ui.segmenting) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp))
        dragLabel?.let { Text(it, Modifier.align(Alignment.Center).clip(RoundedCornerShape(10.dp)).background(Color(0xB3000000)).padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, color = Color.White, style = MaterialTheme.typography.titleMedium) }
        Text(if (ui.showOriginal) "ORIGINAL" else "Hold to compare", Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xA6000000)).padding(horizontal = 8.dp, vertical = 3.dp),
            color = Color.White, style = MaterialTheme.typography.labelSmall)
        if (swipe != null && dragLabel == null) Text(swipe.label + " " + swipe.fmt(swipe.get(ui.recipe)), Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xA6000000)).padding(horizontal = 8.dp, vertical = 3.dp),
            color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ToolHeader(tool: EditorTool, pinned: Boolean, onPin: () -> Unit, onAuto: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tool.label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            Text(tool.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onAuto != null) TextButton(onClick = onAuto) { Text("Auto") }
        androidx.compose.material3.IconToggleButton(checked = pinned, onCheckedChange = { onPin() }) {
            Icon(if (pinned) Icons.Filled.Star else Icons.Outlined.StarBorder, if (pinned) "Unpin ${tool.label} from Faves" else "Pin ${tool.label} to Faves")
        }
    }
}

@Composable
private fun ApplyToRow(target: ApplyTarget, subjectReady: Boolean, segmenting: Boolean, onTarget: (ApplyTarget) -> Unit) {
    Text("Apply to", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ApplyTarget.entries.forEach { t -> StudioChip(t == target, { onTarget(t) }, label = { Text(t.label) },
            modifier = Modifier.semantics { contentDescription = "Apply to ${t.label}" }) }
    }
    if (target.needsPersonMask) Text(when {
        segmenting -> "Finding people on this phone…"
        subjectReady -> "Edits apply to the ${if (target == ApplyTarget.SUBJECT) "person" else "background"} only."
        else -> "No person found in this photo, so these edits have no effect. Subject and Background detect people."
    }, style = MaterialTheme.typography.bodySmall, color = if (!subjectReady && !segmenting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HistorySheet(steps: List<RecipeStep>, onEdit: (RecipeStep) -> Unit, onRemove: (RecipeStep) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        SheetTitle("History")
        Text("Every edit on this photo, in the order it is applied. Change one, or remove it and keep the rest.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (steps.isEmpty()) Text("No edits yet.", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium)
        steps.forEach { s ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { onEdit(s) }, modifier = Modifier.semantics { contentDescription = "Edit ${s.label}" }) { Text("Edit") }
                TextButton(onClick = { onRemove(s) }, modifier = Modifier.semantics { contentDescription = "Remove ${s.label}" }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun SaveLookDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save as look") },
        text = {
            Column {
                Text("Saves the colour, tone and effects so you can use them on other photos and share them. Crop and spot fixes are not included.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

private fun shareImage(ctx: android.content.Context, uri: Uri, mime: String) {
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Share photo"))
}

@Composable
private fun ExportSheet(hasRaw: Boolean, busy: Boolean, onExport: (ExportOptions, Boolean) -> Unit) {
    var format by remember { mutableStateOf(ExportFormat.JPEG) }
    var quality by remember { mutableFloatStateOf(95f) }
    var size by remember { mutableStateOf<Int?>(null) }
    var social by remember { mutableStateOf<SocialTarget?>(null) }
    var keepMeta by remember { mutableStateOf(true) }
    var stripLoc by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetTitle("Export")
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExportFormat.entries.filter { it != ExportFormat.DNG || hasRaw }.forEach { f ->
                StudioChip(format == f, { format = f }, label = { Text(if (f == ExportFormat.DNG) "DNG (original RAW)" else f.name) })
            }
        }
        if (format == ExportFormat.JPEG) LabeledSlider("Quality", quality, 60f..100f, { "${it.toInt()}" }) { quality = it }
        if (format != ExportFormat.DNG) {
            SubHeading("Size")
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf<Pair<String, Int?>>("Original" to null, "4096" to 4096, "2048" to 2048, "1080" to 1080).forEach { (l, v) ->
                    StudioChip(size == v && social == null, { size = v; social = null }, label = { Text(l) })
                }
            }
            SubHeading("Social")
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SocialTarget.entries.forEach { s -> StudioChip(social == s, { social = if (social == s) null else s }, label = { Text(s.label) }, role = Role.Checkbox) }
            }
            SwitchRow("Keep camera metadata", keepMeta) { keepMeta = it }
            SwitchRow("Remove location", stripLoc) { stripLoc = it }
        } else Text("The DNG is exported unchanged. Edits are not applied to RAW files.", style = MaterialTheme.typography.bodySmall)
        val opts = ExportOptions(format = format, quality = quality.toInt(), longEdge = size, social = social, keepMetadata = keepMeta, stripLocation = stripLoc)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { onExport(opts, false) }) { Text("Save to gallery") }
            SecondaryButton(enabled = !busy, onClick = { onExport(opts, true) }) { Text("Save and share") }
        }
    }
}
