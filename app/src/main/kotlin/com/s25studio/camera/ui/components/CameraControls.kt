package com.s25studio.camera.ui.components

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.theme.LocalStudio
import com.s25studio.core.model.CameraMode
import com.s25studio.core.model.ModeAvailability

// The camera screen's controls, without any camera state, so the screen can also be drawn (and
// audited) in ScreenQualityTest with a still picture in place of the viewfinder.

/** Height the top bar and readout take above the picture, and the mode strip and shutter row below it. */
private val HEADER = 76.dp
private val FOOTER = 140.dp

/**
 * Places the 4:3 picture so that the mode strip and shutter sit under it, not on it. The S25 has
 * room for that; on a shorter screen the picture is centred and the controls get a scrim
 * ([bottom] is told so with `overlaps`).
 */
@Composable
fun CameraLayout(
    viewfinder: @Composable BoxScope.() -> Unit,
    top: @Composable ColumnScope.(overlaps: Boolean) -> Unit,
    bottom: @Composable ColumnScope.(overlaps: Boolean) -> Unit,
) {
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val w = minOf(maxWidth, maxHeight * 0.75f)
        val h = w / 0.75f
        val fits = status + HEADER + h + FOOTER <= maxHeight
        val y = if (fits) maxHeight - FOOTER - h else (maxHeight - h) / 2
        Box(Modifier.align(Alignment.TopCenter).padding(top = y).size(w, h), content = viewfinder)
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp)) { top(!fits) }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { bottom(!fits) }
    }
}

/** Top row: icon buttons at the edges and one style button in the middle that opens look, processing and format. */
@Composable
fun CameraTopRow(style: String, styleDescription: String, onStyle: () -> Unit, start: @Composable RowScope.() -> Unit, end: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        start()
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(50))
                .clickable(role = Role.Button, onClickLabel = "Change photo style", onClick = onStyle)
                .semantics(mergeDescendants = true) { contentDescription = styleDescription }, contentAlignment = Alignment.Center) {
                // The pill and arrow say it opens something, and keep the name readable over a bright picture.
                Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC262626)).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(style, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Icon(Icons.Outlined.ArrowDropDown, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
        end()
    }
}

/** The camera's menu: other screens, most used first, then Settings after a divider. */
@Composable
fun CameraMenu(screens: List<Triple<String, ImageVector, String>>, onOpenScreen: (String) -> Unit, onOpenSettings: () -> Unit, modifier: Modifier = Modifier, iconAngle: Float = 0f) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = modifier) {
            Icon(Icons.Outlined.Apps, "Menu: library, editor, presets, looks and settings", tint = Color.White, modifier = Modifier.rotate(iconAngle))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(min = 200.dp)) {
            screens.forEach { (label, icon, route) -> MenuRow(label, icon) { open = false; onOpenScreen(route) } }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            MenuRow("Settings", Icons.Outlined.Settings) { open = false; onOpenSettings() }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
    leadingIcon = { Icon(icon, null) }, onClick = onClick,
    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp))

/**
 * What the camera sees, and what to do about it. One line while all is well; the sentence and its
 * one-tap fix appear only when there is something to say.
 */
@Composable
fun DirectorCard(icon: ImageVector, iconTint: Color, title: String, message: String?, description: String, onClick: () -> Unit,
                 modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val t = LocalStudio.current
    // At large font sizes the button goes under the text, so the sentence keeps the card's full width.
    val large = LocalDensity.current.fontScale >= 1.5f
    val text: @Composable (Modifier) -> Unit = { m ->
        Row(m, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (message != null) Text(message, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall, maxLines = if (large) 6 else 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val card = modifier.widthIn(max = 480.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(t.overlayScrim)
        .clickable(onClickLabel = "Open recommendations", role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = description }
        .padding(start = 14.dp, end = if (action != null) 6.dp else 16.dp)
    if (large && action != null) Column(card, horizontalAlignment = Alignment.End) { text(Modifier.fillMaxWidth()); action() }
    else Row(card, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        text(Modifier.weight(1f, fill = false)); action?.invoke()
    }
}

/** Mode names in one scrolling line. The current one is a white capsule, like every other selected choice, and is always scrolled into view. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModeStrip(current: CameraMode, availability: Map<CameraMode, ModeAvailability>, overlaps: Boolean, onSelect: (CameraMode) -> Unit, modifier: Modifier = Modifier) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(current) { runCatching { requester.bringIntoView() } }
    Row(modifier.fillMaxWidth().background(if (overlaps) Color(0xA6000000) else Color.Transparent)
        .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp).selectableGroup()) {
        CameraMode.entries.forEach { m ->
            val av = availability[m]
            val enabled = av?.available != false
            val selected = m == current
            Box(Modifier.then(if (selected) Modifier.bringIntoViewRequester(requester) else Modifier)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(50))
                .selectable(selected = selected, enabled = enabled, role = Role.Tab) { onSelect(m) }
                .semantics { if (!enabled) contentDescription = "${m.title}, not supported on this device: ${av?.note}" },
                contentAlignment = Alignment.Center) {
                Text(m.title, Modifier.clip(RoundedCornerShape(50)).background(if (selected) Color.White else Color.Transparent)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                    color = if (selected) Color.Black else Color.White.copy(alpha = if (enabled) MODE_ALPHA else 0.4f),
                    style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Unselected mode names; bright enough for 4.5:1 on the scrim over a white scene (ThemeContrastTest). */
internal const val MODE_ALPHA = 0.8f

/** Last photo, shutter, switch camera: the two side buttons are the same size and equally far from the shutter. */
@Composable
fun ShutterRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, content = content)
