package com.s25studio.camera.ui.screens

import com.s25studio.camera.ui.theme.scaledAppBarHeight
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.s25studio.camera.data.AppSettings
import com.s25studio.camera.ui.SettingsViewModel
import com.s25studio.core.model.LookId
import com.s25studio.engine.color.Lut3D
import com.s25studio.engine.color.SignatureLooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.pow

/**
 * Looks: the four signature looks applied to a built-in reference chart (skin tones, primaries,
 * foliage, sky and a neutral ramp) so the user can judge each look on known colours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LooksScreen(settings: AppSettings, vm: SettingsViewModel, onUseInCamera: (LookId, Float) -> Unit) {
    var selected by remember { mutableStateOf(if (settings.defaultLook == LookId.NONE) LookId.NAT else settings.defaultLook) }
    var intensity by remember { mutableFloatStateOf(settings.defaultLookIntensity) }
    val chart = remember { referenceChart(480, 300) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(selected, intensity) {
        preview = withContext(Dispatchers.Default) {
            val px = IntArray(chart.width * chart.height).also { chart.getPixels(it, 0, chart.width, 0, 0, chart.width, chart.height) }
            Lut3D.bake(SignatureLooks.gradeAt(selected, intensity), 17).applyArgb(px)
            Bitmap.createBitmap(px, chart.width, chart.height, Bitmap.Config.ARGB_8888)
        }
    }
    val cubeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri?.let { vm.exportCube(it, selected, intensity) }
    }

    Scaffold(topBar = { TopAppBar(expandedHeight = scaledAppBarHeight(), title = { Text("Signature looks") }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Original", style = MaterialTheme.typography.labelMedium)
                    Image(chart.asImageBitmap(), "Reference chart, original", Modifier.fillMaxWidth().aspectRatio(1.6f).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
                }
                Column(Modifier.weight(1f)) {
                    Text("${selected.title} ${(intensity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    preview?.let { Image(it.asImageBitmap(), "Reference chart with ${selected.title}", Modifier.fillMaxWidth().aspectRatio(1.6f).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop) }
                }
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) { LookId.entries.filter { it != LookId.NONE }.forEach { id ->
                val def = SignatureLooks.of(id)
                Card(Modifier.fillMaxWidth().selectable(selected = id == selected, role = Role.RadioButton) { selected = id }
                    .then(if (id == selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large) else Modifier)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("${id.code} · ${id.title}", style = MaterialTheme.typography.titleMedium)
                        Text(def.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } }
            LabeledSlider("Intensity", intensity, 0f..1.5f, { "${(it * 100).toInt()}%" }) { intensity = it }
            Text("Looks are applied in a perceptual colour pipeline with skin-tone protection. Above 100% the look is extrapolated.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onUseInCamera(selected, intensity) }) { Text("Use in camera") }
                OutlinedButton(onClick = { vm.update { it.copy(defaultLook = selected, defaultLookIntensity = intensity) } }) { Text("Set as default") }
            }
            OutlinedButton(onClick = { cubeLauncher.launch("S25_${selected.code}_${(intensity * 100).toInt()}.cube") }) { Text("Export as .cube LUT") }
            if (settings.defaultLook != LookId.NONE) Text("Current default: ${settings.defaultLook.title} ${(settings.defaultLookIntensity * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Procedural reference chart: top row of patches, a hue sweep and a neutral ramp. */
private fun referenceChart(w: Int, h: Int): Bitmap {
    val patches = intArrayOf(
        0xFF73523F.toInt(), 0xFFC29682.toInt(), 0xFFE0B8A0.toInt(), 0xFF8D5A3B.toInt(), // skin tones
        0xFF5E7A9E.toInt(), 0xFF587A35.toInt(), 0xFFD27F2C.toInt(), 0xFF9E2B2F.toInt(), // sky, foliage, orange, red
    )
    val px = IntArray(w * h)
    val rowH = h / 3
    for (y in 0 until h) for (x in 0 until w) {
        px[y * w + x] = when {
            y < rowH -> patches[(x * patches.size / w).coerceAtMost(patches.size - 1)]
            y < 2 * rowH -> {
                val hue = x.toFloat() / w * 360f
                val v = 1f - (y - rowH).toFloat() / rowH * 0.6f
                hsvToArgb(hue, 0.75f, v)
            }
            else -> {
                val t = x.toFloat() / (w - 1)
                val g = (255f * t.pow(1f / 2.2f)).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (g shl 16) or (g shl 8) or g
            }
        }
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

private fun hsvToArgb(h: Float, s: Float, v: Float): Int = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
