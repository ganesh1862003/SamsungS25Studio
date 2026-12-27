package com.s25studio.camera.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.s25studio.camera.ui.components.SecondaryButton
import com.s25studio.camera.processing.AiStatus
import com.s25studio.camera.ui.EditorUiState
import com.s25studio.camera.ui.EditorViewModel
import com.s25studio.engine.imaging.PhotoCoach

/** The AI coach: advice on the open photo, one-tap suggestions, and edits asked for in plain words. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachPanel(ui: EditorUiState, vm: EditorViewModel) {
    val c = ui.coach
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.checkCoach() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val st = c.status) {
            null -> Small("Checking whether Gemini Nano works on this phone…")
            is AiStatus.Unavailable -> {
                Small(st.reason, error = true)
                SecondaryButton(onClick = vm::checkCoach) { Text("Check again") }
            }
            AiStatus.NeedsDownload -> {
                Small("Your phone supports Gemini Nano, but Android has to download it once. That needs the internet; after that the coach works offline. " +
                    "Android does the download, and your photos are not sent anywhere.")
                Button(onClick = vm::downloadCoach) { Text("Download Gemini Nano") }
            }
            AiStatus.Downloading -> Small("Android is downloading Gemini Nano…" + (c.downloadedMb?.let { " $it MB so far." } ?: ""), live = true)
            AiStatus.Ready -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::coachPhoto, enabled = c.busy == null) { Text(if (c.advice == null) "Coach this photo" else "Coach again") }
                    SecondaryButton(onClick = { asking = true }, enabled = c.busy == null) { Text("Ask for an edit") }
                }
                c.busy?.let { Small(it, live = true) }
            }
        }
        c.error?.let { Small(it, error = true, live = true) }

        c.advice?.let { a ->
            a.good?.let { Heading("What works"); Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (a.tips.isNotEmpty()) {
                Heading("Next time")
                a.tips.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            if (a.edits.isNotEmpty()) {
                Heading("Edits to try")
                a.edits.forEachIndexed { i, e ->
                    val applied = ui.coachApplied(i)
                    SecondaryButton(onClick = { vm.applyCoachEdit(i) }, enabled = !applied && c.busy == null,
                        modifier = Modifier.semantics { contentDescription = if (applied) "${e.label}, applied" else "Apply ${e.label}" }) {
                        Text(if (applied) "${e.label} (applied)" else e.label)
                    }
                    if (e.why.isNotEmpty()) Small(e.why)
                }
            }
        }
        if (c.status == AiStatus.Ready) Small("The coach is AI and can be wrong." +
            (c.model?.takeIf { it.isNotBlank() }?.let { " Model: $it." } ?: "") + (c.seconds?.let { " Last answer took %.1f s.".format(it) } ?: ""))
    }

    if (asking) AskDialog(onDismiss = { asking = false }) { asking = false; vm.askForEdit(it) }
}

@Composable
private fun AskDialog(onDismiss: () -> Unit, onAsk: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Ask for an edit") },
        text = {
            Column {
                Text("For example: “make the sky warmer”, “blur the background a bit” or “black and white with strong contrast”.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it.take(PhotoCoach.MAX_REQUEST) }, label = { Text("Your edit") }, maxLines = 3, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onAsk(text) }, enabled = text.isNotBlank()) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp).semantics { heading() })

@Composable
private fun Small(text: String, error: Boolean = false, live: Boolean = false) = Text(text, style = MaterialTheme.typography.bodySmall,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
