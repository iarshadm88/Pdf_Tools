package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.screens.PdfReadingMode
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlin.math.roundToInt

@Composable
internal fun Explanation(text: String) =
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted)

@Composable
internal fun GoToPageDialog(page: Int, pageCount: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var input by remember { mutableStateOf("$page") }
    val chosen = (PageRanges.parse(input, pageCount) as? PageRanges.Result.Pages)?.pages?.singleOrNull()
    LightboxDialog(
        stringResource(R.string.pdf_go_to_page), onDismiss,
        stringResource(R.string.action_go), { chosen?.let(onGo) },
        stringResource(R.string.action_cancel), confirmEnabled = chosen != null
    ) {
        OutlinedTextField(
            input, { input = it.take(7) },
            label = { Text(stringResource(R.string.pdf_enter_page_number_range, pageCount)) },
            isError = input.isNotBlank() && chosen == null, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { chosen?.let(onGo) }),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Moving pages by number: for far away, and without dragging. */
@Composable
internal fun MovePagesDialog(pages: Set<Int>, pageCount: Int, onMove: (Int) -> Unit, onDismiss: () -> Unit) {
    val last = pageCount - pages.size + 1
    var input by remember { mutableStateOf("${(pages.minOrNull() ?: 0) + 1}") }
    val chosen = input.trim().toIntOrNull()?.takeIf { it in 1..last }
    val names = PageRanges.format(pages.map { it + 1 })
    LightboxDialog(
        pluralStringResource(R.plurals.viewer_move_title, pages.size, names), onDismiss,
        stringResource(R.string.viewer_move), { chosen?.let(onMove) },
        stringResource(R.string.action_cancel), confirmEnabled = chosen != null
    ) {
        OutlinedTextField(
            input, { input = it.take(7) },
            label = { Text(stringResource(R.string.viewer_move_to, last)) },
            supportingText = if (pages.size > 1) ({ Text(stringResource(R.string.viewer_move_first)) }) else null,
            isError = input.isNotBlank() && chosen == null, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { chosen?.let(onMove) }),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun PasswordDialog(isError: Boolean, onOpen: (String) -> Unit, onCancel: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    LightboxDialog(
        stringResource(R.string.pdf_password_required), onCancel,
        stringResource(R.string.action_open), { onOpen(password) },
        stringResource(R.string.action_cancel), confirmEnabled = password.isNotEmpty()
    ) {
        Explanation(stringResource(R.string.viewer_password_explanation))
        OutlinedTextField(
            password, { password = it },
            label = { Text(stringResource(R.string.label_password)) },
            isError = isError,
            supportingText = if (isError) ({ Text(stringResource(R.string.pdf_password_incorrect_retry)) }) else null,
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton({ visible = !visible }) {
                    Text(stringResource(if (visible) R.string.viewer_hide else R.string.viewer_show))
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (password.isNotEmpty()) onOpen(password) }),
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
internal fun ReadingModeDialog(
    mode: PdfReadingMode, onMode: (PdfReadingMode) -> Unit, tint: PageTint, onTint: (PageTint) -> Unit, onDismiss: () -> Unit
) {
    LightboxDialog(
        stringResource(R.string.viewer_reading_mode), onDismiss, stringResource(R.string.action_close), onDismiss
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.viewer_page_colour), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                PageTint.entries.forEach { TintChoice(it, it == tint, { onTint(it) }, Modifier.weight(1f)) }
            }
            Explanation(stringResource(R.string.viewer_page_colour_note))
            Text(stringResource(R.string.viewer_page_order), style = MaterialTheme.typography.titleSmall)
            Column {
                PdfReadingMode.entries.forEach { ChoiceRow(stringResource(it.titleRes), it == mode, { onMode(it) }) }
            }
        }
    }
}

private val INKS = listOf(
    Color(0xFFFFEE00) to R.string.color_yellow,
    Color(0xFF00E676) to R.string.color_green,
    Color(0xFF00E5FF) to R.string.color_cyan,
    Color(0xFFFF4081) to R.string.color_pink,
    Color(0xFFFF9100) to R.string.viewer_color_orange,
    Color(0xFFFF1744) to R.string.color_red,
    Color(0xFF2979FF) to R.string.color_blue,
    Color(0xFFAA00FF) to R.string.viewer_color_purple,
    Color.White to R.string.viewer_color_white,
    Color.Black to R.string.color_black
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InkDialog(color: Color, onColor: (Color) -> Unit, onDismiss: () -> Unit) {
    var other by remember { mutableStateOf(false) }
    LightboxDialog(
        stringResource(R.string.pdf_select_color), onDismiss, stringResource(R.string.action_close), onDismiss
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            INKS.forEach { (ink, name) ->
                val label = stringResource(name)
                val on = ink == color
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(ink)
                        .border(if (on) 3.dp else 1.dp, if (on) Lightbox.colors.accentLine else Lightbox.colors.outline, CircleShape)
                        .clickable(role = Role.RadioButton) { onColor(ink) }
                        .semantics { contentDescription = label; selected = on },
                    contentAlignment = Alignment.Center
                ) {
                    if (on) Icon(LightboxIcons.Check, null, tint = if (ink.luminance() > 0.4f) Color.Black else Color.White)
                }
            }
        }
        PillButton(LightboxIcons.Plus, stringResource(R.string.colour_other), { other = true }, Modifier.padding(top = 12.dp).fillMaxWidth())
    }
    if (other) com.yourname.pdftoolkit.ui.components.ColourDialog(color.toArgb(), { onColor(Color(it or -0x1000000)) }) { other = false }
}

/** Smaller and larger. A slider inside a dialog never comes to rest, and this is easier to hit. */
@Composable
private fun Stepper(text: String, value: Float, step: Float, range: ClosedFloatingPointRange<Float>, onValue: (Float) -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically
) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
    LightboxIconButton(
        LightboxIcons.Minus, stringResource(R.string.viewer_smaller), { onValue((value - step).coerceIn(range)) },
        enabled = value > range.start
    )
    LightboxIconButton(
        LightboxIcons.Plus, stringResource(R.string.viewer_larger), { onValue((value + step).coerceIn(range)) },
        enabled = value < range.endInclusive
    )
}

/** Which stamp, and how large. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampDialog(
    current: String?, initialSize: Float, onConfirm: (String, Color, Float) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit
) {
    var chosen by remember { mutableStateOf(STAMPS.firstOrNull { it.first == current } ?: STAMPS.first()) }
    var size by remember { mutableFloatStateOf(initialSize) }
    LightboxDialog(
        stringResource(R.string.viewer_tool_stamp), onDismiss, stringResource(R.string.action_done),
        { onConfirm(chosen.first, chosen.second, size) }, stringResource(R.string.action_cancel),
        extraText = onDelete?.let { stringResource(R.string.viewer_remove) }, onExtra = { onDelete?.invoke() }
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            STAMPS.forEach { stamp ->
                val on = stamp == chosen
                Box(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White)
                        .border(if (on) 3.dp else 1.dp, if (on) Lightbox.colors.accentLine else Lightbox.colors.outline, RoundedCornerShape(12.dp))
                        .clickable(role = Role.RadioButton) { chosen = stamp }
                        .semantics { selected = on }
                        .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) { Text(stamp.first, style = MaterialTheme.typography.labelLarge, color = stamp.second) }
            }
        }
        Stepper(stringResource(R.string.viewer_stamp_size, size.roundToInt()), size, 4f, 12f..64f) { size = it }
    }
}

/** Used for notes and for text typed onto the page. [size] is null for notes. */
@Composable
internal fun WriteDialog(
    title: String,
    initial: String,
    hint: String,
    confirm: String,
    initialSize: Float?,
    onConfirm: (String, Float) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    var size by remember { mutableFloatStateOf(initialSize ?: 16f) }
    LightboxDialog(
        title, onDismiss, confirm, { onConfirm(text.trim(), size) },
        stringResource(R.string.action_cancel),
        extraText = onDelete?.let { stringResource(R.string.action_delete) }, onExtra = { onDelete?.invoke() },
        confirmEnabled = text.isNotBlank()
    ) {
        OutlinedTextField(
            text, { text = it }, placeholder = { Text(hint) }, maxLines = 5,
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        )
        if (initialSize != null) {
            Stepper(stringResource(R.string.viewer_text_size, size.roundToInt()), size, 2f, 8f..48f) { size = it }
        }
    }
}

/** Something is being written; the page waits. */
@Composable
internal fun BoxScope.BusyLayer(text: String, progress: Float?) {
    Box(
        Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.5f)).clickable(enabled = true, onClick = {}),
        contentAlignment = Alignment.Center
    ) {
        FloatingSurface(Modifier.padding(32.dp).widthIn(max = 360.dp), RoundedCornerShape(30.dp)) {
            Column(Modifier.padding(28.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(text, style = MaterialTheme.typography.titleMedium)
                val track = Lightbox.colors.outline.copy(alpha = 0.3f)
                val line = Modifier.fillMaxWidth().clip(CircleShape)
                if (progress != null) LinearProgressIndicator(progress, line, Lightbox.colors.accentLine, track)
                else LinearProgressIndicator(line, Lightbox.colors.accentLine, track)
            }
        }
    }
}

/** A small sheet in the colour it stands for. */
@Composable
private fun TintChoice(tint: PageTint, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(4.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
) {
    val (r, g, b) = tint.shown(0f, 0f, 0f)
    Box(
        Modifier.fillMaxWidth().height(60.dp).background(tint.paper, RoundedCornerShape(12.dp)).border(
            if (selected) 3.dp else 1.dp, if (selected) Lightbox.colors.accentLine else Lightbox.colors.outline, RoundedCornerShape(12.dp)
        ),
        Alignment.Center
    ) { Text("Aa", style = MaterialTheme.typography.titleLarge, color = Color(r, g, b)) }
    Text(stringResource(tint.titleRes), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
}

/** What a font file is to be used for. [kept] if it is already in use. */
@Composable
internal fun OwnFontDialog(
    font: FontFile, wanted: FontLook, kept: Boolean, everywhereNow: Boolean,
    onUse: (everywhere: Boolean) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit
) {
    val choice = !wanted.isStored && wanted.canStore
    var everywhere by remember { mutableStateOf(everywhereNow) }
    LightboxDialog(
        font.name, onDismiss, stringResource(R.string.viewer_font_use), { onUse(choice && everywhere) }, stringResource(R.string.action_cancel),
        extraText = if (kept) stringResource(R.string.viewer_font_remove) else null, onExtra = onRemove
    ) {
        val name = FontNames.shown(wanted.name)
        if (!font.isCalled(wanted.name)) Explanation(stringResource(R.string.viewer_font_other, name, font.name))
        if (choice) {
            com.yourname.pdftoolkit.ui.components.ChoiceWithNote(
                stringResource(R.string.viewer_font_all), stringResource(R.string.viewer_font_all_note, name), everywhere
            ) { everywhere = true }
            com.yourname.pdftoolkit.ui.components.ChoiceWithNote(
                stringResource(R.string.viewer_font_typed), stringResource(R.string.viewer_font_typed_note), !everywhere
            ) { everywhere = false }
        } else Explanation(stringResource(R.string.viewer_font_letters_note))
    }
}

/** What tools did to the PDF, each with a way back to before it. */
@Composable
internal fun AppliedList(applied: List<String>, unsaved: Boolean, onUndo: (Int) -> Unit) = Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
    applied.forEachIndexed { index, what ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("${index + 1}", Modifier.widthIn(min = 20.dp), style = MaterialTheme.typography.bodyLarge, color = Lightbox.colors.muted)
            Text(what, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            val words = stringResource(R.string.applied_undo, what)
            QuietButton(stringResource(R.string.pdf_undo), { onUndo(index) }, Modifier.semantics { contentDescription = words })
        }
    }
    Text(
        stringResource(if (unsaved) R.string.applied_note else R.string.applied_note_saved), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted,
        modifier = Modifier.padding(top = 10.dp)
    )
}
