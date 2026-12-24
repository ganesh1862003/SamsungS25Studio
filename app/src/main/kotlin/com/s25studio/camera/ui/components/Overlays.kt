package com.s25studio.camera.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.theme.LocalStudio
import com.s25studio.core.model.FrameStats
import com.s25studio.core.model.GridType
import kotlin.math.abs

@Composable
fun GridOverlay(type: GridType, modifier: Modifier = Modifier) {
    if (type == GridType.NONE) return
    Canvas(modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.35f)
        val w = size.width; val h = size.height
        fun v(x: Float) = drawLine(c, Offset(x, 0f), Offset(x, h), 1.dp.toPx())
        fun hz(y: Float) = drawLine(c, Offset(0f, y), Offset(w, y), 1.dp.toPx())
        when (type) {
            GridType.THIRDS -> { v(w / 3); v(2 * w / 3); hz(h / 3); hz(2 * h / 3) }
            GridType.GOLDEN -> { val g = 0.382f; v(w * g); v(w * (1 - g)); hz(h * g); hz(h * (1 - g)) }
            GridType.SQUARE -> { val s = w / 4; var x = s; while (x < w) { v(x); x += s }; var y = s; while (y < h) { hz(y); y += s } }
            GridType.DIAGONAL -> { drawLine(c, Offset(0f, 0f), Offset(w, h), 1.dp.toPx()); drawLine(c, Offset(w, 0f), Offset(0f, h), 1.dp.toPx()); v(w / 3); v(2 * w / 3); hz(h / 3); hz(2 * h / 3) }
            GridType.CENTER_CROSS -> { val s = 24.dp.toPx(); drawLine(c, Offset(w / 2 - s, h / 2), Offset(w / 2 + s, h / 2), 1.5.dp.toPx()); drawLine(c, Offset(w / 2, h / 2 - s), Offset(w / 2, h / 2 + s), 1.5.dp.toPx()) }
            GridType.NONE -> {}
        }
    }
}

/** Level indicator: a horizon line that turns green within 0.5°. */
@Composable
fun LevelIndicator(rollDegrees: Float, modifier: Modifier = Modifier) {
    val t = LocalStudio.current
    Canvas(modifier.fillMaxSize().semantics { contentDescription = "Level: %.1f degrees".format(rollDegrees) }) {
        val level = abs(rollDegrees) < 0.5f
        val color = if (level) t.ok else Color.White.copy(alpha = 0.8f)
        val len = size.width * 0.28f
        val center = Offset(size.width / 2, size.height / 2)
        drawLine(Color.White.copy(alpha = 0.5f), Offset(center.x - len * 1.2f, center.y), Offset(center.x - len * 0.9f, center.y), 2.dp.toPx())
        drawLine(Color.White.copy(alpha = 0.5f), Offset(center.x + len * 0.9f, center.y), Offset(center.x + len * 1.2f, center.y), 2.dp.toPx())
        rotate(-rollDegrees, center) {
            drawLine(color, Offset(center.x - len * 0.85f, center.y), Offset(center.x + len * 0.85f, center.y), if (level) 3.dp.toPx() else 2.dp.toPx())
        }
    }
}

@Composable
fun Histogram(stats: FrameStats?, modifier: Modifier = Modifier) {
    val st = stats ?: return
    val t = LocalStudio.current
    Box(modifier.size(96.dp, 48.dp).clip(RoundedCornerShape(t.cornerSmall)).background(t.overlayScrim).padding(6.dp)
        .semantics { contentDescription = "Histogram, ${(st.highlightClipFraction * 100).toInt()} percent highlights clipped" }) {
        Canvas(Modifier.fillMaxSize()) {
            val bins = st.histogram
            val max = (bins.maxOrNull() ?: 0f).coerceAtLeast(1e-4f)
            val bw = size.width / bins.size
            val path = Path().apply {
                moveTo(0f, size.height)
                bins.forEachIndexed { i, v -> lineTo(i * bw, size.height - (v / max).coerceAtMost(1f) * size.height) }
                lineTo(size.width, size.height); close()
            }
            drawPath(path, Color.White.copy(alpha = 0.75f))
            if (st.highlightClipFraction > 0.01f) drawRect(t.warning, Offset(size.width - 3.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
            if (st.shadowClipFraction > 0.05f) drawRect(Color(0xFF4FA3FF), Offset(0f, 0f), Size(3.dp.toPx(), size.height))
        }
    }
}

@Composable
fun ShutterButton(busy: Boolean, recordingLike: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalStudio.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp)
            .clip(CircleShape).background(if (recordingLike) t.warning else Color.White)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (busy) "Capturing" else "Take photo" },
        contentAlignment = Alignment.Center,
    ) {
        if (busy && !recordingLike) CircularProgressIndicator(Modifier.size(40.dp), color = t.accent, strokeWidth = 3.dp)
    }
}

/**
 * Rounded chip used over the camera preview. The visible pill stays compact, but its touch target
 * is at least 48 x 48 dp (Android accessibility guideline) and TalkBack hears whether it is selected.
 */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, sub: String? = null) {
    val t = LocalStudio.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        // sizeIn (not just minimumInteractiveComponentSize) so a squeezed row can't shrink the target below 48 dp.
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics {
                this.selected = selected
                if (sub != null) contentDescription = "$text, $sub"
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(50)).background(if (selected) t.accent else t.overlayScrim)
                .indication(interaction, ripple()).padding(horizontal = 14.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            // One line always: a wrapped label ("Night / mod / e") turns a button into a blob.
            Text(text, color = if (selected) t.accentOn else Color.White, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, softWrap = false)
        }
    }
}

/** Top-bar setting chip: a small caption saying what it is over its current value, so "Stock" or "NAT" explain themselves. */
@Composable
fun LabeledChip(caption: String, value: String, onClick: () -> Unit, description: String, modifier: Modifier = Modifier, active: Boolean = false) {
    val t = LocalStudio.current
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClickLabel = "Change $caption", onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = description }
        .padding(horizontal = 4.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(caption.uppercase(), color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(value, color = if (active) t.accent else Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/**
 * Zoom tray: equal-size round buttons in one shared capsule (as stock cameras do), so the row reads
 * as one control and labels of different lengths ("0.6x", "10x") don't give buttons different widths.
 */
@Composable
fun ZoomTray(options: List<Pair<String, String?>>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalStudio.current
    androidx.compose.foundation.layout.Row(modifier.clip(RoundedCornerShape(50)).background(t.overlayScrim).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, (label, detail) ->
            val sel = i == selectedIndex
            Box(Modifier.size(48.dp).clickable(role = Role.Button) { onSelect(i) }
                .semantics { selected = sel; contentDescription = listOfNotNull("Zoom $label", detail).joinToString(", ") },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (sel) 42.dp else 36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (sel) t.accent else Color.Transparent), contentAlignment = Alignment.Center) {
                    Text(label, color = if (sel) t.accentOn else Color.White, maxLines = 1, softWrap = false,
                        style = if (sel) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
fun FocusRing(x: Float, y: Float, locked: Boolean, modifier: Modifier = Modifier) {
    val t = LocalStudio.current
    Canvas(modifier.fillMaxSize()) {
        val c = Offset(x * size.width, y * size.height)
        drawCircle(if (locked) t.ok else Color.White, radius = 34.dp.toPx(), center = c, style = Stroke(2.dp.toPx()))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadoutRow(items: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val t = LocalStudio.current
    // Items wrap as whole units (never "1.0" / "x" split across lines), and TalkBack reads one
    // sentence instead of a dozen fragments.
    FlowRow(
        modifier.clip(RoundedCornerShape(t.cornerSmall)).background(t.overlayScrim).padding(horizontal = 10.dp, vertical = 6.dp)
            .clearAndSetSemantics { contentDescription = "Camera readout: " + items.joinToString(", ") { (k, v) -> "$k $v" } },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items.forEach { (k, v) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
                    modifier = Modifier.padding(end = 3.dp))
                Text(v, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }
    }
}
