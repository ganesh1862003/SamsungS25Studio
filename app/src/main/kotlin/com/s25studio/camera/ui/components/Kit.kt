package com.s25studio.camera.ui.components

import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Screen and sheet titles, marked as headings so TalkBack users can jump between them. */
@Composable
fun ScreenTitle(text: String) = Text(text, Modifier.semantics { heading() })

@Composable
fun SheetTitle(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)

/** Small heading over a row of chips or sliders. */
@Composable
fun SubHeading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge)

/** TalkBack reads the text aloud when it appears or changes, for messages that come and go by themselves. */
fun Modifier.announced(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/** How long a passing message stays: [millis], or longer if the user asked Android for more time to read (Settings > Accessibility). */
@Composable
fun readingTime(millis: Long): Long =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(millis, containsIcons = false, containsText = true, containsControls = false) ?: millis

/**
 * The app's only chip: a borderless capsule that inverts when selected, so the choice is clear
 * without colour. By default one of a group (TalkBack: "radio button"); pass [Role.Checkbox] for one
 * that switches on and off by itself. For a chip that only does something, use [ActionChip].
 */
@Composable
fun StudioChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, role: Role = Role.RadioButton, leadingIcon: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    FilterChip(selected = selected, onClick = onClick, label = label, modifier = modifier.semantics { this.role = role }, enabled = enabled, leadingIcon = leadingIcon,
        shape = RoundedCornerShape(50), border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = c.surfaceContainerHighest, labelColor = c.onSurface, iconColor = c.onSurface,
            selectedContainerColor = c.onSurface, selectedLabelColor = c.surface, selectedLeadingIconColor = c.surface))
}

/** Looks like [StudioChip], but is a plain button: it applies something and has no selected state to announce. */
@Composable
fun ActionChip(onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    AssistChip(onClick = onClick, label = label, modifier = modifier, shape = RoundedCornerShape(50), border = null,
        colors = AssistChipDefaults.assistChipColors(containerColor = c.surfaceContainerHighest, labelColor = c.onSurface))
}

/** Second-choice action next to a filled button: tonal, no outline. */
@Composable
fun SecondaryButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    FilledTonalButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)

/** Rows that belong together on one soft card, under a small heading. Spacing separates groups, not lines. */
@Composable
fun GroupCard(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = 20.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(vertical = 4.dp), content = content)
    }
}

/** One switch per row: TalkBack reads "<label>, switch, on" and the whole row is the target. */
@Composable
fun SwitchRow(label: String, value: Boolean, modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = value, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically) {
        RowText(label, summary, enabled, Modifier.weight(1f).padding(end = 16.dp))
        Switch(value, onCheckedChange = null, enabled = enabled)
    }
}

/** A row's name and, under it, one sentence or its current value. */
@Composable
fun RowText(label: String, summary: String?, enabled: Boolean = true, modifier: Modifier = Modifier) = Column(modifier.padding(vertical = 10.dp)) {
    val alpha = if (enabled) 1f else 0.38f
    Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
    if (summary != null) Text(summary, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
}

/** What an empty screen shows: an icon, one line, one sentence, and the action that fills it. */
@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    // Scrolls so nothing is cut off at large font sizes in landscape.
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action()
    }
}
