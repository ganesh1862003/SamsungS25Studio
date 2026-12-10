package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (Long) -> Unit, onImported: (Long) -> Unit) {
    val photos by vm.photos.collectAsState()
    val msg by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    var favOnly by remember { mutableStateOf(false) }
    var actionFor by remember { mutableStateOf<PhotoEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<PhotoEntity?>(null) }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.import(it, onImported) } }

    Scaffold(
        topBar = {
            TopAppBar(expandedHeight = scaledAppBarHeight(), title = { Text("Library") }, actions = {
                // Standard app-bar toggle: compact at any font size, announced as "Favourites only, on/off".
                IconToggleButton(checked = favOnly, onCheckedChange = { favOnly = it }) {
                    Icon(if (favOnly) Icons.Filled.Star else Icons.Filled.StarBorder, "Favourites only")
                }
                IconButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Filled.AddPhotoAlternate, "Import a photo to edit")
                }
            })
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        val list = if (favOnly) photos.filter { it.favourite } else photos
        if (list.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(pad).padding(32.dp)) {
                Text("No photos yet", style = MaterialTheme.typography.titleLarge)
                Text("Photos you take in S25 Camera Studio appear here with their edit history. Use the import button to edit a photo from your gallery.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) {
            items(list, key = { it.id }) { p ->
                var bmp by remember(p.id) { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(p.id) { bmp = vm.thumb(p) }
                Box(Modifier.padding(2.dp).aspectRatio(1f).background(Color.DarkGray)
                    .combinedClickable(onClickLabel = "Edit", onLongClickLabel = "More actions", onClick = { onOpen(p.id) }, onLongClick = { actionFor = p })
                    // Named even before (or if) its thumbnail loads; the image itself is decorative.
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(p.summary.lineSequence().firstOrNull()?.ifBlank { null } ?: "Photo", if (p.favourite) "favourite" else null, if (p.rawUri != null) "RAW" else null).joinToString(", ")
                    }) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    if (p.favourite) Icon(Icons.Filled.Star, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(16.dp), tint = Color(0xFFFFC94D))
                    if (p.rawUri != null) Text("RAW", Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {}.background(Color(0x99000000)).padding(horizontal = 4.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }

    actionFor?.let { p ->
        AlertDialog(onDismissRequest = { actionFor = null },
            title = { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.createdAt))) },
            text = {
                Column {
                    Text("${p.width}×${p.height} · ${p.mode.lowercase().replace('_', ' ')} · look ${p.look}", style = MaterialTheme.typography.bodySmall)
                    if (p.summary.isNotBlank()) Text(p.summary, style = MaterialTheme.typography.bodySmall)
                    Text(if (p.originalPath != null) "Original kept in app storage." else "Original is the gallery file.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.toggleFavourite(p); actionFor = null }) { Text(if (p.favourite) "Remove favourite" else "Add to favourites") }
                    TextButton(onClick = { onOpen(p.id); actionFor = null }) { Text("Edit") }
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
            confirmButton = { TextButton(onClick = { vm.delete(p); confirmDelete = null }) { Text(if (p.imported) "Remove" else "Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } })
    }
}
