package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Words being typed right on the page. The field holds everything that may move along with them, but only
 * the chosen part can be changed.
 */
@Stable
internal class Typing(
    val page: Int, val rows: List<PickedRow>, look: TypingLook, caret: Int?,
    /** Which drawing of the page it began on. It stays in sight until there is a new one. */
    val version: Int
) {
    val single = rows.size == 1
    private val line = rows.first().line

    /** The part of the first line that is in the field. */
    val start = if (single) line.stretches.firstOrNull { rows[0].from in it }?.let { minOf(it.first, rows[0].from) } ?: rows[0].from else 0
    val end = if (single) line.stretches.firstOrNull { rows[0].to - 1 in it }?.let { maxOf(it.last + 1, rows[0].to) } ?: rows[0].to else line.text.length

    val before = if (single) line.text.substring(start, end) else rows.joinToString("\n") { it.line.text }
    val head = line.text.substring(start, rows[0].from)
    val tail = rows.last().let { it.line.text.substring(it.to, if (single) end else it.line.text.length) }

    var value by mutableStateOf(
        TextFieldValue(before, if (caret != null) TextRange((caret - start).coerceIn(head.length, before.length - tail.length)) else TextRange(head.length, before.length - tail.length))
    )
        private set

    /** What stays in place. Null leaves it to what suits the text. */
    var hold by mutableStateOf<Hold?>(null)

    /** How much narrower the letters must be to fit, 1 for not at all. */
    var fit by mutableFloatStateOf(1f)

    /** It is being written into the PDF. */
    var finished by mutableStateOf(false)

    /** How the text looks. Changes when a font is added. */
    var look by mutableStateOf(look)

    /** The font file the person added for this text, and what it is called. */
    var own by mutableStateOf<java.io.File?>(null)
    var ownName by mutableStateOf<String?>(null)

    /** The font was just added for all text that uses it. That alone is a change. */
    var storesFont by mutableStateOf(false)

    /** The PDF lacks the font, or letters of it that were typed. */
    val lacksFont get() = look.font.name.isNotEmpty() &&
        (!look.font.isStored || look.font.letters?.let { has -> value.text.any { it in '!'..'~' && it !in has } } == true)

    /** Where the letters stand among the PDF's own, with what was typed. Null while that cannot be told. */
    var live by mutableStateOf<LiveWords?>(null)

    /** The lines as they would be, drawn from the PDF, and where that belongs, in shares of the page. Null as long as nothing is changed. */
    var strip by mutableStateOf<Strip?>(null)
    class Strip(val picture: android.graphics.Bitmap, val place: androidx.compose.ui.geometry.Rect)

    val changed get() = value.text != before || hold != null && hold != look.hold || storesFont

    /** Takes what the keyboard makes of the text, unless that touches what was not chosen. */
    fun offer(typed: TextFieldValue) {
        val next = if (single) typed.copy(text = typed.text.replace('\n', ' ')) else typed
        val whole = next.text.length >= head.length + tail.length && next.text.startsWith(head) && next.text.endsWith(tail)
        val text = if (whole) next.text else value.text
        val room = head.length..(text.length - tail.length)
        val selection = (if (whole) next.selection else value.selection).let { TextRange(it.start.coerceIn(room), it.end.coerceIn(room)) }
        value = if (whole && selection == next.selection) next else TextFieldValue(text, selection)
    }

    /** Looks whether there is a font file for this text by now. */
    fun useOwnFont(context: android.content.Context) {
        own = null
        own = OwnFonts.fileOf(context, look.font.name)
        ownName = OwnFonts.find(context, look.font.name)?.name
    }

    /** What the lines should say, and lines beyond the last one. */
    fun changes(text: String = value.text): Pair<List<LineChange>, List<String>> {
        if (single) return listOf(LineChange(line.number, line.text, line.text.replaceRange(start, end, text))) to emptyList()
        val typed = text.split('\n')
        return rows.mapIndexed { i, row -> LineChange(row.line.number, row.line.text, typed.getOrElse(i) { "" }) } to typed.drop(rows.size)
    }

    companion object {
        /** The lines without what is chosen in them. */
        fun without(rows: List<PickedRow>) = rows.map { LineChange(it.line.number, it.line.text, it.line.text.removeRange(it.from, it.to)) }
    }
}

/** What is being done to the PDF's own text. */
@Stable
internal class TextEditing {
    var pick by mutableStateOf<TextPick?>(null)
        private set
    var rows: List<PickedRow> = emptyList()
        private set
    var typing by mutableStateOf<Typing?>(null)

    var onType: (Int?) -> Unit = {}
    var onDone: () -> Unit = {}
    var onNothing: () -> Unit = {}

    fun choose(pick: TextPick?, rows: List<PickedRow>) {
        this.rows = rows
        this.pick = pick
    }

    /** One step back: from typing to choosing, and from there to nothing. */
    fun letGo() {
        if (typing != null) typing = null else choose(null, emptyList())
    }

    fun reset() {
        typing = null
        choose(null, emptyList())
    }
}
