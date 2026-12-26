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
    enum class Reason { SCRIPT, LETTER, CHANGED }
}

/**
 * Changes words inside a PDF.
 *
 * The letters that change are taken out of the page's own instructions and the new ones are put in their
 * place, so the old words are really gone, and nothing else on the page moves. A paragraph wraps again from
 * the first line that changed. New letters use the text's own font whenever the file has them, and
 * otherwise a look-alike that is stored in the PDF.
 */
internal class LineEditor(private val document: PDDocument, open: (String) -> InputStream) {

    /** A letter to draw. Lengths are on the page, so that they mean the same wherever it goes. */
    private class Ink(
        val bytes: ByteArray, val font: PDFont,
        /** The letter size along the line and up from it, and how far the letter alone moves the pen at size one. */
        val along: Float, val lift: Float, val em: Float,
        val length: Float,
        val isSpace: Boolean
    )

    /** Letters without a gap between them, and the gap after them. */
    private class Word(val letters: List<Ink>, val from: LineChar?) {
        val length = letters.sumOf { it.length.toDouble() }.toFloat()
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

    fun replace(index: Int, number: Int, expected: String, typed: String) {
        val text = typed.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        val page = document.getPage(index)
        val read = LineReader.read(document, index)
        val block = read.blocks.getOrNull(number)?.takeIf { it.text == expected }
            ?: throw CannotEditException(CannotEditException.Reason.CHANGED)
        if (text == block.text) return
        if ((block.text + text).any(::needsShaping)) throw CannotEditException(CannotEditException.Reason.SCRIPT)
        learn(read.glyphs)
        val change = change(block, text)
        redraw = needsRedraw(index, block, change)
        val plans = if (block.lines.size == 1) single(index, read, block, change) else wrapped(index, read, block, change)
        write(page, plans)
        faces.finish(plans.flatMap { it.rows }.flatMap { it.parts }.filterIsInstance<Ink>().map { it.font })
    }

    /**
     * True if the text's font is only named in the PDF and lacks a letter that was typed. Every viewer shows
     * such a font in its own way, so the letters that stay are drawn anew too, or they would not match.
     */
    private var redraw = false

    private fun needsRedraw(index: Int, block: TextBlock, change: Change): Boolean {
        val font = near(block, change).font
        if (font.isEmbedded || font is PDType3Font) return false
        fun missing() = letters(change.typed).any { it.isNotBlank() && letter(font, it) == null }
        if (missing()) learnMore(index)
        return missing()
    }

    // region What changed

    /** The first [kept] letters stay, [typed] comes next, and then the letters from [tail] on. */
    private class Change(val kept: Int, val typed: String, val tail: Int)

    private fun change(block: TextBlock, text: String): Change {
        val chars = block.chars
        val same = block.text.commonPrefixWith(text).length
        // Whole letters only: an "fi" can be one letter in the file.
        var kept = 0
        var length = 0
        while (kept < chars.size && length + chars[kept].first.text.length <= same) length += chars[kept++].first.text.length
        // A gap has nothing to hold on to.
        while (kept > 0 && chars[kept - 1].first.glyph == null) length -= chars[--kept].first.text.length
        var tail = chars.size
        var tailLength = 0
        val common = block.text.commonSuffixWith(text).length.coerceAtMost(minOf(block.text.length, text.length) - length)
        while (tail > kept && tailLength + chars[tail - 1].first.text.length <= common) tailLength += chars[--tail].first.text.length
        return Change(kept, text.substring(length, text.length - tailLength), tail)
    }

    // endregion

    // region One line

    private fun single(index: Int, read: PageLines, block: TextBlock, change: Change): List<Plan> {
        val line = block.lines.first()
        val gap = gap(block)
        val near = near(block, change)
        val typed = typed(index, change.typed, near, gap)
        val rest = kept(line.chars, change.tail, line.chars.size, gap)
        val everything = kept(line.chars, 0, change.kept, gap) + typed + rest
        val length = Row(everything, 0f, 0f).length
        val old = line.end - line.start
        val room = room(read, block)
        if (block.align != Align.LEFT && length <= maxOf(room, old) || everything.isEmpty()) {
            val shift = if (block.align == Align.RIGHT) old - length else (old - length) / 2f
            return listOf(whole(line, listOf(Row(everything, shift, 0f)), 1f))
        }
        if (length <= room + 0.5f || length <= old) {
            if (change.kept == 0 || redraw) return listOf(whole(line, listOf(Row(everything, 0f, 0f)), 1f))
            val gone = line.chars.drop(change.kept).flatMap { listOfNotNull(it.glyph) + it.shadows } + line.margins
            return listOf(Plan(gone.toSet(), listOf(Row(typed + rest, 0f, 0f)), line.chars[change.kept - 1].glyph!!, true, 1f))
        }
        // Too long. A hair narrower hardly shows. Much too long goes on below, if there is space.
        if (room / length < 0.95f) {
            val step = line.first.size * 1.2f
            val rows = fill(words(everything), gap, room) { room }
            if (block.align == Align.LEFT && !isBeside(read, line) && isFree(read, block, line.across, step, rows.size - 1, line.start, line.start + room)) {
                return listOf(whole(line, rows.mapIndexed { i, row -> Row(row, 0f, i * step) }, 1f))
            }
        }
        val squeeze = (room / length).coerceIn(NARROWEST, 1f)
        val shift = when (block.align) { Align.RIGHT -> old - length * squeeze; Align.CENTRE -> (old - length * squeeze) / 2f; else -> 0f }
        return listOf(whole(line, listOf(Row(everything, shift, 0f)), squeeze))
    }

    private fun whole(line: EditableLine, rows: List<Row>, squeeze: Float) = Plan(
        (line.chars.flatMap { listOfNotNull(it.glyph) + it.shadows } + line.margins).toSet(), rows, line.first, false, squeeze
    )

    // endregion

    // region A paragraph

    private fun wrapped(index: Int, read: PageLines, block: TextBlock, change: Change): List<Plan> {
        val gap = gap(block)
        val chars = block.chars
        val near = near(block, change)
        val from = if (redraw) 0 else chars[minOf(change.kept, chars.lastIndex)].second.let { row ->
            // Whatever is left of a line's first word may now fit on the line before.
            if (row > 0 && chars.take(change.kept).takeLastWhile { it.second == row }.none { it.first.text.isBlank() }) row - 1 else row
        }
        val begin = chars.indexOfFirst { it.second == from }
        val plain = chars.map { it.first }
        val parts = kept(plain, begin, maxOf(begin, change.kept), gap) + typed(index, change.typed, near, gap) + kept(plain, change.tail, chars.size, gap)
        // Where each untouched line begins: once a row starts with the same letter, the rest is as it was.
        val starts = block.lines.withIndex().drop(from + 1).associate { (row, line) -> line.chars.first() to row }
        val untouched = plain.drop(change.tail).toSet()
        val words = words(parts, plain, begin, change)
        val lines = block.lines
        val step = (lines.first().across - lines.last().across) / (lines.size - 1)
        fun start(row: Int) = if (block.align != Align.LEFT) block.left else if (row < lines.size) lines[row].start else lines.last().start

        // Straight edges stay where they are.
        val end = if (block.justified || block.align == Align.RIGHT) block.right else if (block.align == Align.CENTRE) block.limit * 2 - block.right else block.limit

        var rows: List<List<Any>> = emptyList()
        var upTo = lines.size
        var squeeze = 1f
        for (tried in listOf(1f, 0.98f, 0.96f, 0.93f, 0.9f)) {
            upTo = lines.size
            rows = fill(words, gap, 0f, { row, word ->
                val meets = !redraw && word.from != null && word.from in untouched && starts[word.from] == from + row
                if (meets) upTo = from + row
                meets
            }) { row -> (end - start(from + row)) / tried + 0.5f }
            squeeze = tried
            val extra = from + rows.size - lines.size
            if (extra <= 0 || isFree(read, block, lines.last().across, step, extra, block.left, block.right)) break
        }
        fun placed(i: Int, row: List<Any>, anchor: EditableLine, down: Float): Row {
            val at = from + i
            val length = Row(row, 0f, 0f).length * squeeze
            val last = i == rows.lastIndex && upTo == lines.size
            val room = block.right - start(at)
            val gaps = row.count { it is Float }
            // Straight on both sides: the gaps take up what is left over.
            val stretched = if (block.justified && !last && gaps > 0 && length < room && (room - length) / gaps < gap * 1.5f) {
                val more = (room - length) / gaps / squeeze
                row.map { if (it is Float) it + more else it }
            } else row
            val shift = when (block.align) {
                Align.LEFT -> start(at)
                Align.RIGHT -> block.right - length
                Align.CENTRE -> (block.left + block.right - length) / 2f
            } - anchor.start
            return Row(stretched, shift, down)
        }
        return (from until maxOf(upTo, minOf(from + rows.size, lines.size))).filter { it < upTo }.map { at ->
            val line = lines[at]
            val i = at - from
            val here = if (i < rows.size) mutableListOf(placed(i, rows[i], line, 0f)) else mutableListOf()
            if (at == lines.lastIndex) for (more in i + 1 until rows.size) here += placed(more, rows[more], line, (more - i) * step)
            whole(line, here, squeeze)
        }
    }

    /** Puts words into rows. [stop] is asked at the start of each row whether the rest can stay. */
    private fun fill(
        words: List<Word>, gap: Float, width: Float, stop: (Int, Word) -> Boolean = { _, _ -> false }, room: (Int) -> Float = { width }
    ): List<List<Any>> {
        val rows = mutableListOf<List<Any>>()
        var row = mutableListOf<Any>()
        var length = 0f
        for (word in words) {
            if (row.isNotEmpty() && length + gap + word.length > room(rows.size)) {
                rows += row
                row = mutableListOf()
                length = 0f
            }
            if (row.isEmpty() && rows.isNotEmpty() && stop(rows.size, word)) return rows
            if (row.isNotEmpty()) {
                row += gap
                length += gap
            }
            row.addAll(word.letters)
            length += word.length
        }
        if (row.isNotEmpty()) rows += row
        return rows
    }

    private fun words(parts: List<Any>, chars: List<LineChar> = emptyList(), begin: Int = 0, change: Change? = null): List<Word> {
        // Which original letter each piece of ink is, if it is one.
        val origins = HashMap<Ink, LineChar>()
        if (change != null) {
            val inks = parts.filterIsInstance<Ink>()
            val head = chars.subList(begin, maxOf(begin, change.kept)).filter { it.glyph != null }
            val tail = chars.drop(change.tail).filter { it.glyph != null }
            head.forEachIndexed { i, char -> origins[inks[i]] = char }
            tail.forEachIndexed { i, char -> origins[inks[inks.size - tail.size + i]] = char }
        }
        val words = mutableListOf<Word>()
        var letters = mutableListOf<Ink>()
        fun close() {
            if (letters.isNotEmpty()) words += Word(letters, origins[letters.first()])
            letters = mutableListOf()
        }
        parts.forEach { if (it is Ink && !it.isSpace) letters += it else close() }
        close()
        return words
    }

    // endregion

    // region Letters

    /** Whose style typed letters take: that of the letters they replace, or of the one before. */
    private fun near(block: TextBlock, change: Change): Glyph {
        val chars = block.chars.map { it.first }
        fun List<LineChar>.solid() = firstOrNull { it.glyph != null && it.text.isNotBlank() }?.glyph
        val replaced = if (change.typed.startsWith(" ")) null else chars.subList(change.kept, change.tail).solid()
        return replaced ?: chars.take(change.kept).asReversed().solid() ?: chars.drop(change.kept).solid() ?: block.first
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
        val stand = faces.fontFor(letter, choice(font)) ?: return null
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

    /** How wide the gaps between words usually are. */
    private fun gap(block: TextBlock): Float {
        val gaps = block.lines.flatMap { line ->
            line.chars.indices.filter { it > 0 && it < line.chars.lastIndex && line.chars[it].text == " " }.mapNotNull {
                val before = line.chars[it - 1].glyph ?: return@mapNotNull null
                val after = line.chars[it + 1].glyph ?: return@mapNotNull null
                (distance(before, after) - before.length).takeIf { gap -> gap > 0f }
            }
        }.sorted()
        val natural = letter(block.first.font, " ")?.let { em(it) * block.first.along + block.first.onPage(block.first.charSpacing + block.first.wordSpacing) }
        // Straight on both sides, the gaps are stretched. The font knows better.
        if (block.justified && natural != null) return natural
        return gaps.getOrNull(gaps.size / 2) ?: natural ?: (block.first.size * 0.26f)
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

    private fun isBeside(read: PageLines, line: EditableLine) =
        parallel(read, line).any { it !== line && abs(it.across - line.across) < line.first.size && it.text.isNotBlank() && it.start > line.end - 0.5f }

    /**
     * From the start of the line to the next thing on it, or to where the page's text ends. A line that hangs
     * on its right edge or its middle grows the other way, or both ways.
     */
    private fun room(read: PageLines, block: TextBlock): Float {
        val line = block.lines.first()
        val beside = parallel(read, line)
        val next = beside.filter { it !== line && abs(it.across - line.across) < line.first.size && it.start >= line.end - 0.5f }.minOfOrNull { it.start }
        // As far from the page's edge as the text begins, or as far as any other line goes.
        val across = read.corners.map { (x, y) -> (x * line.first.alongX + y * line.first.alongY) / line.first.along }
        val margin = maxOf(beside.maxOf { it.end }, across.max() - (beside.minOf { it.start } - across.min()))
        val right = if (next != null) minOf(next - line.first.size * 0.3f, margin) else margin
        val before = beside.filter { it !== line && abs(it.across - line.across) < line.first.size && it.end <= line.start + 0.5f }.maxOfOrNull { it.end }
        val left = before?.plus(line.first.size * 0.3f) ?: beside.minOf { it.start }
        val middle = (line.start + line.end) / 2f
        return when (block.align) {
            Align.LEFT -> right - line.start
            Align.RIGHT -> line.end - left
            Align.CENTRE -> 2f * minOf(middle - left, right - middle)
        }
    }

    /** Whether [rows] more rows fit under the line at [across] without touching other text or leaving the page. */
    private fun isFree(read: PageLines, block: TextBlock, across: Float, step: Float, rows: Int, left: Float, right: Float): Boolean {
        val line = block.lines.last()
        val lowest = across - rows * step - line.first.size * 0.3f
        val edge = read.corners.minOf { (x, y) -> (y * line.first.alongX - x * line.first.alongY) / line.first.along }
        return lowest > edge + line.first.size && parallel(read, line).none {
            it !in block.lines && it.across < across - step * 0.3f && it.across + it.first.size * 0.75f > lowest && it.start < right && it.end > left
        }
    }

    private fun parallel(read: PageLines, line: EditableLine) = read.lines.filter {
        abs(it.first.alongX / it.first.along - line.first.alongX / line.first.along) < 0.02f &&
            abs(it.first.alongY / it.first.along - line.first.alongY / line.first.along) < 0.02f
    }

    // endregion

    // region Rewriting the page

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
        private const val NARROWEST = 0.75f
        private const val PAGES_TO_LEARN = 20

        private fun across(from: Glyph, to: Glyph) = ((to.y - from.y) * from.alongX - (to.x - from.x) * from.alongY) / from.along

        private fun distance(from: Glyph, to: Glyph) = ((to.x - from.x) * from.alongX + (to.y - from.y) * from.alongY) / from.along

        /** Scripts whose letters join or trade places. Placing them one by one would spell nonsense. */
        private fun needsShaping(c: Char) = c.code in 0x0590..0x08FF || c.code in 0x0900..0x0DFF || c.code in 0x0E00..0x109F ||
            c.code in 0x1780..0x17FF || c.code in 0xFB1D..0xFDFF || c.code in 0xFE70..0xFEFC
    }
}
