package folix.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import folix.desk.Desk
import folix.tools.LetterFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A dot like those beside it, for every other colour. It shows the one that was chosen. */
@Composable
fun AnyColour(desk: Desk, color: Int, isOwn: Boolean, /** Tells of every colour on the way, and not only of the last. */ live: Boolean = true, onChoose: (Int) -> Unit) {
    val colours = LocalColours.current
    var open by remember { mutableStateOf(false) }
    Box {
        Hint("Other colours") {
            Box(Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { open = true }.semantics { contentDescription = "Other colours"; selected = isOwn }.drawBehind {
                if (isOwn) drawCircle(colours.accentLine, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                if (isOwn) drawCircle(Color(color or -0x1000000), 10.dp.toPx()) else drawCircle(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360, 0.85f, 0.95f) }), 10.dp.toPx())
                drawCircle(colours.line, 10.dp.toPx(), style = Stroke(1.dp.toPx()))
            })
        }
        if (open) Popover({ open = false; desk.store.change { it.copy(colours = (listOf(color and 0xFFFFFF) + it.colours).distinct().take(8)) } }) { ColourCard(desk, color, live, onChoose) }
    }
}

/** Reads "#1B3FE0", "1b3fe0" and "#13e". Null if it is not a colour. */
internal fun colourOf(code: String): Int? {
    val plain = code.trim().removePrefix("#")
    if (plain.any { it.digitToIntOrNull(16) == null }) return null
    return when (plain.length) { 6 -> plain.toInt(16); 3 -> plain.map { "$it$it" }.joinToString("").toInt(16); else -> null }
}

internal fun codeOf(color: Int) = String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)

@Composable
private fun ColourCard(desk: Desk, first: Int, live: Boolean, onChoose: (Int) -> Unit) = Card(Modifier.width(276.dp), 14.dp) {
    var color by remember { mutableStateOf(first) }
    val choose by rememberUpdatedState(onChoose)
    val colours = LocalColours.current
    // Kept as it was set: black and grey have no hue of their own to go back to.
    var hsv by remember { mutableStateOf(java.awt.Color(color and 0xFFFFFF).let { java.awt.Color.RGBtoHSB(it.red, it.green, it.blue, null) }) }
    var code by remember { mutableStateOf(codeOf(color)) }
    fun set(next: FloatArray) { hsv = next; val made = java.awt.Color.HSBtoRGB(next[0], next[1], next[2]) and 0xFFFFFF; code = codeOf(made); color = made; if (live) choose(made) }
    fun take(made: Int) { hsv = java.awt.Color(made).let { java.awt.Color.RGBtoHSB(it.red, it.green, it.blue, null) }; color = made; choose(made) }
    val done = { if (!live) choose(color) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp)).semantics { contentDescription = "Strength and brightness" }.pullIn(done) { x, y -> set(floatArrayOf(hsv[0], x, 1 - y)) }.drawBehind {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv((hsv[0] * 360).coerceIn(0f, 360f), 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val at = Offset(hsv[1] * size.width, (1 - hsv[2]) * size.height)
            drawCircle(Color.Black, 8.dp.toPx(), at, style = Stroke(3.dp.toPx())); drawCircle(Color.White, 8.dp.toPx(), at, style = Stroke(1.6.dp.toPx()))
        })
        Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(9.dp)).semantics { contentDescription = "Colour" }.pullIn(done) { x, _ -> set(floatArrayOf(x.coerceAtMost(0.999f), hsv[1], hsv[2])) }.drawBehind {
            drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(minOf(it * 60f, 359.9f), 1f, 1f) }))
            val at = Offset((hsv[0] * size.width).coerceIn(9.dp.toPx(), size.width - 9.dp.toPx()), size.height / 2)
            drawCircle(Color.Black, 7.dp.toPx(), at, style = Stroke(3.dp.toPx())); drawCircle(Color.White, 7.dp.toPx(), at, style = Stroke(1.6.dp.toPx()))
        })
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).background(Color(color or -0x1000000), RoundedCornerShape(8.dp)).border(1.dp, colours.line, RoundedCornerShape(8.dp)))
            Field(code, { code = it.take(7); colourOf(it)?.let(::take) }, "Code, like #1B3FE0", Modifier.weight(1f))
        }
        if (colourOf(code) == null) Words("A code has six digits and letters from A to F.", color = colours.muted, lines = 2)
        val last = desk.store.settings.colours
        if (last.isNotEmpty()) Column { Words("Used before", color = colours.muted); Row { last.take(7).forEach { InkDot(codeOf(it), it or -0x1000000, it == color and 0xFFFFFF) { code = codeOf(it); take(it) } } } }
    }
}

/** Choosing a font: the plain one, those that come with Folix, those of this computer, or a file. */
@Composable
internal fun FontChoice(desk: Desk, key: String, onChoose: (String) -> Unit) {
    val colours = LocalColours.current
    var open by remember { mutableStateOf(false) }
    val name by produceState(if (key.isEmpty()) "Helvetica" else "", key) { value = if (key.isEmpty()) "Helvetica" else withContext(Dispatchers.IO) { LetterFonts.find(key)?.name ?: "Not here any more, Helvetica is used" } }
    Box {
        Row(Modifier.fillMaxWidth().border(1.dp, colours.line, RoundedCornerShape(8.dp)).pressable { open = true }.height(38.dp).padding(horizontal = 12.dp).semantics { contentDescription = "Font, $name" }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Sign(LightboxIcons.Text)
            Words(name, Modifier.weight(1f))
            Words("Change", color = colours.accentLine, weight = FontWeight.SemiBold)
        }
        if (open) Popover({ open = false }) { FontCard(desk, key, { onChoose(it) }) { open = false } }
    }
}

@Composable
private fun FontCard(desk: Desk, key: String, onChoose: (String) -> Unit, onClose: () -> Unit) = Card(Modifier.width(300.dp), 10.dp) {
    val colours = LocalColours.current
    var words by remember { mutableStateOf("") }
    val installed by produceState<List<Pair<String, String>>?>(null) { value = withContext(Dispatchers.IO) { LetterFonts.installed.map { it.first to it.second.name } } }
    val files by produceState(emptyList<Pair<String, String>>(), desk.store.settings.fonts) { value = withContext(Dispatchers.IO) { desk.store.settings.fonts.mapNotNull { file -> LetterFonts.find(file)?.let { file to it.name } } } }
    val own = remember { LetterFonts.own.map { it.first to it.second.name } }
    fun List<Pair<String, String>>.fitting() = filter { words.isBlank() || words.trim().lowercase() in it.second.lowercase() }
    // A title has no key.
    val rows = remember(words, installed, files) {
        buildList<Pair<String?, String>> {
            if (words.isBlank() || words.trim().lowercase() in "helvetica") add("" to "Helvetica")
            files.fitting().let { if (it.isNotEmpty()) { add(null to "Your files"); addAll(it) } }
            own.fitting().let { if (it.isNotEmpty()) { add(null to "In Folix, much like"); addAll(it) } }
            installed.orEmpty().fitting().let { if (it.isNotEmpty()) { add(null to "On this computer"); addAll(it) } }
        }
    }
    val state = rememberLazyListState(rows.indexOfFirst { it.first == key }.minus(2).coerceAtLeast(0))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(words, { words = it }, "Search fonts", Modifier.fillMaxWidth(), LightboxIcons.Search)
        Box(Modifier.height(280.dp)) {
            LazyColumn(Modifier.fillMaxSize(), state) {
                items(rows) { (one, name) ->
                    if (one == null) Words(name, Modifier.padding(start = 10.dp, top = 10.dp, bottom = 4.dp), colours.muted, FontWeight.SemiBold)
                    else MenuItem(name, icon = LightboxIcons.Check.takeIf { one == key }) { onChoose(one) }
                }
                if (installed == null) item { Words("Looking for the fonts of this computer…", Modifier.padding(10.dp), colours.muted) }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bars())
        }
        Press("Choose a font file", icon = LightboxIcons.Folder, height = 32.dp) {
            onClose()
            desk.scope.launch {
                val file = desk.chooser.open("Choose a font", listOf("ttf"))?.firstOrNull() ?: return@launch
                try {
                    // A copy, so that it is there the next time as well.
                    val made = withContext(Dispatchers.IO) { LetterFonts.keyOf(file); val copy = File(desk.store.folder, "fonts/chosen/${file.name}"); copy.parentFile.mkdirs(); file.copyTo(copy, overwrite = true); LetterFonts.keyOf(copy) }
                    desk.store.change { it.copy(fonts = (listOf(made) + it.fonts).distinct()) }
                    onChoose(made)
                } catch (e: java.io.IOException) { desk.message = e.message }
            }
        }
    }
}
