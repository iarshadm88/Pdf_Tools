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
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.abs

/** Why a line cannot become what was typed. */
internal class CannotEditException(val reason: Reason, val letter: String = "") : Exception(reason.name) {
    enum class Reason { SCRIPT, LETTER, CHANGED }
}

/**
 * Changes the words of one line inside a PDF.
 *
 * The letters that change are taken out of the page's own instructions and the new ones are put in their
 * place, so the old words are really gone, and nothing else on the page moves. New letters use the line's
 * own font whenever the file has them, and otherwise the closest standard font.
 *
 * @param spareFonts font files for letters that no standard font has, such as the rupee sign
 */
internal class LineEditor(private val document: PDDocument, private val spareFonts: List<() -> InputStream> = emptyList()) {

    private sealed interface Piece {
        /** A letter, and how far the pen should have moved after it. */
        class Letter(val bytes: ByteArray, val font: PDFont, val size: Float, val natural: Float, val wanted: Float) : Piece
        class Gap(val wanted: Float) : Piece
    }

    /** Known letters of every font on the pages read so far. */
    private val known = HashMap<COSDictionary, HashMap<String, Glyph>>()
    private val spares = mutableListOf<PDFont>()

    fun replace(index: Int, lineIndex: Int, expected: String, typed: String) {
        val text = typed.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        val page = document.getPage(index)
        val read = LineReader.read(document, index)
        val line = read.lines.getOrNull(lineIndex)?.takeIf { it.text == expected }
            ?: throw CannotEditException(CannotEditException.Reason.CHANGED)
        if (text == line.text) return
        if ((line.text + text).any(::needsShaping)) throw CannotEditException(CannotEditException.Reason.SCRIPT)
        learn(read.glyphs)

        val room = room(read, line)
        val right = alignedRight(read, line)
        var plan = plan(index, line, text, whole = right)
        // Too long: the whole line is set a little narrower, so that it still looks like one line.
        val left = line.first.units(line.end - line.start)
        val most = line.first.units(room)
        var squeeze = 1f
        if (!right && plan.end(line) > most + 0.5f) {
            plan = plan(index, line, text, whole = true)
            squeeze = (most / plan.width).coerceIn(NARROWEST, 1f)
        }
        val shift = if (right) left - plan.width else 0f
        write(page, plan, squeeze, shift)
        // Only the letters used go into the file.
        plan.pieces.filterIsInstance<Piece.Letter>().map { it.font }.distinct().filter { it in spares && it.willBeSubset() }.forEach { it.subset() }
    }

    // region What to draw

    private class Plan(val removed: Set<Glyph>, val pieces: List<Piece>, val anchor: Glyph, val after: Boolean) {
        val width = pieces.sumOf { (if (it is Piece.Letter) it.wanted else (it as Piece.Gap).wanted).toDouble() }.toFloat()

        /** Where the line ends, in the anchor's units from the start of the line. */
        fun end(line: EditableLine): Float = width + if (after) anchor.units(distance(line.first, anchor) + anchor.length) else 0f
    }

    /** What comes before the change is left alone, unless the [whole] line has to be drawn again. */
    private fun plan(index: Int, line: EditableLine, text: String, whole: Boolean): Plan {
        val same = line.text.commonPrefixWith(text).length
        // Whole letters only: an "fi" can be one letter in the file.
        var kept = 0
        var length = 0
        while (kept < line.chars.size && length + line.chars[kept].text.length <= same) length += line.chars[kept++].text.length
        // A gap has nothing to hold on to.
        while (kept > 0 && line.chars[kept - 1].glyph == null) length -= line.chars[--kept].text.length

        var tail = line.chars.size
        var tailLength = 0
        val common = line.text.commonSuffixWith(text).length.coerceAtMost(minOf(line.text.length, text.length) - length)
        while (tail > kept && tailLength + line.chars[tail - 1].text.length <= common) tailLength += line.chars[--tail].text.length

        val gone = if (whole) line.chars else line.chars.drop(kept)
        val anchor = if (whole) line.first else line.chars.take(kept).lastOrNull()?.glyph ?: line.first
        val near = line.chars.drop(kept).firstOrNull { it.glyph != null && !it.text.isBlank() }?.glyph ?: anchor
        val pieces = mutableListOf<Piece>()
        val gap = gap(line, anchor)
        if (whole) addKept(pieces, line, 0, kept, anchor, gap)
        addTyped(index, pieces, text.substring(length, text.length - tailLength), near, anchor, gap)
        addKept(pieces, line, tail, line.chars.size, anchor, gap)
        return Plan(gone.flatMap { listOfNotNull(it.glyph) + it.shadows }.toSet() + line.margins, pieces, anchor, !whole && kept > 0)
    }

    /** Letters that stay as they are, but may move. */
    private fun addKept(pieces: MutableList<Piece>, line: EditableLine, from: Int, to: Int, anchor: Glyph, gap: Float) {
        for (i in from until to) {
            val glyph = line.chars[i].glyph
            if (glyph == null) {
                pieces += Piece.Gap(gap)
                continue
            }
            val next = if (i + 1 < to) line.chars[i + 1] else null
            val size = relativeSize(glyph, anchor)
            // Kerning and the like: as far as it was before.
            val wanted = if (next?.glyph != null) anchor.units(distance(glyph, next.glyph)) else anchor.units(glyph.length)
            pieces += Piece.Letter(glyph.bytes, glyph.font, size, natural(glyph, size, anchor), wanted)
        }
    }

    private fun addTyped(index: Int, pieces: MutableList<Piece>, typed: String, near: Glyph, anchor: Glyph, gap: Float) {
        val size = relativeSize(near, anchor)
        // Word by word, so that one word never mixes two fonts.
        Regex("\\s|[^\\s]+").findAll(typed).forEach { found ->
            val word = found.value
            if (word.isBlank()) {
                val space = letter(near.font, " ")
                pieces += if (space == null) Piece.Gap(gap) else Piece.Letter(space.bytes, near.font, size, natural(space, size, anchor), gap)
                return@forEach
            }
            val letters = letters(word)
            var own = letters.map { letter(near.font, it) }
            if (null in own) {
                learnMore(index)
                own = letters.map { letter(near.font, it) }
            }
            if (null !in own) own.forEach { glyph ->
                val natural = natural(glyph!!, size, anchor)
                pieces += Piece.Letter(glyph.bytes, near.font, size, natural, natural)
            } else {
                val font = substitute(near.font, letters)
                // Letters in one-size-fits-all fonts are measured differently.
                val points = near.size / anchor.size * anchor.fontSize
                letters.forEach { letter ->
                    val bytes = font.encode(letter)
                    if (font.willBeSubset()) font.addToSubset(letter.codePointAt(0))
                    val natural = font.getStringWidth(letter) / 1000f * points + anchor.charSpacing
                    pieces += Piece.Letter(bytes, font, points, natural, natural)
                }
            }
        }
    }

    private fun letters(word: String) = buildList {
        var i = 0
        while (i < word.length) Character.charCount(word.codePointAt(i)).let { add(word.substring(i, i + it)); i += it }
    }

    /** [glyph]'s font size as it has to be set where [anchor] is drawn. */
    private fun relativeSize(glyph: Glyph, anchor: Glyph) =
        if (glyph.font.cosObject === anchor.font.cosObject && abs(glyph.along - anchor.along) < 0.01f) anchor.fontSize
        else glyph.along / anchor.along * anchor.fontSize

    /** How far the pen moves by itself. */
    private fun natural(glyph: Glyph, size: Float, anchor: Glyph): Float {
        val code = glyph.font.readCode(ByteArrayInputStream(glyph.bytes))
        val space = if (glyph.bytes.size == 1 && code == 32) anchor.wordSpacing else 0f
        return glyph.font.getDisplacement(code).x * size + anchor.charSpacing + space
    }

    /** How wide this line's gaps between words are. */
    private fun gap(line: EditableLine, anchor: Glyph): Float {
        val gaps = line.chars.indices.filter { it > 0 && it < line.chars.lastIndex && line.chars[it].text == " " }.mapNotNull {
            val before = line.chars[it - 1].glyph ?: return@mapNotNull null
            val after = line.chars[it + 1].glyph ?: return@mapNotNull null
            (distance(before, after) - before.length).takeIf { gap -> gap > 0f }
        }.sorted()
        if (gaps.isNotEmpty()) return anchor.units(gaps[gaps.size / 2])
        letter(anchor.font, " ")?.let { return natural(it, anchor.fontSize, anchor) }
        return anchor.units(anchor.size * 0.26f)
    }

    // endregion

    // region Fonts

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
        // A font with only the letters the file uses says it can write others, and then leaves them blank.
        if (font.name.orEmpty().getOrNull(6) == '+' || !font.isEmbedded && font !is PDType1Font) return null
        return try {
            val bytes = font.encode(letter)
            val code = font.readCode(ByteArrayInputStream(bytes))
            if (font.toUnicode(code) != letter || font.getWidth(code) <= 0f) null
            else Glyph(0, 0, bytes, letter, font, 1f, 1f, 0f, 0f, 100f, 0f, 0f, 1f, 0f, 1f, "", false)
        } catch (e: Exception) {
            null
        }
    }

    private fun substitute(font: PDFont, letters: List<String>): PDFont {
        fun PDFont.has(letter: String) = try { encode(letter); getStringWidth(letter) > 0f } catch (e: Exception) { false }
        closest(font).let { standard -> if (letters.all { standard.has(it) }) return standard }
        if (spares.isEmpty()) spareFonts.forEach {
            try { spares += PDType0Font.load(document, it(), true) } catch (e: Exception) { /* This phone lacks that font. */ }
        }
        spares.firstOrNull { spare -> letters.all { spare.has(it) } }?.let { return it }
        val missing = letters.firstOrNull { letter -> spares.none { it.has(letter) } } ?: letters.first()
        throw CannotEditException(CannotEditException.Reason.LETTER, missing)
    }

    private fun closest(font: PDFont): PDFont {
        val name = font.name.orEmpty().substringAfter('+').lowercase()
        val about = font.fontDescriptor
        val bold = listOf("bold", "black", "heavy", "semibd", "cmbx", "-bd").any { it in name } || about != null && (about.isForceBold || about.fontWeight >= 600f)
        val slanted = listOf("italic", "oblique", "cmti", "slant").any { it in name } || about?.isItalic == true
        val fixed = listOf("courier", "mono", "consol", "cmtt", "typewriter").any { it in name } || about?.isFixedPitch == true
        val sans = listOf("sans", "arial", "helvet", "calibri", "roboto", "verdana").any { it in name }
        val serif = !sans && (listOf("times", "serif", "roman", "georgia", "garamond", "cambria", "cmr", "cmbx", "cmti").any { it in name } || about?.isSerif == true)
        return when {
            fixed -> pick(bold, slanted, PDType1Font.COURIER, PDType1Font.COURIER_BOLD, PDType1Font.COURIER_OBLIQUE, PDType1Font.COURIER_BOLD_OBLIQUE)
            serif -> pick(bold, slanted, PDType1Font.TIMES_ROMAN, PDType1Font.TIMES_BOLD, PDType1Font.TIMES_ITALIC, PDType1Font.TIMES_BOLD_ITALIC)
            else -> pick(bold, slanted, PDType1Font.HELVETICA, PDType1Font.HELVETICA_BOLD, PDType1Font.HELVETICA_OBLIQUE, PDType1Font.HELVETICA_BOLD_OBLIQUE)
        }
    }

    private fun pick(bold: Boolean, slanted: Boolean, plain: PDFont, strong: PDFont, leaning: PDFont, both: PDFont) =
        if (bold && slanted) both else if (bold) strong else if (slanted) leaning else plain

    // endregion

    // region Room on the page

    /** From the start of the line to the next thing on it, or to where the page's text ends. */
    private fun room(read: PageLines, line: EditableLine): Float {
        val beside = parallel(read, line)
        val next = beside.filter { it !== line && abs(it.across - line.across) < line.first.size && it.start >= line.end - 0.5f }.minOfOrNull { it.start }
        // As far from the page's edge as the text begins, or as far as any other line goes.
        val across = read.corners.map { (x, y) -> (x * line.first.alongX + y * line.first.alongY) / line.first.along }
        val margin = maxOf(beside.maxOf { it.end }, across.max() - (beside.minOf { it.start } - across.min()))
        return (if (next != null) minOf(next - line.first.size * 0.3f, margin) else margin) - line.start
    }

    /** Amounts in a table line up at their right edge and should go on doing so. */
    private fun alignedRight(read: PageLines, line: EditableLine): Boolean {
        val others = parallel(read, line).filter { it !== line }
        val rights = others.count { abs(it.end - line.end) < 0.7f }
        return rights >= 2 && rights > others.count { abs(it.start - line.start) < 0.7f }
    }

    private fun parallel(read: PageLines, line: EditableLine) = read.lines.filter {
        abs(it.first.alongX / it.first.along - line.first.alongX / line.first.along) < 0.02f &&
            abs(it.first.alongY / it.first.along - line.first.alongY / line.first.along) < 0.02f
    }

    // endregion

    // region Rewriting the page

    private fun write(page: PDPage, plan: Plan, squeeze: Float, shift: Float) {
        val tokens = PDFStreamParser(page).apply { parse() }.tokens
        val changed = (plan.removed + plan.anchor).groupBy { it.op }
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
                show(result, shown, glyphs, plan, squeeze, shift, resources)
            }
            operands.clear()
        }
        val stream = PDStream(document)
        stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(result) }
        page.setContents(stream)
    }

    private fun show(
        out: MutableList<Any>, shown: List<COSBase>, glyphs: List<Glyph>, plan: Plan, squeeze: Float, shift: Float, resources: PDResources
    ) {
        val sample = glyphs.first()
        val gone = glyphs.filter { it in plan.removed }.associateBy { it.at }
        val anchorAt = if (plan.anchor in glyphs) plan.anchor.at else -1
        val row = Row(out)
        // How far the pen still has to go to be where it would have been.
        var owed = 0f
        fun settle() {
            if (abs(owed) > 0.0005f) row.move(owed, sample.fontSize)
            owed = 0f
        }
        fun insert() {
            settle()
            row.end()
            owed -= draw(out, plan, squeeze, shift, resources)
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
                val removed = gone[at]
                if (at == anchorAt && !plan.after) insert()
                if (removed != null) owed += removed.advance
                else {
                    settle()
                    row.letter(code)
                }
                if (at == anchorAt && plan.after) insert()
                last = removed
                at++
            }
        }
        settle()
        row.end()
    }

    /** Draws the new letters and says how far that moved the pen. */
    private fun draw(out: MutableList<Any>, plan: Plan, squeeze: Float, shift: Float, resources: PDResources): Float {
        val anchor = plan.anchor
        if (plan.pieces.isEmpty()) return 0f
        fun set(font: PDFont, size: Float) {
            out.addAll(listOf(resources.add(font), COSFloat(size), Operator.getOperator("Tf")))
        }
        fun scale(percent: Float) {
            out.addAll(listOf(COSFloat(percent), Operator.getOperator("Tz")))
        }
        if (squeeze != 1f) scale(anchor.scaling * squeeze)
        var font: PDFont = anchor.font
        var size = anchor.fontSize
        val row = Row(out)
        if (abs(shift) > 0.0005f) row.move(shift, size)
        plan.pieces.forEach { piece ->
            when (piece) {
                is Piece.Gap -> row.move(piece.wanted, size)
                is Piece.Letter -> {
                    if (piece.font.cosObject !== font.cosObject || piece.size != size) {
                        row.end()
                        font = piece.font
                        size = piece.size
                        set(font, size)
                    }
                    row.letter(piece.bytes)
                    if (abs(piece.wanted - piece.natural) > size * 0.0005f) row.move(piece.wanted - piece.natural, size)
                }
            }
        }
        row.end()
        if (font.cosObject !== anchor.font.cosObject || size != anchor.fontSize) set(anchor.font, anchor.fontSize)
        if (squeeze != 1f) scale(anchor.scaling)
        return (plan.width + shift) * squeeze
    }

    /** Collects letters and movements into one TJ. */
    private class Row(private val out: MutableList<Any>) {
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

        private fun distance(from: Glyph, to: Glyph) = ((to.x - from.x) * from.alongX + (to.y - from.y) * from.alongY) / from.along

        /** Scripts whose letters join or trade places. Placing them one by one would spell nonsense. */
        private fun needsShaping(c: Char) = c.code in 0x0590..0x08FF || c.code in 0x0900..0x0DFF || c.code in 0x0E00..0x109F ||
            c.code in 0x1780..0x17FF || c.code in 0xFB1D..0xFDFF || c.code in 0xFE70..0xFEFC
    }
}
