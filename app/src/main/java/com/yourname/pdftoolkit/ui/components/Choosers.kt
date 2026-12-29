package com.yourname.pdftoolkit.ui.components

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.LightboxDialog
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.PillButton
import com.yourname.pdftoolkit.ui.picker.PickFile
import com.yourname.pdftoolkit.ui.theme.Lightbox
import com.yourname.pdftoolkit.ui.viewer.FontFile
import com.yourname.pdftoolkit.ui.viewer.LetterFont
import com.yourname.pdftoolkit.ui.viewer.LetterFonts
import com.yourname.pdftoolkit.util.safeLaunch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// region Colours

private val INKS = listOf(
    0x000000 to R.string.color_black, 0x5F6368 to R.string.edge_grey, 0x1B3FE0 to R.string.edge_blue, 0xB3261E to R.string.edge_red, 0x1E7B34 to R.string.edge_green
)

private fun solid(color: Int) = Color(0xFF000000 or (color and 0xFFFFFF).toLong())

/** Reads "#1B3FE0", "1b3fe0" and "#13e". Null if it is not a colour. */
internal fun colourOf(code: String): Int? {
    val plain = code.trim().removePrefix("#")
    if (plain.any { it.digitToIntOrNull(16) == null }) return null
    return when (plain.length) { 6 -> plain.toInt(16); 3 -> plain.map { "$it$it" }.joinToString("").toInt(16); else -> null }
}

internal fun codeOf(color: Int) = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

/** The colours that were chosen in the picker, the last one first. */
private object LastColours {
    private fun store(context: Context) = context.getSharedPreferences("colours", Context.MODE_PRIVATE)
    fun of(context: Context) = store(context).getString("last", "").orEmpty().split(' ').mapNotNull(::colourOf)
    fun add(context: Context, color: Int) = store(context).edit().putString("last", (listOf(color and 0xFFFFFF) + of(context)).distinct().take(6).joinToString(" ", transform = ::codeOf)).apply()
}

/** A few usual colours, and every other one behind the last dot. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColourRow(color: Int, onColor: (Int) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val now = color and 0xFFFFFF
    val isOwn = INKS.none { it.first == now }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        INKS.forEach { (ink, label) -> ColourDot(stringResource(label), ink, ink == now) { onColor(ink) } }
        val other = stringResource(R.string.colour_other)
        Box(
            Modifier.size(48.dp).clip(CircleShape).selectable(isOwn, role = Role.RadioButton) { picking = true }.semantics { contentDescription = other }
                .border(if (isOwn) 3.dp else 0.dp, if (isOwn) Lightbox.colors.accentLine else Color.Transparent, CircleShape).padding(7.dp).clip(CircleShape)
                .drawBehind { if (isOwn) drawCircle(solid(now)) else drawCircle(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.85f, 0.95f) })) }.border(1.dp, Lightbox.colors.outline, CircleShape),
            Alignment.Center
        ) { Icon(if (isOwn) LightboxIcons.Check else LightboxIcons.Plus, null, Modifier.size(18.dp), tint = if (isOwn && solid(now).luminance() > 0.5f) Color.Black else Color.White) }
    }
    if (picking) ColourDialog(now, onColor) { picking = false }
}

@Composable
private fun ColourDot(label: String, ink: Int, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label }
        .border(if (on) 3.dp else 0.dp, if (on) Lightbox.colors.accentLine else Color.Transparent, CircleShape).padding(7.dp)
        .background(solid(ink), CircleShape).border(1.dp, Lightbox.colors.outline, CircleShape),
    Alignment.Center
) { if (on) Icon(LightboxIcons.Check, null, tint = if (solid(ink).luminance() > 0.5f) Color.Black else Color.White, modifier = Modifier.size(18.dp)) }

/** Any colour: by touch, by its code, or one that was used before. */
@Composable
fun ColourDialog(first: Int, onColor: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Null while the code is not a colour.
    var chosen by remember { mutableStateOf<Int?>(first) }
    LightboxDialog(
        stringResource(R.string.colour_title), onDismiss, stringResource(R.string.colour_use), { chosen?.let { LastColours.add(context, it); onColor(it) }; onDismiss() },
        stringResource(R.string.action_cancel), confirmEnabled = chosen != null
    ) { Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { ColourPicker(first) { chosen = it } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColourPicker(first: Int, onChosen: (Int?) -> Unit) {
    val context = LocalContext.current
    // Kept as it was set: black and grey have no hue of their own to go back to.
    var hsv by remember { mutableStateOf(FloatArray(3).also { android.graphics.Color.colorToHSV(first or -0x1000000, it) }) }
    var code by remember { mutableStateOf(codeOf(first)) }
    val color = android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
    fun set(next: FloatArray) { hsv = next; code = codeOf(android.graphics.Color.HSVToColor(next)) }
    fun take(made: Int) { hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(made or -0x1000000, it) } }
    val last = remember { LastColours.of(context) }
    val tell by rememberUpdatedState(onChosen)
    LaunchedEffect(code) { tell(colourOf(code)) }
    Column {
        val field = stringResource(R.string.colour_strength)
        Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(14.dp)).semantics { contentDescription = field }.dragIn { x, y -> set(floatArrayOf(hsv[0], x, 1f - y)) }.drawBehind {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hsv[0].coerceIn(0f, 359.9f), 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            knob(Offset(hsv[1] * size.width, (1f - hsv[2]) * size.height), 11.dp.toPx())
        })
        Spacer(Modifier.height(14.dp))
        val hue = stringResource(R.string.colour_hue)
        Box(Modifier.fillMaxWidth().height(32.dp).clip(CircleShape).semantics { contentDescription = hue }.dragIn { x, _ -> set(floatArrayOf((x * 360f).coerceAtMost(359.9f), hsv[1], hsv[2])) }.drawBehind {
            drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(minOf(it * 60f, 359.9f), 1f, 1f) }))
            knob(Offset((hsv[0] / 360f * size.width).coerceIn(16.dp.toPx(), size.width - 16.dp.toPx()), size.height / 2), 11.dp.toPx())
        })
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(solid(color), RoundedCornerShape(14.dp)).border(1.dp, Lightbox.colors.outline, RoundedCornerShape(14.dp)))
            OutlinedTextField(
                code, { typed -> code = typed.take(7); colourOf(code)?.let(::take) }, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(R.string.colour_code)) }, isError = colourOf(code) == null,
                shape = RoundedCornerShape(16.dp), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(KeyboardCapitalization.Characters, autoCorrect = false)
            )
        }
        if (last.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow { last.forEach { ink -> ColourDot(codeOf(ink), ink, ink == color) { code = codeOf(ink); take(ink) } } }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.knob(at: Offset, radius: Float) {
    drawCircle(Color.Black, radius, at, style = Stroke(radius * 0.42f))
    drawCircle(Color.White, radius, at, style = Stroke(radius * 0.22f))
}

/** Follows a finger from the first touch, as shares of this place. Nothing around it scrolls meanwhile. */
private fun Modifier.dragIn(onMove: (Float, Float) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        fun tell(at: Offset) = onMove((at.x / size.width).coerceIn(0f, 1f), (at.y / size.height).coerceIn(0f, 1f))
        val down = awaitFirstDown()
        down.consume()
        tell(down.position)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            tell(change.position)
            change.consume()
            if (!change.pressed) break
        }
    }
}

// endregion

// region Fonts

/** Which font: the plain one, one that comes with Folix, or a file. Null is the plain one. */
@Composable
fun FontRow(font: LetterFont?, onFont: (LetterFont?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val plain = stringResource(R.string.font_plain)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Lightbox.colors.ground).clickable(role = Role.Button) { choosing = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.font_title), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted)
            Text(font?.name ?: plain, style = MaterialTheme.typography.titleSmall, fontFamily = rememberFamily(font))
        }
        Text(stringResource(R.string.font_change), style = MaterialTheme.typography.labelLarge, color = Lightbox.colors.accentLine)
    }
    if (choosing) FontDialog(font, onFont) { choosing = false }
}

@Composable
private fun rememberFamily(font: LetterFont?): FontFamily? = remember(font) { font?.let { runCatching { FontFamily(it.typeface(false)) }.getOrNull() } }

@Composable
private fun FontDialog(now: LetterFont?, onFont: (LetterFont?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fonts by produceState<Pair<List<LetterFont>, List<LetterFont>>?>(null) { value = withContext(Dispatchers.IO) { LetterFonts.chosen(context) to LetterFonts.own(context) } }
    val picker = rememberLauncherForActivityResult(PickFile()) { uri ->
        if (uri != null) scope.launch {
            try {
                onFont(LetterFonts.keep(context, uri))
                onDismiss()
            } catch (e: FontFile.CannotUse) {
                Toast.makeText(
                    context,
                    when (e.problem) {
                        FontFile.Problem.UNREADABLE -> R.string.viewer_font_unreadable
                        FontFile.Problem.COLLECTION -> R.string.viewer_font_collection
                        FontFile.Problem.OUTLINES -> R.string.viewer_font_outlines
                        FontFile.Problem.FORBIDDEN -> R.string.viewer_font_forbidden
                    },
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    LightboxDialog(stringResource(R.string.font_title), onDismiss, stringResource(R.string.action_close), onDismiss) {
        FontList(now, fonts, { picker.safeLaunch(arrayOf("*/*"), context) }) { onFont(it); onDismiss() }
    }
}

/** @param fonts those that were chosen before, and those that come with Folix */
@Composable
internal fun FontList(now: LetterFont?, fonts: Pair<List<LetterFont>, List<LetterFont>>?, onFile: () -> Unit, onFont: (LetterFont?) -> Unit) {
    val context = LocalContext.current
    var words by remember { mutableStateOf("") }
    Column {
        PillButton(LightboxIcons.Plus, stringResource(R.string.font_own), onFile, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.font_search)) }, shape = RoundedCornerShape(16.dp))
        Spacer(Modifier.height(6.dp))
        val (files, own) = fonts ?: (emptyList<LetterFont>() to emptyList())
        fun fits(name: String) = words.isBlank() || name.contains(words.trim(), ignoreCase = true)
        val plain = stringResource(R.string.font_plain)
        val alike = stringResource(R.string.font_alike)
        // A title is a text, and the plain font is null.
        val rows: List<Any?> = buildList {
            if (fits(plain)) add(null)
            files.filter { fits(it.name) }.let { if (it.isNotEmpty()) { add(context.getString(R.string.font_files)); addAll(it) } }
            own.filter { fits(it.name) }.let { if (it.isNotEmpty()) { add(alike); addAll(it) } }
        }
        // A lazy list inside a dialog never comes to rest. There are few enough for a plain one.
        val state = rememberScrollState()
        val families = remember { mutableStateMapOf<String, FontFamily>() }
        LaunchedEffect(fonts) { (files + own).forEach { font -> withContext(Dispatchers.IO) { runCatching { FontFamily(font.typeface(false)) }.getOrNull() }?.let { families[font.key] = it } } }
        val high = with(LocalDensity.current) { 48.dp.toPx() }
        LaunchedEffect(fonts) { if (fonts != null) rows.indexOfFirst { it is LetterFont && it == now }.takeIf { it > 2 }?.let { state.scrollTo(((it - 2) * high).toInt()) } }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 300.dp).verticalScroll(state)) {
            rows.forEach { row ->
                if (row is String) Text(row, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = Lightbox.colors.muted)
                else {
                    val font = row as LetterFont?
                    val on = font == now
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(on, role = Role.RadioButton) { onFont(font) }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        Arrangement.spacedBy(12.dp), Alignment.CenterVertically
                    ) {
                        Text(font?.name ?: plain, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontFamily = font?.let { families[it.key] })
                        if (on) Icon(LightboxIcons.Check, null, tint = Lightbox.colors.accentLine)
                    }
                }
            }
        }
    }
}

// endregion
