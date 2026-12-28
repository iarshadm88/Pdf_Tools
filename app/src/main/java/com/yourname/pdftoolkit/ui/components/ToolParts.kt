package com.yourname.pdftoolkit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.LightboxIconButton
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.QuietButton
import com.yourname.pdftoolkit.ui.theme.Lightbox

/**
 * The frame of a tool: its name, what can be set, and the one main action below, always in reach.
 *
 * @param preview stays in sight above the settings where the screen is tall enough.
 */
@Composable
fun ToolPage(
    title: String,
    onBack: () -> Unit,
    preview: (@Composable (Modifier) -> Unit)? = null,
    previewHeight: androidx.compose.ui.unit.Dp = 260.dp,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) = CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
    val pinned = LocalConfiguration.current.screenHeightDp >= 620
    Column(
        Modifier.fillMaxSize().background(Lightbox.colors.ground).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToolTopBar(title, onBack)
        if (preview != null && pinned) preview(Modifier.fillMaxWidth().height(previewHeight).padding(horizontal = 16.dp, vertical = 8.dp))
        Column(
            Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (preview != null && !pinned) preview(Modifier.fillMaxWidth().height(240.dp))
            content()
        }
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom
        )
    }
}

/** Settings that belong together. */
@Composable
fun ToolCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Lightbox.colors.surface, RoundedCornerShape(26.dp)).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
) {
    if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
    content()
}

/** The PDF a tool works on, and the way to another one. */
@Composable
fun ToolFile(name: String, detail: String?, onChange: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(Lightbox.colors.surface, RoundedCornerShape(26.dp))
        .heightIn(min = 64.dp).padding(start = 18.dp, end = 8.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Icon(LightboxIcons.Document, null)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
    QuietButton(stringResource(R.string.action_change), onChange)
}

/** One choice out of several short ones, on as many lines as they need. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoicePills(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) = FlowRow(
    modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    options.forEach { (value, label) ->
        val on = value == selected
        Box(
            Modifier.padding(bottom = 8.dp).clip(CircleShape)
                .background(if (on) Lightbox.colors.ink else Lightbox.colors.ground)
                .selectable(on, role = Role.RadioButton) { onSelect(value) }
                .heightIn(min = 48.dp).padding(horizontal = 18.dp),
            Alignment.Center
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) Lightbox.colors.surface else Lightbox.colors.ink)
        }
    }
}

/** A choice that needs a sentence. */
@Composable
fun ChoiceWithNote(title: String, note: String, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .border(2.dp, if (selected) Lightbox.colors.accentLine else Lightbox.colors.ground, RoundedCornerShape(18.dp))
        .selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    RadioButton(
        selected, null,
        colors = RadioButtonDefaults.colors(selectedColor = Lightbox.colors.accentLine, unselectedColor = Lightbox.colors.outline)
    )
    Column(Modifier.weight(1f).padding(start = 14.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(note, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
}

/** A slider that says what it sets and where it stands. */
@Composable
fun ToolSlider(
    label: String, shown: String, value: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit,
    steps: Int = 0, ends: Pair<String, String>? = null
) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(shown, style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
    }
    Slider(
        value, onValue, Modifier.semantics { contentDescription = label }, valueRange = range, steps = steps,
        colors = SliderDefaults.colors(
            thumbColor = Lightbox.colors.accentLine, activeTrackColor = Lightbox.colors.accentLine,
            inactiveTrackColor = Lightbox.colors.outline.copy(alpha = 0.3f)
        )
    )
    if (ends != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(ends.first, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
        Text(ends.second, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
}

@Composable
fun ToolSwitch(text: String, on: Boolean, note: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(text, style = MaterialTheme.typography.titleSmall)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
    }
    Switch(on, null, Modifier.padding(start = 12.dp))
}

/** A sentence that explains, or says what went wrong. */
@Composable
fun ToolNote(text: String, wrong: Boolean = false) = Row(
    Modifier.fillMaxWidth().background(Lightbox.colors.surface, RoundedCornerShape(22.dp)).padding(16.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    Icon(LightboxIcons.Info, null, tint = if (wrong) Lightbox.colors.danger else Lightbox.colors.muted)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (wrong) Lightbox.colors.danger else Lightbox.colors.ink)
}

/** A number changed one at a time. */
@Composable
fun ToolStepper(label: String, value: Int, range: IntRange, onValue: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    LightboxIconButton(LightboxIcons.Minus, stringResource(R.string.tool_less), { onValue(value - 1) }, enabled = value > range.first)
    Text("$value", style = MaterialTheme.typography.titleMedium)
    LightboxIconButton(LightboxIcons.Plus, stringResource(R.string.tool_more), { onValue(value + 1) }, enabled = value < range.last)
}
