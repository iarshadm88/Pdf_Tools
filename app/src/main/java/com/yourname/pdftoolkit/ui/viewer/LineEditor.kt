package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.abs

/** Why text cannot become what was typed. */
internal class CannotEditException(val reason: Reason, val letter: String = "") : Exception(reason.name) {
    enum class Reason { SCRIPT, LETTER, CHANGED, NO_ROOM }
}

/** What stays where it was when text gets longer or shorter. */
enum class Hold { LEFT, MIDDLE, RIGHT, BOTH }

/** What [expected], the line with this [number], should say. */
internal class LineChange(val number: Int, val expected: String, val typed: String)

/**
 * How text looks and how far it can go, for typing right on the page. Lengths are shares of the page's width.
 *
 * @property face the font that comes with the app and is most like it
 * @property left how far from its start it could reach to the left, and [right] to the right
 */
data class TypingLook(
    val face: String, val size: Float, val hold: Hold, val left: Float, val right: Float, val step: Float,
    val font: FontLook = FontLook("", isStored = true, canStore = false, letters = null)
)

/**
 * @property name what the PDF calls the font
 * @property isStored the PDF contains it, and does not just name it
 * @property canStore it could be put into the PDF for all text that uses it
 * @property letters the plain letters that can be written in it, or null if that is unknown
 */
data class FontLook(val name: String, val isStored: Boolean, val canStore: Boolean, val letters: String?)

/**
 * Changes words inside a PDF.
 *
 * The letters that change are taken out of the page's own instructions and the new ones are put in their
 * place, so the old words are really gone, and nothing else on the page moves: not the other lines, and not
 * what stands further along the same line. New letters use the text's own font whenever the file has them,
 * and otherwise a look-alike that is stored in the PDF.
 */
internal class LineEditor(
    private val document: PDDocument, open: (String) -> InputStream,
    /** The font file the person added for a font of this name. */ private val own: (String) -> OwnFace? = { null }
) {

    /** A letter to draw. Lengths are on the page, so that they mean the same wherever it goes. */
    private class Ink(
        val bytes: ByteArray, val font: PDFont,
        /** The letter size along the line and up from it, and how far the letter alone moves the pen at size one. */
        val along: Float, val lift: Float, val em: Float,
        val length: Float,
        val isSpace: Boolean
    ) {
        fun longer(by: Float) = Ink(bytes, font, along, lift, em, length + by, isSpace)
    }

    /** What goes into one row: ink and gaps, [shift] from where the pen is, [down] below the anchor's line. */
    private class Row(val parts: List<Any>, val shift: Float, val down: Float) {
        val length = parts.sumOf { (if (it is Ink) it.length else it as Float).toDouble() }.toFloat()
    }

    private class Plan(val removed: Set<Glyph>, val rows: List<Row>, val anchor: Glyph, val after: Boolean, val squeeze: Float)

    private val faces = TextFaces(document, open)

    /** Known letters of every font on the pages read so far. */
    private val known = HashMap<COSDictionary, HashMap<String, Glyph>>()
    private val choices = HashMap<COSDictionary, Face>()

    /**
     * Gives the lines of page [index] other words. They are in reading order. What becomes too long for one
     * line goes on in the next of [changes], and below the last if there is free space. Typed lines beyond
     * the last one are [more].
     *
     * @param hold what stays in place, or null for what suits each line
     */
    fun replace(index: Int, changes: List<LineChange>, more: List<String> = emptyList(), hold: Hold? = null) {
        val page = document.getPage(index)
        val read = LineReader.read(document, index)
        val lines = changes.map { change ->
            read.lines.getOrNull(change.number)?.takeIf { it.text == change.expected } ?: throw CannotEditException(CannotEditException.Reason.CHANGED)
        }
        fun clean(text: String) = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        val typed = changes.map { clean(it.typed) }
        val below = more.map(::clean).filter { it.isNotEmpty() }
        if (below.isEmpty() && lines.indices.all { typed[it] == lines[it].text }) return
        if (lines.indices.any { typed[it] != lines[it].text && (lines[it].text + typed[it]).any(::needsShaping) } || below.any { it.any(::needsShaping) }) {
            throw CannotEditException(CannotEditException.Reason.SCRIPT)
        }
        learn(read.glyphs)
        val plans = mutableListOf<Plan>()
        var over = ""
        val edge = if (lines.size > 1) lines.maxOf { it.end } else null
        lines.forEachIndexed { i, line ->
            var text = if (over.isEmpty()) typed[i] else "$over ${typed[i]}".trim()
            over = ""
            if (text == line.text) return@forEachIndexed
            val last = i == lines.lastIndex
            val cells = cells(line.text, text)
            if (cells.size > 1 && !(last && below.isNotEmpty())) {
                // Several cells of a row, each in its own place.
                cells.map { lay(index, read, line, it, hold, null) }.forEach { laid ->
                    if (laid.fit < NARROWEST) throw CannotEditException(CannotEditException.Reason.NO_ROOM)
                    plans += laid.plan
                }
                return@forEachIndexed
            }
            var laid = lay(index, read, line, text, hold, edge)
            // With one line chosen it has to fit. With more, the last words move on.
            val least = if (lines.size > 1) TIGHT else NARROWEST
            while (laid.fit < least && laid.toEnd) {
                val cut = text.lastIndexOf(' ')
                if (cut <= 0) break
                over = (text.substring(cut + 1) + " " + over).trim()
                text = text.substring(0, cut).trim()
                laid = lay(index, read, line, text, hold, edge)
            }
            if (laid.fit < NARROWEST || lines.size == 1 && over.isNotEmpty()) throw CannotEditException(CannotEditException.Reason.NO_ROOM)
            val rest = if (last) listOf(over).filter { it.isNotEmpty() } + below else emptyList()
            if (rest.isEmpty()) plans += laid.plan else plans += under(index, read, lines, text, rest, edge)
            if (last) over = ""
        }
        if (below.isNotEmpty() && typed.last() == lines.last().text && plans.none { it.anchor in lines.last().chars.mapNotNull { char -> char.glyph } }) {
            plans += under(index, read, lines, typed.last(), below, edge)
        }
        write(page, plans)
        faces.finish(plans.flatMap { it.rows }.flatMap { it.parts }.filterIsInstance<Ink>().map { it.font })
    }

    /** The row [old] with one of its cells changed, for each that is different in [new]. Empty if the cells do not match up. */
    private fun cells(old: String, new: String): List<String> {
        val from = CELL.findAll(old).toList()
        val to = CELL.findAll(new).toList()
        if (from.size < 2 || from.size != to.size || old.replace(CELL, "").filter { it != ' ' } != new.replace(CELL, "").filter { it != ' ' }) return emptyList()
        return from.indices.filter { from[it].value != to[it].value }.map { old.replaceRange(from[it].range, to[it].value) }
    }

    /** How the letters from [start] to [end] of a line look, and the room they have. */
    fun look(index: Int, number: Int, start: Int, end: Int): TypingLook? {
        val read = LineReader.read(document, index)
        val line = read.lines.getOrNull(number) ?: return null
        learn(read.glyphs)
        val from = line.chars.indices.firstOrNull { line.textAt(it) >= start } ?: 0
        val to = (line.chars.indices.lastOrNull { line.textAt(it) < end } ?: line.chars.lastIndex).coerceAtLeast(from)
        val drawn = (from..to).filter { line.chars[it].glyph != null && line.chars[it].text.isNotBlank() }
        if (drawn.isEmpty()) return null
        val part = Part(line, drawn.first(), drawn.last() + 1)
        val limits = limits(read, part)
        val below = parallel(read, line).filter { it.across < line.across - line.first.size * 0.5f && it.start < line.end && it.end > line.start }.maxOfOrNull { it.across }
        val width = PageGeometry.of(document.getPage(index)).width
        val glyph = line.chars[drawn.first()].glyph!!
        val step = below?.let { line.across - it }?.takeIf { it < line.first.size * 2.5f } ?: (line.first.size * 1.2f)
        return TypingLook(choice(glyph.font).file, glyph.size / width, holdOf(read, part), (part.from - limits.farLeft) / width, (limits.farRight - part.from) / width, step / width, fontLook(glyph.font))
    }

    private fun fontLook(font: PDFont): FontLook {
        val stored = font.isEmbedded || font is PDType3Font
        return FontLook(
            if (font is PDType3Font) "" else font.name.orEmpty().substringAfter('+'), stored, FontStoring.isPossible(font),
            if (stored) ('!'..'~').filter { letter(font, it.toString()) != null }.joinToString("") else null
        )
    }

    /** The fonts of some lines that the PDF only names, and that could be stored in it. */
    fun missingFonts(index: Int, numbers: List<Int>): Set<String> {
        val lines = LineReader.read(document, index).lines
        return numbers.mapNotNull(lines::getOrNull).flatMap { it.chars }.mapNotNull { it.glyph?.font }.distinctBy { it.cosObject }
            .filter(FontStoring::isPossible).mapNotNull { it.name?.substringAfter('+') }.toSet()
    }

    /**
     * True if the text's font is only named in the PDF and lacks a letter that was typed. Every viewer shows
     * such a font in its own way, so the letters that stay are drawn anew too, or they would not match.
     */
    private var redraw = false

    private fun needsRedraw(index: Int, line: EditableLine, change: Change): Boolean {
        val font = near(line, change).font
        if (font.isEmbedded || font is PDType3Font) return false
        // With the real font at hand, a cell in two kinds of letters would be a pity.
        if (own(font.name.orEmpty()) != null) return true
        fun missing() = letters(change.typed).any { it.isNotBlank() && letter(font, it) == null }
        if (missing()) learnMore(index)
        return missing()
    }

    // region What changed

    /** The first [kept] letters stay, [typed] comes next, and then the letters from [tail] on. */
    private class Change(val kept: Int, val typed: String, val tail: Int)

    private fun change(line: EditableLine, text: String): Change {
        val chars = line.chars
        val same = line.text.commonPrefixWith(text).length
        // Whole letters only: an "fi" can be one letter in the file.
        var kept = 0
        var length = 0
        while (kept < chars.size && length + chars[kept].text.length <= same) length += chars[kept++].text.length
        // A gap has nothing to hold on to.
        while (kept > 0 && chars[kept - 1].glyph == null) length -= chars[--kept].text.length
        var tail = chars.size
        var tailLength = 0
        val common = line.text.commonSuffixWith(text).length.coerceAtMost(minOf(line.text.length, text.length) - length)
        while (tail > kept && tailLength + chars[tail - 1].text.length <= common) tailLength += chars[--tail].text.length
        var typed = text.substring(length, text.length - tailLength)
        // Words put behind a cell begin in the wide gap after it. They belong to the cell.
        if (kept in 1 until chars.size && chars[kept - 1].text.isBlank() && line.stretches.none { kept in it } && typed.isNotBlank()) {
            while (kept > 0 && chars[kept - 1].text.isBlank()) typed = chars[--kept].text + typed
            typed = typed.trimEnd()
        }
        return Change(kept, typed, tail)
    }

    // endregion

    // region One line

    /** The letters of a line from [start] up to [end], of which the first and last are drawn. */
    private class Part(val line: EditableLine, val start: Int, val end: Int) {
        val chars = line.chars.subList(start, end)
        val from = line.from(start)
        val to = line.to(end - 1)
        /** The nearest letters on either side. They stay where they are. */
        val before = (start - 1 downTo 0).firstOrNull { line.chars[it].glyph != null && line.chars[it].text.isNotBlank() }
        val after = (end until line.chars.size).firstOrNull { line.chars[it].glyph != null && line.chars[it].text.isNotBlank() }
    }

    /** [fit] is how much narrower the letters have to be, 1 for not at all. [toEnd] if nothing stands behind them on their line. */
    private class Laid(val plan: Plan, val fit: Float, val toEnd: Boolean)

    /** The stretch a change is in. Where two meet, the one that is changed counts, and a bar never does. */
    private fun around(line: EditableLine, change: Change): Part? {
        fun at(i: Int) = line.stretches.firstOrNull { i in it }
        val beside = listOfNotNull(at(change.kept - 1), at(change.kept)).let { near -> near.firstOrNull { !line.isBar(it.first) } ?: near.firstOrNull() }
        val left = if (change.kept < change.tail) at(change.kept) ?: at(change.kept - 1) else beside
        val right = if (change.kept < change.tail) at(change.tail - 1) ?: at(change.tail) else beside
        val start = minOf(change.kept, left?.first ?: change.kept)
        val end = maxOf(change.tail, right?.last?.plus(1) ?: change.tail)
        val drawn = (start until minOf(end, line.chars.size)).filter { line.chars[it].glyph != null && line.chars[it].text.isNotBlank() }
        return if (drawn.isEmpty()) null else Part(line, drawn.first(), drawn.last() + 1)
    }

    private fun lay(index: Int, read: PageLines, line: EditableLine, text: String, wanted: Hold?,
        /** Where the text the line is part of ends, if that is known. */ edge: Float?): Laid {
        val whole = change(line, text)
        val part = around(line, whole) ?: throw CannotEditException(CannotEditException.Reason.CHANGED)
        val change = Change((whole.kept - part.start).coerceAtLeast(0), whole.typed, (whole.tail - part.start).coerceIn(0, part.chars.size))
        redraw = needsRedraw(index, line, whole)
        val gap = gap(line, wanted == Hold.BOTH || wanted == null && isStraight(read, line))
        val typed = typed(index, change.typed, near(line, whole), gap)
        val rest = kept(part.chars, change.tail, part.chars.size, gap)
        var all = kept(part.chars, 0, change.kept, gap) + typed + rest
        fun lengthOf(parts: List<Any>) = Row(parts, 0f, 0f).length
        val old = part.to - part.from
        val toEnd = part.after == null
        val margins = if (toEnd) line.margins else emptyList()
        // Longer text takes the place of spaces beside it. Left there, they would end up between its letters.
        fun gone(from: Int, start: Float, end: Float): Set<Glyph> {
            val covered = line.chars.indices.filter { i ->
                (i < part.start || i >= part.end) && line.chars[i].glyph != null && line.chars[i].text.isBlank() &&
                    line.from(i) < end && line.from(i) + line.chars[i].glyph!!.length > start + 0.01f
            }.map { line.chars[it].glyph!! }
            return (part.chars.drop(from).flatMap { listOfNotNull(it.glyph) + it.shadows } + margins + covered).toSet()
        }
        fun placed(parts: List<Any>, shift: Float, squeeze: Float) = Plan(
            gone(0, part.from + shift, part.from + shift + lengthOf(parts) * squeeze), listOf(Row(parts, shift, 0f)), part.chars.first().glyph!!, false, squeeze
        )
        if (all.isEmpty()) return Laid(placed(all, 0f, 1f), 1f, toEnd)

        var hold = wanted ?: holdOf(read, part)
        var straight = false
        if (hold == Hold.BOTH) {
            // Straight on both sides: the gaps give or take what the words need.
            val gaps = all.count(::isGap)
            val each = if (gaps == 0) 0f else (old - lengthOf(all)) / gaps
            if (gaps > 0 && each > -gap * 0.35f && each < gap * 1.5f) {
                all = all.map { if (!isGap(it)) it else if (it is Ink) it.longer(each) else it as Float + each }
                return Laid(placed(all, 0f, 1f), 1f, toEnd)
            }
            hold = Hold.LEFT
            if (each < 0f) straight = true
        }
        val length = lengthOf(all)
        val limits = limits(read, part)
        fun between(left: Float, right: Float) = maxOf(
            old, when (hold) {
                Hold.RIGHT -> part.to - left
                Hold.MIDDLE -> (part.from + part.to).let { minOf(it - 2 * left, 2 * right - it) }
                else -> right - part.from
            }
        ) + 0.5f
        val room = if (straight) old + 0.5f else if (edge != null) between(limits.left, minOf(limits.right, edge))
        // A little narrower hardly shows. Before it does, the free space beyond the other lines is used.
        else maxOf(between(limits.left, limits.right), minOf(length * 0.92f, between(limits.farLeft, limits.farRight)))
        val fit = if (length <= room) 1f else room / length
        if (hold == Hold.LEFT && fit == 1f && change.kept > 0 && !redraw && part.chars[change.kept - 1].glyph != null) {
            return Laid(Plan(gone(change.kept, part.from, part.from + length), listOf(Row(typed + rest, 0f, 0f)), part.chars[change.kept - 1].glyph!!, true, 1f), 1f, toEnd)
        }
        val shift = when (hold) { Hold.RIGHT -> old - length * fit; Hold.MIDDLE -> (old - length * fit) / 2f; else -> 0f }
        return Laid(placed(all, shift, fit), fit, toEnd)
    }

    private fun isGap(part: Any) = part is Float || (part as Ink).isSpace

    /** The last line anew as [text], and [rest] in new lines below it. */
    private fun under(index: Int, read: PageLines, lines: List<EditableLine>, text: String, rest: List<String>, edge: Float?): Plan {
        val line = lines.last()
        if (line.stretches.size != 1) throw CannotEditException(CannotEditException.Reason.NO_ROOM)
        val gap = gap(line, false)
        val near = line.first
        val room = limits(read, Part(line, line.stretches[0].first, line.stretches[0].last + 1)).right.let { minOf(it, edge ?: it) } - line.start + 0.5f
        val rows = mutableListOf(typed(index, text, near, gap))
        rest.forEach { more ->
            val row = mutableListOf<Any>()
            more.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                val letters = typed(index, word, near, gap)
                val length = Row(row + listOf(gap) + letters, 0f, 0f).length
                if (row.isNotEmpty() && length > room) {
                    rows += row.toList()
                    row.clear()
                }
                if (row.isNotEmpty()) row += gap
                row.addAll(letters)
            }
            rows += row
        }
        val step = if (lines.size > 1) (lines.first().across - line.across) / (lines.size - 1) else near.size * 1.2f
        val widest = rows.maxOf { Row(it, 0f, 0f).length }
        if (widest > room / NARROWEST || !isFree(read, line, step, rows.size - 1, line.start, line.start + widest)) {
            throw CannotEditException(CannotEditException.Reason.NO_ROOM)
        }
        val gone = (line.chars.flatMap { listOfNotNull(it.glyph) + it.shadows } + line.margins).toSet()
        return Plan(gone, rows.mapIndexed { i, row -> Row(row, 0f, i * step) }, line.first, false, minOf(1f, room / widest))
    }

    // endregion

    // region What stays in place

    /**
     * Amounts keep their right edge if a column's edge or other amounts say so, and lines that are straight on
     * both sides stay so. Everything else keeps its beginning.
     */
    private fun holdOf(read: PageLines, part: Part): Hold {
        val line = part.line
        if (isAmount(part)) {
            val barred = part.after?.let { line.isBar(it) && line.from(it) - part.to < line.first.size * 0.5f } == true
            val lined = parallel(read, line).any { other ->
                other !== line && other.stretches.any { range ->
                    Part(other, range.first, range.last + 1).let { isAmount(it) && abs(it.to - part.to) < 1f && abs(it.from - part.from) > 1f }
                }
            }
            if (barred || lined) return Hold.RIGHT
        }
        return if (part.start == 0 && part.end == line.chars.size && isStraight(read, line)) Hold.BOTH else Hold.LEFT
    }

    private fun isAmount(part: Part) = AMOUNT.matches(part.chars.joinToString("") { it.text }.trim())

    /** Whether the line ends exactly where its neighbours do, as in a book. */
    private fun isStraight(read: PageLines, line: EditableLine): Boolean {
        if (line.stretches.size != 1 || line.text.count { it == ' ' } < 3) return false
        val size = line.first.size
        val near = parallel(read, line).filter {
            it !== line && abs(it.across - line.across) < size * 7f && abs(it.end - line.end) < 0.8f && abs(it.start - line.start) < size * 4f &&
                it.text.count { c -> c == ' ' } >= 3
        }
        // The same words end at the same place anyway.
        return near.map { it.text }.filter { it != line.text }.distinct().size >= 2 && near.any { abs(it.across - line.across) < size * 2.2f }
    }

    // endregion

    // region Letters

    /** Whose style typed letters take: that of the letters they replace, or of the one before. */
    private fun near(line: EditableLine, change: Change): Glyph {
        val chars = line.chars
        fun List<LineChar>.solid() = firstOrNull { it.glyph != null && it.text.isNotBlank() }?.glyph
        val replaced = if (change.typed.startsWith(" ")) null else chars.subList(change.kept, change.tail).solid()
        return replaced ?: chars.take(change.kept).asReversed().solid() ?: chars.drop(change.kept).solid() ?: line.first
    }

    /** Letters that stay as they are, but may move. */
    private fun kept(chars: List<LineChar>, from: Int, to: Int, gap: Float): List<Any> = (from until to).map { i ->
        val glyph = chars[i].glyph
        if (glyph == null) {
            val before = chars.getOrNull(i - 1)?.glyph
            val after = if (i + 1 < to) chars[i + 1].glyph else null
            val same = before != null && after != null && abs(across(before, after)) < before.size * 0.3f
            return@map if (same) (distance(before!!, after!!) - before.length).coerceAtLeast(0f) else gap
        }
        val next = if (i + 1 < to) chars[i + 1].glyph else null
        // Kerning and the like: as far as it was before, if both are on the same line.
        val length = if (next != null && abs(across(glyph, next)) < glyph.size * 0.3f) distance(glyph, next) else glyph.length
        val stand = if (redraw && !glyph.font.isEmbedded && chars[i].text.isNotBlank()) standIn(glyph.font, chars[i].text, glyph, length) else null
        stand ?: Ink(glyph.bytes, glyph.font, glyph.along, glyph.lift, em(glyph), length, chars[i].text.isBlank())
    }

    /** [letter] in the look-alike of [font], as large as [like]. Null if no font has it. */
    private fun standIn(font: PDFont, letter: String, like: Glyph, length: Float?): Ink? {
        val stand = faces.fontFor(letter, choice(font), own(font.name.orEmpty())) ?: return null
        if (stand.willBeSubset()) letter.codePoints().forEach { stand.addToSubset(it) }
        val em = faces.width(stand, letter) ?: return null
        // Fonts that are drawn, not set, count their size in other units.
        val unit = like.size / like.lift
        return Ink(stand.encode(letter), stand, like.along * unit, like.lift * unit, em, length ?: (em * like.along * unit + like.onPage(like.charSpacing)), false)
    }

    private fun typed(index: Int, typed: String, near: Glyph, gap: Float): List<Any> = Regex("\\s|[^\\s]+").findAll(typed).flatMap { found ->
        val word = found.value
        val spacing = near.onPage(near.charSpacing)
        if (word.isBlank()) {
            val space = letter(near.font, " ") ?: return@flatMap sequenceOf<Any>(gap)
            return@flatMap sequenceOf<Any>(Ink(space.bytes, space.font, near.along, near.lift, em(space), gap, true))
        }
        val letters = letters(word)
        var own = letters.map { letter(near.font, it) }
        if (null in own) {
            learnMore(index)
            own = letters.map { letter(near.font, it) }
        }
        letters.indices.map { i ->
            // The font's own letters stay, and only what it lacks is borrowed.
            val glyph = own[i].takeIf { !redraw }
            if (glyph != null) {
                val em = em(glyph)
                Ink(glyph.bytes, glyph.font, near.along, near.lift, em, em * near.along + spacing, false)
            } else {
                standIn(near.font, letters[i], near, null) ?: throw CannotEditException(CannotEditException.Reason.LETTER, letters[i])
            }
        }.asSequence()
    }.toList()

    private fun letters(word: String) = buildList {
        var i = 0
        while (i < word.length) Character.charCount(word.codePointAt(i)).let { add(word.substring(i, i + it)); i += it }
    }

    private fun em(glyph: Glyph): Float = glyph.font.getDisplacement(glyph.font.readCode(ByteArrayInputStream(glyph.bytes))).x

    /** How wide the gaps between words usually are. In a [stretched] line the font knows better than the line. */
    private fun gap(line: EditableLine, stretched: Boolean): Float {
        val gaps = line.chars.indices.filter { it > 0 && it < line.chars.lastIndex && line.chars[it].text == " " }.mapNotNull {
            val before = line.chars[it - 1].glyph ?: return@mapNotNull null
            val after = line.chars[it + 1].glyph ?: return@mapNotNull null
            if (before.text.isBlank() || after.text.isBlank()) return@mapNotNull null
            (distance(before, after) - before.length).takeIf { gap -> gap > 0f }
        }.sorted()
        val natural = letter(line.first.font, " ")?.let { em(it) * line.first.along + line.first.onPage(line.first.charSpacing + line.first.wordSpacing) }
        if (stretched && natural != null) return natural
        return gaps.getOrNull(gaps.size / 2) ?: natural ?: (line.first.size * 0.26f)
    }

    private fun learn(glyphs: List<Glyph>) = glyphs.forEach {
        if (it.text.isNotEmpty()) known.getOrPut(LineReader.key(it.font)) { HashMap() }.putIfAbsent(it.text, it)
    }

    private var learnt = false

    /** Other pages may use letters of the same font that this one does not. */
    private fun learnMore(index: Int) {
        if (learnt) return
        learnt = true
        val near = (0 until document.numberOfPages).sortedBy { abs(it - index) }.drop(1).take(PAGES_TO_LEARN)
        near.forEach { try { learn(LineReader.glyphs(document.getPage(it))) } catch (e: Exception) { /* That page has nothing to teach. */ } }
    }

    private fun letter(font: PDFont, letter: String): Glyph? {
        known[LineReader.key(font)]?.get(letter)?.let { return it }
        // PDFs often split one font into several, each with some of the letters.
        val name = font.name.orEmpty().substringAfter('+')
        if (name.isNotEmpty()) known.values.firstNotNullOfOrNull { letters ->
            letters[letter]?.takeIf { it.font.isEmbedded && it.font.name.orEmpty().substringAfter('+') == name && it.font !is PDType3Font }
        }?.let { return it }
        // A font with only the letters the file uses says it can write others, and then leaves them blank.
        // One that is not stored at all is whatever each viewer makes of it.
        if (font.name.orEmpty().getOrNull(6) == '+' || !font.isEmbedded) return null
        return try {
            val bytes = font.encode(letter)
            val code = font.readCode(ByteArrayInputStream(bytes))
            if (font.toUnicode(code) != letter || font.getWidth(code) <= 0f) null
            else Glyph(0, 0, bytes, letter, font, 1f, 1f, 0f, 0f, 100f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, "", false)
        } catch (e: Exception) {
            null
        }
    }

    private fun choice(font: PDFont) = choices.getOrPut(LineReader.key(font)) {
        val widths = known[LineReader.key(font)].orEmpty().filter { it.key.length == 1 && it.key[0].isLetterOrDigit() }
        faces.choose(font, widths.mapValues { (_, glyph) -> em(glyph) / (glyph.size / glyph.lift) })
    }

    // endregion

    // region Room on the page

    /**
     * How far a part may reach to the left and to the right: up to what stands beside it, or as far as the
     * page's text goes, and if need be to the edge of the page.
     */
    private fun limits(read: PageLines, part: Part): Limits {
        val line = part.line
        val air = line.first.size * 0.25f
        val beside = parallel(read, line)
        val same = beside.filter { it !== line && abs(it.across - line.across) < line.first.size * 0.9f }
        val across = read.corners.map { (x, y) -> (x * line.first.alongX + y * line.first.alongY) / line.first.along }
        // As far from the page's edge as the text begins, or as far as any other line goes.
        val margin = maxOf(beside.maxOf { it.end }, across.max() - (beside.minOf { it.start } - across.min()))
        val next = listOfNotNull(part.after?.let { line.from(it) }, same.filter { it.start >= part.to - 0.5f }.minOfOrNull { it.start }).minOrNull()
        val last = listOfNotNull(part.before?.let { line.to(it) }, same.filter { it.end <= part.from + 0.5f }.maxOfOrNull { it.end }).maxOrNull()
        val left = last?.let { it + minOf(air, part.from - it) }
        val right = next?.let { it - minOf(air, it - part.to) }
        return Limits(
            left ?: beside.minOf { it.start }, right?.let { minOf(it, maxOf(margin, part.to)) } ?: margin,
            left ?: minOf(part.from, across.min() + air * 2), right ?: maxOf(part.to, across.max() - air * 2)
        )
    }

    /** [left] and [right] are where text looks right, [farLeft] and [farRight] where it would touch something or leave the page. */
    private class Limits(val left: Float, val right: Float, val farLeft: Float, val farRight: Float)

    /** Whether [rows] more rows fit under [line] without touching other text or leaving the page. */
    private fun isFree(read: PageLines, line: EditableLine, step: Float, rows: Int, left: Float, right: Float): Boolean {
        val lowest = line.across - rows * step - line.first.size * 0.3f
        val edge = read.corners.minOf { (x, y) -> (y * line.first.alongX - x * line.first.alongY) / line.first.along }
        return lowest > edge + line.first.size && parallel(read, line).none {
            it !== line && it.across < line.across - step * 0.3f && it.across + it.first.size * 0.75f > lowest && it.start < right && it.end > left
        }
    }

    private fun parallel(read: PageLines, line: EditableLine) = read.lines.filter {
        abs(it.first.alongX / it.first.along - line.first.alongX / line.first.along) < 0.02f &&
            abs(it.first.alongY / it.first.along - line.first.alongY / line.first.along) < 0.02f
    }

    // endregion

    // region Rewriting the page

    /** Takes [glyphs] off a page. Nothing else on it moves. Those inside a form are not touched. */
    fun erase(page: PDPage, glyphs: Collection<Glyph>) {
        val own = glyphs.filter { it.op >= 0 }
        if (own.isNotEmpty()) write(page, listOf(Plan(own.toSet(), emptyList(), own.first(), false, 1f)))
    }

    private fun write(page: PDPage, plans: List<Plan>) {
        val tokens = PDFStreamParser(page).apply { parse() }.tokens
        val removed = plans.flatMap { it.removed }.toSet()
        val anchors = plans.associateBy { it.anchor }
        val changed = (removed + anchors.keys).groupBy { it.op }
        val resources = page.resources ?: PDResources().also { page.resources = it }
        val result = mutableListOf<Any>()
        val operands = mutableListOf<Any>()
        val marked = ArrayDeque<COSDictionary?>()
        var op = -1
        for (token in tokens) {
            if (token !is Operator) {
                operands += token
                continue
            }
            when (token.name) {
                "BDC", "BMC" -> marked.addLast(operands.lastOrNull() as? COSDictionary)
                "EMC" -> marked.removeLastOrNull()
            }
            if (token.name in LineReader.SHOWS) op++
            val glyphs = if (token.name in LineReader.SHOWS) changed[op] else null
            if (glyphs == null) {
                result.addAll(operands)
                result.add(token)
            } else {
                // The same words, kept beside the page for readers that copy text.
                marked.forEach { it?.removeItem(COSName.getPDFName("ActualText")) }
                when (token.name) {
                    "'" -> result.add(Operator.getOperator("T*"))
                    "\"" -> {
                        result.addAll(listOf(operands[0], Operator.getOperator("Tw"), operands[1], Operator.getOperator("Tc"), Operator.getOperator("T*")))
                    }
                }
                val shown = operands.last().let { if (it is COSArray) it.toList() else listOf(it as COSBase) }
                show(result, shown, glyphs, removed, anchors, resources)
            }
            operands.clear()
        }
        val stream = PDStream(document)
        stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(result) }
        page.setContents(stream)
    }

    private fun show(
        out: MutableList<Any>, shown: List<COSBase>, glyphs: List<Glyph>, removed: Set<Glyph>, anchors: Map<Glyph, Plan>, resources: PDResources
    ) {
        val sample = glyphs.first()
        val gone = glyphs.filter { it in removed }.associateBy { it.at }
        val here = glyphs.mapNotNull { glyph -> anchors[glyph]?.let { glyph.at to it } }.toMap()
        val row = Letters(out)
        // How far the pen still has to go to be where it would have been.
        var owed = 0f
        fun settle() {
            if (abs(owed) > 0.0005f) row.move(owed, sample.fontSize)
            owed = 0f
        }
        fun insert(plan: Plan) {
            settle()
            row.end()
            owed -= draw(out, plan, resources)
        }
        var at = 0
        var last: Glyph? = null
        for (part in shown) {
            if (part is COSNumber) {
                if (last != null) owed += -part.floatValue() / 1000f * sample.fontSize else row.number(part.floatValue())
                continue
            }
            val bytes = (part as? COSString)?.bytes ?: continue
            val input = ByteArrayInputStream(bytes)
            while (input.available() > 0) {
                val from = bytes.size - input.available()
                sample.font.readCode(input)
                val code = bytes.copyOfRange(from, bytes.size - input.available())
                val old = gone[at]
                val plan = here[at]
                if (plan != null && !plan.after) insert(plan)
                if (old != null) owed += old.advance
                else {
                    settle()
                    row.letter(code)
                }
                if (plan != null && plan.after) insert(plan)
                last = old
                at++
            }
        }
        settle()
        row.end()
    }

    /** Draws the new letters and says how far that moved the pen. */
    private fun draw(out: MutableList<Any>, plan: Plan, resources: PDResources): Float {
        val anchor = plan.anchor
        if (plan.rows.all { it.parts.isEmpty() }) return 0f
        fun set(font: PDFont, size: Float) {
            out.addAll(listOf(resources.add(font), COSFloat(size), Operator.getOperator("Tf")))
        }
        fun set(operator: String, value: Float) {
            out.addAll(listOf(COSFloat(value), Operator.getOperator(operator)))
        }
        if (plan.squeeze != 1f) set("Tz", anchor.scaling * plan.squeeze)
        var font: PDFont = anchor.font
        var size = anchor.fontSize
        val row = Letters(out)
        // Where the pen is, in units that are narrowed along with the letters.
        var pen = 0f
        plan.rows.forEach { line ->
            if (line.down != 0f) {
                row.end()
                // Up and down goes by way of the text's height above its line, so nothing after it is disturbed.
                set("Ts", anchor.rise - line.down * anchor.fontSize / anchor.lift)
            }
            val start = anchor.units(line.shift) / plan.squeeze
            if (abs(start - pen) > 0.0005f) row.move(start - pen, size)
            pen = start
            for (part in line.parts) {
                if (part is Float) {
                    row.move(anchor.units(part), size)
                    pen += anchor.units(part)
                    continue
                }
                val ink = part as Ink
                val same = ink.font.cosObject === font.cosObject
                val wanted = if (abs(ink.along - anchor.along) < 0.01f) anchor.fontSize else ink.along / anchor.along * anchor.fontSize
                if (!same || abs(wanted - size) > 0.0001f) {
                    row.end()
                    font = ink.font
                    size = wanted
                    set(font, size)
                }
                row.letter(ink.bytes)
                val natural = ink.em * size + anchor.charSpacing + if (ink.bytes.size == 1 && ink.bytes[0] == 32.toByte()) anchor.wordSpacing else 0f
                val length = anchor.units(ink.length)
                if (abs(length - natural) > abs(size) * 0.0005f) row.move(length - natural, size)
                pen += length
            }
        }
        row.end()
        if (font.cosObject !== anchor.font.cosObject || size != anchor.fontSize) set(anchor.font, anchor.fontSize)
        if (plan.rows.any { it.down != 0f }) set("Ts", anchor.rise)
        if (plan.squeeze != 1f) set("Tz", anchor.scaling)
        return pen * plan.squeeze
    }

    /** Collects letters and movements into one TJ. */
    private class Letters(private val out: MutableList<Any>) {
        private var parts = COSArray()
        private val letters = ByteArrayOutputStream()

        fun letter(bytes: ByteArray) = letters.write(bytes)

        fun move(units: Float, size: Float) = number(-units / size * 1000f)

        fun number(value: Float) {
            flush()
            parts.add(COSFloat(value))
        }

        fun end() {
            flush()
            if (parts.size() > 0) out.addAll(listOf(parts, Operator.getOperator("TJ")))
            parts = COSArray()
        }

        private fun flush() {
            if (letters.size() > 0) parts.add(COSString(letters.toByteArray()))
            letters.reset()
        }
    }

    // endregion

    companion object {
        const val NARROWEST = 0.75f
        /** Several chosen lines let words move on before they get visibly narrower. */
        private const val TIGHT = 0.98f
        /** Like 1,25,000.00 or (12.5) or \u20b9 408.00. Without decimals it could be a year or a number of something. */
        private val AMOUNT = Regex("[-+(]?\\s?[\\p{Sc}A-Za-z.]{0,3}\\s?[-+]?\\d[\\d,.' ]*[.,]\\d{1,3}\\)?\\s?(%|-|[CD][rR]\\.?)?")
        /** Words with single gaps between them, as in a row like "Basic Pay     | 250.00| Tax". */
        private val CELL = Regex("[^\\s|]+(?: [^\\s|]+)*")
        private const val PAGES_TO_LEARN = 20

        private fun across(from: Glyph, to: Glyph) = ((to.y - from.y) * from.alongX - (to.x - from.x) * from.alongY) / from.along

        private fun distance(from: Glyph, to: Glyph) = ((to.x - from.x) * from.alongX + (to.y - from.y) * from.alongY) / from.along

        /** Scripts whose letters join or trade places. Placing them one by one would spell nonsense. */
        internal fun needsShaping(c: Char) = c.code in 0x0590..0x08FF || c.code in 0x0900..0x0DFF || c.code in 0x0E00..0x109F ||
            c.code in 0x1780..0x17FF || c.code in 0xFB1D..0xFDFF || c.code in 0xFE70..0xFEFC
    }
}
