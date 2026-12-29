package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.components.ScreenTitle
import com.s25studio.camera.ui.components.announced
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import com.s25studio.camera.ui.components.SecondaryButton
import com.s25studio.camera.ui.components.StudioChip
import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.s25studio.camera.ui.PresetsViewModel
import com.s25studio.engine.preset.Preset
import com.s25studio.engine.preset.PresetCategory

private sealed interface PresetDialog {
    data class Rename(val p: Preset) : PresetDialog
    data class Variant(val p: Preset) : PresetDialog
    data class Delete(val p: Preset) : PresetDialog
    data class Qr(val p: Preset) : PresetDialog
    data class Details(val p: Preset) : PresetDialog
    data object ImportCode : PresetDialog
    data object Restore : PresetDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetsScreen(vm: PresetsViewModel, onUse: (Preset) -> Unit) {
    val ui by vm.ui.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val ctx = LocalContext.current
    val snack = remember { SnackbarHostState() }
    var dialog by remember { mutableStateOf<PresetDialog?>(null) }
    var compareFirst by remember { mutableStateOf<Preset?>(null) }
    var exportSet by remember { mutableStateOf<List<Preset>>(emptyList()) }

    LaunchedEffect(ui.message) { ui.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importFrom) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { vm.exportTo(it, exportSet) }
    }

    fun shareFile(p: Preset) {
        val f = vm.shareFile(p)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/json"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share preset"))
    }

    Scaffold(
        topBar = {
            // Import/export/restore are occasional actions with icons that are hard to tell apart, so
            // they live in a labelled overflow menu (Material 3: keep top bar actions few and clear).
            var barMenu by remember { mutableStateOf(false) }
            TopAppBar(expandedHeight = scaledAppBarHeight(), title = { ScreenTitle("Presets") }, actions = {
                Box {
                    IconButton(onClick = { barMenu = true }) { Icon(Icons.Filled.MoreVert, "Import, export and restore") }
                    DropdownMenu(barMenu, { barMenu = false }) {
                        DropdownMenuItem(text = { Text("Import presets from file") }, leadingIcon = { Icon(Icons.Filled.FileUpload, null) },
                            onClick = { barMenu = false; importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
                        DropdownMenuItem(text = { Text("Import preset code") }, leadingIcon = { Icon(Icons.Filled.QrCode2, null) },
                            onClick = { barMenu = false; dialog = PresetDialog.ImportCode })
                        DropdownMenuItem(text = { Text("Export presets") }, leadingIcon = { Icon(Icons.Filled.FileDownload, null) },
                            onClick = { barMenu = false; exportSet = ui.all.filter { !it.builtIn }.ifEmpty { ui.visible }; exportLauncher.launch("s25-presets.json") })
                        DropdownMenuItem(text = { Text("Restore defaults") }, leadingIcon = { Icon(Icons.Filled.Restore, null) },
                            onClick = { barMenu = false; dialog = PresetDialog.Restore })
                    }
                }
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            // The hint disappears while typing, so the field also carries its name for TalkBack.
            TextField(ui.query, vm::setQuery, Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { contentDescription = "Search presets or tags" }, singleLine = true,
                trailingIcon = if (ui.query.isEmpty()) null else ({ IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Outlined.Close, "Clear search") } }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { focus.clearFocus() }),
                placeholder = { Text("Search presets or tags") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioChip(ui.favouritesOnly, { vm.setFavouritesOnly(!ui.favouritesOnly) }, label = { Text("Favourites") }, role = Role.Checkbox,
                    leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null, Modifier.size(18.dp)) })
                StudioChip(ui.category == null, { vm.setCategory(null) }, label = { Text("All") })
                PresetCategory.entries.forEach { c -> StudioChip(ui.category == c, { vm.setCategory(c) }, label = { Text(c.title) }) }
            }
            compareFirst?.let { a ->
                Text("Comparing with “${a.name}”: pick a second preset (tap Compare on it), or tap here to cancel.",
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).clickable(role = Role.Button) { compareFirst = null }.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
                items(ui.visible, key = { it.id }) { p ->
                    PresetCard(p, available = vm.availability(p).available,
                        onUse = { onUse(p) },
                        onFavourite = { vm.favourite(p) },
                        onDetails = { dialog = PresetDialog.Details(p) },
                        onDuplicate = { vm.duplicate(p) },
                        onRename = { dialog = PresetDialog.Rename(p) },
                        onVariant = { dialog = PresetDialog.Variant(p) },
                        onDelete = { dialog = PresetDialog.Delete(p) },
                        onCompare = { val a = compareFirst; if (a == null || a.id == p.id) compareFirst = p else { vm.compare(a, p); compareFirst = null } },
                        onQr = { dialog = PresetDialog.Qr(p) },
                        onShareFile = { shareFile(p) },
                        onExport = { exportSet = listOf(p); exportLauncher.launch("${p.name}.s25preset.json") },
                    )
                }
                if (ui.visible.isEmpty()) item { Text("No presets match.", Modifier.padding(24.dp).announced(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }

    ui.compare?.let { (a, b) ->
        AlertDialog(onDismissRequest = vm::closeCompare, confirmButton = { TextButton(onClick = vm::closeCompare) { Text("Close") } },
            title = { Text("${a.name}  vs  ${b.name}") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (ui.diffs.isEmpty()) item { Text("These presets are identical.") }
                    items(ui.diffs) { d ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(d.field, style = MaterialTheme.typography.labelLarge)
                            Text("A: ${d.a}", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text("B: ${d.b}", style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            })
    }

    when (val d = dialog) {
        is PresetDialog.Rename -> TextInputDialog("Rename preset", d.p.name, "Name", onDismiss = { dialog = null }) { vm.rename(d.p, it); dialog = null }
        is PresetDialog.Delete -> AlertDialog(onDismissRequest = { dialog = null },
            title = { Text("Delete “${d.p.name}”?") }, text = { Text("This removes your preset. Built-in presets cannot be deleted.") },
            confirmButton = { TextButton(onClick = { vm.delete(d.p); dialog = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
        PresetDialog.Restore -> AlertDialog(onDismissRequest = { dialog = null },
            title = { Text("Restore defaults?") }, text = { Text("Removes all of your own presets and favourites. Export them first if you want to keep them.") },
            confirmButton = { TextButton(onClick = { vm.restoreDefaults(); dialog = null }) { Text("Restore", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
        PresetDialog.ImportCode -> TextInputDialog("Import preset code", "", "Code, starts with S25P1:", onDismiss = { dialog = null }) { vm.importCode(it); dialog = null }
        is PresetDialog.Variant -> VariantDialog(d.p, onDismiss = { dialog = null }) { name, i, li, ev -> vm.variant(d.p, name, i, li, ev); dialog = null }
        is PresetDialog.Qr -> QrDialog(d.p, vm, onDismiss = { dialog = null })
        is PresetDialog.Details -> PresetDetailsDialog(d.p, onDismiss = { dialog = null })
        null -> Unit
    }
}

@Composable
private fun PresetCard(
    p: Preset, available: Boolean, onUse: () -> Unit, onFavourite: () -> Unit, onDetails: () -> Unit, onDuplicate: () -> Unit,
    onRename: () -> Unit, onVariant: () -> Unit, onDelete: () -> Unit, onCompare: () -> Unit, onQr: () -> Unit,
    onShareFile: () -> Unit, onExport: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    // At large font sizes the actions move under the text so the name and details keep the full width.
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    val actions: @Composable () -> Unit = {
            SecondaryButton(onClick = onUse, modifier = Modifier.semantics { contentDescription = "Use ${p.name}" }) { Text("Use") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More actions for ${p.name}") }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun item(label: String, action: () -> Unit) = DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                    item(if (p.favourite) "Remove from favourites" else "Add to favourites", onFavourite)
                    item("Details", onDetails)
                    item("Duplicate", onDuplicate)
                    item("Create variant", onVariant)
                    if (!p.builtIn) item("Rename", onRename)
                    item("Compare…", onCompare)
                    item("Share as QR code", onQr)
                    item("Share file", onShareFile)
                    item("Export to file", onExport)
                    if (!p.builtIn) item("Delete", onDelete)
                }
            }
    }
    Box(Modifier.fillMaxWidth().clickable(onClickLabel = "Details", role = Role.Button, onClick = onDetails)) {
        val info: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Names wrap rather than truncate, so they stay readable at large font sizes.
                    Text(p.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, false))
                    if (p.favourite) { Spacer(Modifier.width(6.dp)); Icon(Icons.Filled.Star, "Favourite", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                    if (!p.builtIn) { Spacer(Modifier.width(6.dp)); Text("Mine", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                }
                // Plain words, and only what tells presets apart in a list; lens and settings are in Details.
                Text(listOf(p.mode.title, p.look.title + (if (p.lookIntensity < 0.995f) " ${(p.lookIntensity * 100).toInt()}%" else "")).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!available) Text("Mode not supported on this device; a fallback will be used", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (stacked) Column(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp, end = 16.dp)) {
            info(Modifier.fillMaxWidth())
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { actions() }
        } else Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            info(Modifier.weight(1f))
            actions()
        }
    }
}

@Composable
fun TextInputDialog(title: String, initial: String, label: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onOk(text.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun VariantDialog(p: Preset, onDismiss: () -> Unit, onOk: (String, Float, Float, Float) -> Unit) {
    var name by remember { mutableStateOf("${p.name} variant") }
    var intensity by remember { mutableFloatStateOf(p.intensity) }
    var look by remember { mutableFloatStateOf(p.lookIntensity) }
    var ev by remember { mutableFloatStateOf(p.capture.evBias) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Create variant") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") })
                LabeledSlider("Preset intensity", intensity, 0f..1.5f, { "${(it * 100).toInt()}%" }) { intensity = it }
                LabeledSlider("Look intensity", look, 0f..1.5f, { "${(it * 100).toInt()}%" }) { look = it }
                LabeledSlider("Exposure bias", ev, -2f..2f, { "%+.1f EV".format(it) }) { ev = it }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onOk(name.trim(), intensity, look, ev) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun QrDialog(p: Preset, vm: PresetsViewModel, onDismiss: () -> Unit) {
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    val code = remember(p.id) { vm.shareCode(p) }
    LaunchedEffect(p.id) { bmp = vm.qrBitmap(p) }
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text(p.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                bmp?.let { Image(it.asImageBitmap(), "QR code for ${p.name}", Modifier.size(260.dp).background(Color.White)) }
                    ?: Text("This preset is too large for a QR code. Use Share file instead.")
                Spacer(Modifier.height(8.dp))
                Text("Scan with any QR reader and paste the text into Presets › Import code, or copy the code below.",
                    style = MaterialTheme.typography.bodySmall)
                SelectionContainer { Text(code, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            }
        })
}

@Composable
private fun PresetDetailsDialog(p: Preset, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(p.name) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    Text(p.description, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    @Composable fun row(k: String, v: String) = Row(Modifier.padding(vertical = 2.dp)) {
                        Text(k, Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v, style = MaterialTheme.typography.bodySmall)
                    }
                    row("Genre", p.category.title)
                    row("Subject", p.subject.name.lowercase().replace('_', ' '))
                    row("Lighting", p.lighting.name.lowercase().replace('_', ' '))
                    row("Mode", p.mode.title)
                    row("Lens", "${p.lens.role.label} (${p.lens.minEquivMm.toInt()}–${p.lens.maxEquivMm.toInt()} mm eq.)")
                    if (p.lens.rationale.isNotBlank()) row("Why", p.lens.rationale)
                    row("Look", "${p.look.title} ${(p.lookIntensity * 100).toInt()}%")
                    row("ISO cap", p.capture.maxIso.toString())
                    p.capture.maxShutterS?.let { row("Max shutter", "%.3g s".format(it)) }
                    row("Format", p.capture.format.label)
                    row("Drive", p.capture.drive.name.lowercase().replace('_', ' '))
                    if (p.capture.tripod) row("Support", "Tripod recommended")
                    if (p.development.notes.isNotBlank()) row("Development", p.development.notes)
                    if (p.output.notes.isNotBlank()) row("Output", p.output.notes)
                    if (p.adaptations.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Adapts to lighting", style = MaterialTheme.typography.labelLarge)
                        p.adaptations.forEach { (l, a) -> if (a.advice.isNotBlank()) Text("• ${l.name.lowercase().replace('_', ' ')}: ${a.advice}", style = MaterialTheme.typography.bodySmall) }
                    }
                    if (p.tags.isNotEmpty()) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        // Tags are labels, not buttons: a chip that looks tappable but does nothing is misleading.
                        p.tags.forEach { Text(it, Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        })
}

@Composable
fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, fmt: (Float) -> String, onFinished: (() -> Unit)? = null, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(fmt(value), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        // Full 48 dp touch height; TalkBack hears the label and the formatted value ("Quality, 92")
        // rather than an anonymous percentage of the slider's range.
        val shown = fmt(value)
        androidx.compose.material3.Slider(value, onChange, valueRange = range, onValueChangeFinished = onFinished,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = shown })
    }
}
