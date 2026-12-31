package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.components.ScreenTitle
import com.s25studio.camera.ui.components.SheetTitle
import com.s25studio.camera.ui.components.SubHeading
import com.s25studio.camera.ui.components.ActionChip
import com.s25studio.camera.ui.components.announced
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import com.s25studio.camera.ui.components.EmptyState
import com.s25studio.camera.ui.components.SecondaryButton
import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.border
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import com.s25studio.core.model.LookId
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.s25studio.camera.data.PhotoEntity
import com.s25studio.camera.ui.LibraryViewModel
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (Long) -> Unit, onImported: (Long) -> Unit) {
    val photos by vm.photos.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val msg by vm.message.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val snack = remember { SnackbarHostState() }
    var favOnly by remember { mutableStateOf(false) }
    var actionFor by remember { mutableStateOf<PhotoEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<PhotoEntity?>(null) }
    val selection by vm.selection.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val progress by vm.progress.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
    val selecting = selection.isNotEmpty()
    var lookSheet by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    // System back leaves selection mode before it leaves the screen.
    androidx.activity.compose.BackHandler(enabled = selecting) { vm.clearSelection() }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.import(it, onImported) } }

    Scaffold(
        topBar = {
            if (selecting) TopAppBar(expandedHeight = scaledAppBarHeight(),
                navigationIcon = { IconButton(onClick = { vm.clearSelection() }) { Icon(Icons.Filled.Close, "Cancel selection") } },
                title = { ScreenTitle("${selection.size} selected") },
                actions = {
                    IconButton(onClick = { vm.selectAll((if (favOnly) photos.filter { it.favourite } else photos).map { it.id }) }) { Icon(Icons.Filled.SelectAll, "Select all") }
                })
            else TopAppBar(expandedHeight = scaledAppBarHeight(), title = { ScreenTitle("Library") }, actions = {
                // Standard app-bar toggle: compact at any font size, announced as "Favourites only, on/off".
                IconToggleButton(checked = favOnly, onCheckedChange = { favOnly = it }) {
                    Icon(if (favOnly) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favourites only")
                }
                IconButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Outlined.AddPhotoAlternate, "Import a photo to edit")
                }
            })
        },
        bottomBar = {
            if (selecting) BottomAppBar(containerColor = MaterialTheme.colorScheme.surface) {
                // Spread out on wide screens; scrolls instead of squeezing targets below 48dp on narrow ones or at large font sizes.
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).widthIn(min = maxWidth), horizontalArrangement = Arrangement.SpaceEvenly) {
                    BarAction(Icons.Outlined.Palette, "Look") { lookSheet = true }
                    BarAction(Icons.Outlined.ContentPaste, "Paste", "Paste copied edits") { vm.batchPaste() }
                    val allFav = photos.filter { it.id in selection }.all { it.favourite }
                    BarAction(if (allFav) Icons.Outlined.StarBorder else Icons.Filled.Star, if (allFav) "Unfavourite" else "Favourite") { vm.batchFavourite() }
                    BarAction(Icons.Outlined.FileUpload, "Export") { vm.batchExport() }
                    if (selection.size in 2..5) BarAction(Icons.Outlined.Layers, "Merge HDR", "Merge the selected shots of one scene into an HDR photo") { vm.mergeHdr() }
                    if (selection.size == 1) BarAction(Icons.Outlined.Info, "Details") { actionFor = photos.firstOrNull { it.id in selection } }
                    BarAction(Icons.Outlined.Delete, "Delete") { confirmBatchDelete = true }
                }
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        val list = if (favOnly) photos.filter { it.favourite } else photos
        Column(Modifier.fillMaxSize().padding(pad)) {
        progress?.let { (done, total) ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Working on $done of $total…", Modifier.announced(), style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (list.isEmpty()) {
            if (favOnly && photos.isNotEmpty()) EmptyState(Icons.Outlined.StarBorder, "No favourites yet", "Hold a photo, then tap Favourite.")
            else EmptyState(Icons.Outlined.PhotoLibrary, "No photos yet", "Photos you take appear here. You can also bring one in from your gallery.") {
                SecondaryButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Import a photo") }
            }
        } else LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(1.dp)) {
            items(list, key = { it.id }) { p ->
                var bmp by remember(p.id) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(p.id) { bmp = vm.thumb(p) }
                val isSel = p.id in selection
                Box(Modifier.padding(1.dp).aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
                    .combinedClickable(
                        onClickLabel = if (selecting) (if (isSel) "Deselect" else "Select") else "Edit",
                        onLongClickLabel = "Select",
                        onClick = { if (selecting) vm.toggleSelect(p.id) else onOpen(p.id) },
                        onLongClick = { vm.toggleSelect(p.id) })
                    // Named even before (or if) its thumbnail loads; the image itself is decorative.
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(p.summary.lineSequence().firstOrNull()?.ifBlank { null } ?: "Photo", if (p.favourite) "favourite" else null, if (p.rawUri != null) "RAW" else null).joinToString(", ")
                        if (selecting) { selected = isSel; stateDescription = if (isSel) "Selected" else "Not selected" }
                    }) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    // On a dark disc: a yellow star alone disappears on a bright photo.
                    if (p.favourite) Icon(Icons.Filled.Star, null, Modifier.align(Alignment.TopEnd).padding(4.dp).clip(CircleShape).background(Color(0x99000000)).padding(3.dp).size(16.dp), tint = Color(0xFFFFC94D))
                    if (isSel) Icon(Icons.Filled.CheckCircle, null, Modifier.align(Alignment.TopStart).padding(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    if (p.rawUri != null) Text("RAW", Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {}.background(Color(0x99000000)).padding(horizontal = 4.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        }
    }

    actionFor?.let { p ->
        AlertDialog(onDismissRequest = { actionFor = null },
            title = { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.createdAt))) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    Text("${p.width}×${p.height} · ${p.mode.lowercase().replace('_', ' ')} · look ${p.look}", style = MaterialTheme.typography.bodySmall)
                    // How long it took comes first: it is what a slow photo is opened for.
                    val (time, rest) = p.summary.lines().partition { it.startsWith("Time: ") }
                    time.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    rest.joinToString("\n").ifBlank { null }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(if (p.originalPath != null) "Original kept in app storage." else "Original is the gallery file.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.toggleFavourite(p); vm.clearSelection(); actionFor = null }) { Text(if (p.favourite) "Remove favourite" else "Add to favourites") }
                    TextButton(onClick = { vm.clearSelection(); onOpen(p.id); actionFor = null }) { Text("Edit") }
                    TextButton(onClick = { confirmDelete = p; actionFor = null }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (p.imported) "Remove from library (gallery file kept)" else "Delete photo", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actionFor = null }) { Text("Close") } })
    }

    // Deleting cannot be undone, so it is confirmed first (Material 3: confirm destructive actions).
    confirmDelete?.let { p ->
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text(if (p.imported) "Remove from library?" else "Delete this photo?") },
            text = { Text(if (p.imported) "The photo stays in your gallery; its edits in S25 Camera Studio are removed." else "The photo and its edits are deleted from this phone. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { vm.delete(p); vm.clearSelection(); confirmDelete = null }) { Text(if (p.imported) "Remove" else "Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }

    if (confirmBatchDelete) {
        val n = selection.size
        AlertDialog(onDismissRequest = { confirmBatchDelete = false },
            title = { Text("Delete $n photo${if (n == 1) "" else "s"}?") },
            text = { Text("Photos taken here are deleted from this phone. Imported photos stay in your gallery; only their edits are removed. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { vm.batchDelete(); confirmBatchDelete = false }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmBatchDelete = false }) { Text("Cancel") } })
    }

    if (lookSheet) {
        val saved by vm.savedLooks.collectAsState(kotlinx.coroutines.Dispatchers.Main.immediate)
        var strength by remember { mutableFloatStateOf(1f) }
        ModalBottomSheet(onDismissRequest = { lookSheet = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SheetTitle("Apply a look to ${selection.size} photo${if (selection.size == 1) "" else "s"}")
                Text("Only the look changes. Crops, spot fixes and other edits are kept.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SubHeading("Signature")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(LookId.NONE) + LookId.signature).forEach { id ->
                        ActionChip({ vm.batchLook(id, strength); lookSheet = false }, { Text(if (id == LookId.NONE) "No look" else id.title) })
                    }
                }
                SubHeading("Film")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LookId.filmLooks.forEach { id -> ActionChip({ vm.batchLook(id, strength); lookSheet = false }, { Text(id.title) }) }
                }
                LabeledSlider("Strength", strength, 0f..1.5f, { "${(it * 100).toInt()}%" }) { strength = it }
                if (saved.isNotEmpty()) {
                    SubHeading("My looks")
                    Text("Applies the saved look's colour and light, keeping each photo's crop.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        saved.forEach { l -> ActionChip({ vm.batchSavedLook(l); lookSheet = false }, { Text(l.name) }) }
                    }
                }
            }
        }
    }
}

/** Bottom-bar action: icon over a short label, 48dp+ target, announced by its label. */
@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, description: String? = null, onClick: () -> Unit) {
    Column(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .then(if (description != null) Modifier.semantics(mergeDescendants = true) { contentDescription = description } else Modifier)
        .padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
