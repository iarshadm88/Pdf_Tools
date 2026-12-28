package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.DrawObject
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.contentstream.operator.text.BeginText
import com.tom_roush.pdfbox.contentstream.operator.text.EndText
import com.tom_roush.pdfbox.contentstream.operator.text.MoveText
import com.tom_roush.pdfbox.contentstream.operator.text.MoveTextSetLeading
import com.tom_roush.pdfbox.contentstream.operator.text.NextLine
import com.tom_roush.pdfbox.contentstream.operator.text.SetCharSpacing
import com.tom_roush.pdfbox.contentstream.operator.text.SetFontAndSize
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextHorizontalScaling
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextLeading
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRenderingMode
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRise
import com.tom_roush.pdfbox.contentstream.operator.text.SetWordSpacing
import com.tom_roush.pdfbox.contentstream.operator.text.ShowText
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextAdjusted
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextLine
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextLineAndSpace
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDTransparencyGroup
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.hypot

/** One letter as the page draws it, and where in the page's instructions that happens. */
internal class Glyph(
    /** Which of the page's text instructions, counted from the start. -1 inside a form, which other pages may share. */
    val op: Int,
    /** Which letter of that instruction. */
    val at: Int,
    val bytes: ByteArray,
    val text: String,
    val font: PDFont,
    val fontSize: Float,
    /** How far it moves the pen, in text units before horizontal scaling. Spacing included. */
    val advance: Float,
    val charSpacing: Float,
    val wordSpacing: Float,
    val scaling: Float,
    val x: Float,
    val y: Float,
    /** The direction of the line on the page. Its length is the letter size. */
    val alongX: Float,
    val alongY: Float,
    val size: Float,
    /** How far up the page one unit of the font's own height is. */
    val lift: Float,
    val rise: Float,
    val ink: String,
    val invisible: Boolean
) {
    val along = hypot(alongX, alongY)
    /** How far [advance] is on the page, and back. */
    fun onPage(units: Float) = if (fontSize == 0f) 0f else units * along / fontSize
    fun units(onPage: Float) = if (along == 0f) 0f else onPage * fontSize / along
    val length get() = onPage(advance)
}

/** A letter of a line. A gap between words often has no letter of its own: then [glyph] is null. */
internal class LineChar(val text: String, val glyph: Glyph?, val shadows: MutableList<Glyph> = mutableListOf())

/** Letters that stand together on one line in one colour: what a tap picks for editing. */
internal class EditableLine(
    val chars: List<LineChar>, val box: PageBox, val start: Float, val end: Float, val across: Float,
    /** Spaces before and after it. Longer words would land on them. */
    val margins: List<Glyph>
) {
    val text = chars.joinToString("") { it.text }
    val first = chars.first { it.glyph != null }.glyph!!

    /** Where the letter at [index] begins and ends along the line. Only for one that is drawn. */
    fun from(index: Int) = chars[index].glyph!!.let { (it.x * first.alongX + it.y * first.alongY) / first.along }
    fun to(index: Int) = from(index) + chars[index].glyph!!.let { it.length - it.onPage(it.charSpacing) }

    fun isBar(index: Int) = chars[index].text in BARS

    /**
     * What stands together: a cell of a table made with spaces, or the whole of an ordinary line. Wide gaps
     * and upright bars lie between them. A change moves nothing outside its own stretch.
     */
    val stretches: List<IntRange> by lazy {
        val found = mutableListOf<IntRange>()
        var start = -1
        var last = -1
        chars.indices.filter { chars[it].glyph != null && chars[it].text.isNotBlank() }.forEach { i ->
            if (start >= 0 && (isBar(i) || isBar(last) || from(i) - to(last) > first.size * 0.9f)) {
                found += start..last
                start = -1
            }
            if (start < 0) start = i
            last = i
        }
        if (start >= 0) found += start..last
        found
    }

    /** Where in [text] the letter at [index] begins. */
    fun textAt(index: Int) = (0 until index).sumOf { chars[it].text.length }

    private companion object {
        val BARS = setOf("|", "\u00a6", "\u2502", "\u2503", "\u2551")
    }
}

/** [corners] are the page's own, in its own coordinates. */
internal class PageLines(val lines: List<EditableLine>, val glyphs: List<Glyph>, val corners: List<Pair<Float, Float>>)

/** Reads the lines of a page in a way that lets [LineEditor] find each letter again. */
internal object LineReader {
    fun read(document: PDDocument, index: Int): PageLines {
        val page = document.getPage(index)
        val glyphs = glyphs(page)
        val box = page.cropBox
        val corners = listOf(box.lowerLeftX, box.upperRightX).flatMap { x -> listOf(box.lowerLeftY, box.upperRightY).map { x to it } }
        return PageLines(lines(glyphs, PageGeometry.of(page)), glyphs, corners)
    }

    fun glyphs(page: PDPage): List<Glyph> = Engine().also { it.processPage(page) }.glyphs

    private class Engine : PDFStreamEngine() {
        val glyphs = mutableListOf<Glyph>()
        private var op = -1
        private var inText = false
        private var forms = 0
        private var at = 0
        private val codes = ArrayDeque<ByteArray>()
        private var ink = "0 g"
        private val inks = ArrayDeque<String>()

        init {
            listOf(
                BeginText(), Concatenate(), DrawObject(), EndText(), SetGraphicsStateParameters(), Save(), Restore(), NextLine(),
                SetCharSpacing(), MoveText(), MoveTextSetLeading(), SetFontAndSize(), ShowText(), ShowTextAdjusted(), SetTextLeading(),
                SetMatrix(), SetTextRenderingMode(), SetTextRise(), SetWordSpacing(), SetTextHorizontalScaling(), ShowTextLine(),
                ShowTextLineAndSpace()
            ).forEach { addOperator(it) }
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>?) {
            val name = operator.name
            when (name) {
                "q" -> inks.addLast(ink)
                "Q" -> inks.removeLastOrNull()?.let { ink = it }
                in FILLS -> ink = operands.orEmpty().joinToString(" ") + " " + name
            }
            // ' and " show their text by way of Tj, which must not count twice.
            if (name in SHOWS && !inText) {
                if (forms == 0) op++
                at = 0
                inText = true
                try { super.processOperator(operator, operands) } finally { inText = false }
            } else super.processOperator(operator, operands)
        }

        override fun operatorException(operator: Operator, operands: MutableList<COSBase>?, e: java.io.IOException) = Unit

        override fun showForm(form: PDFormXObject) = inside { super.showForm(form) }
        override fun showTransparencyGroup(form: PDTransparencyGroup) = inside { super.showTransparencyGroup(form) }

        private fun inside(show: () -> Unit) {
            val outer = ink
            forms++
            try { show() } finally { forms--; ink = outer }
        }

        override fun showText(string: ByteArray) {
            codes.clear()
            graphicsState.textState.font?.let { font ->
                val input = ByteArrayInputStream(string)
                while (input.available() > 0) {
                    val from = string.size - input.available()
                    font.readCode(input)
                    codes.addLast(string.copyOfRange(from, string.size - input.available()))
                }
            }
            super.showText(string)
        }

        /** Drawn fonts choose their own units. Most count a letter's height as one, some as a number of dots. */
        private fun emOf(font: PDType3Font): Float {
            val unit = abs(font.fontMatrix.scaleY)
            if (unit in 0.0002f..0.002f) return 1f
            val height = (font.fontBBox?.height ?: 0f) * unit
            return if (height > 0f) height / 1.2f else 1f
        }

        override fun showGlyph(matrix: Matrix, font: PDFont, code: Int, displacement: Vector) {
            val bytes = codes.removeFirstOrNull() ?: return
            val state = graphicsState.textState
            val space = if (bytes.size == 1 && code == 32) state.wordSpacing else 0f
            val text = (try { font.toUnicode(code) } catch (e: Exception) { null })
                ?: if (font is PDSimpleFont) code.toChar().toString() else ""
            val lift = hypot(matrix.shearX, matrix.scaleY)
            glyphs += Glyph(
                op = if (forms > 0) -1 else op, at = at++, bytes = bytes, text = LIGATURES[text] ?: text, font = font,
                fontSize = state.fontSize, advance = displacement.x * state.fontSize + state.characterSpacing + space,
                charSpacing = state.characterSpacing, wordSpacing = state.wordSpacing, scaling = state.horizontalScaling,
                x = matrix.translateX, y = matrix.translateY, alongX = matrix.scaleX, alongY = matrix.shearY,
                size = if (font is PDType3Font) lift * emOf(font) else lift, lift = lift, rise = state.rise,
                ink = ink, invisible = state.renderingMode == RenderingMode.NEITHER
            )
        }
    }

    private fun lines(glyphs: List<Glyph>, geometry: PageGeometry): List<EditableLine> {
        class Placed(val glyph: Glyph, val from: Float, val across: Float)
        val seen = glyphs.filter { it.op >= 0 && it.along > 0f && it.size > 0f && it.text.isNotEmpty() && !it.font.isVertical }
        return seen.groupBy { Math.round(Math.toDegrees(kotlin.math.atan2(it.alongY, it.alongX).toDouble())) }.values.flatMap { same ->
            val dx = same.first().let { it.alongX / it.along }
            val dy = same.first().let { it.alongY / it.along }
            // Along the line, and across it.
            val placed = same.map { Placed(it, it.x * dx + it.y * dy, it.y * dx - it.x * dy) }.sortedByDescending { it.across }
            val rows = mutableListOf<MutableList<Placed>>()
            placed.forEach { p ->
                val row = rows.lastOrNull()
                if (row != null && abs(row.first().across - p.across) < minOf(row.first().glyph.size, p.glyph.size) * 0.15f) row += p
                else rows += mutableListOf(p)
            }
            rows.flatMap { row ->
                val lines = mutableListOf<EditableLine>()
                var chars = mutableListOf<LineChar>()
                var end = 0f
                fun close() {
                    // Gaps at either end are nobody's to edit.
                    val margins = mutableListOf<Glyph?>()
                    while (chars.isNotEmpty() && chars.last().text.isBlank()) margins += chars.removeAt(chars.lastIndex).glyph
                    while (chars.isNotEmpty() && chars.first().text.isBlank()) margins += chars.removeAt(0).glyph
                    val drawn = chars.mapNotNull { it.glyph }
                    if (drawn.isNotEmpty()) {
                        val from = drawn.first().let { it.x * dx + it.y * dy }
                        val to = drawn.last().let { it.x * dx + it.y * dy + it.length }
                        val across = row.first().across
                        val size = drawn.maxOf { it.size }
                        fun point(along: Float, lift: Float) =
                            geometry.pageToShown(along * dx - (across + lift) * dy, along * dy + (across + lift) * dx)
                        val corners = listOf(point(from, size * 0.8f), point(to, size * 0.8f), point(from, -size * 0.25f), point(to, -size * 0.25f))
                        lines += EditableLine(
                            chars, PageBox(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y }),
                            from, to, across, margins.filterNotNull()
                        )
                    }
                    chars = mutableListOf()
                }
                row.sortedBy { it.from }.forEach { p ->
                    val before = chars.lastOrNull { it.glyph != null }?.glyph
                    if (before != null) {
                        val gap = p.from - end
                        // Bold is sometimes faked by drawing a letter twice.
                        val twin = chars.takeLast(3).lastOrNull {
                            it.glyph != null && it.text == p.glyph.text && !it.text.isBlank() &&
                                abs(it.glyph.x * dx + it.glyph.y * dy - p.from) < p.glyph.size * 0.12f
                        }
                        if (twin != null) {
                            twin.shadows += p.glyph
                            return@forEach
                        }
                        if (gap > p.glyph.size * 1.5f || gap < -p.glyph.size * 0.6f || before.ink != p.glyph.ink || before.invisible != p.glyph.invisible ||
                            // A bullet is not part of what it stands before.
                            chars.count { !it.text.isBlank() } == 1 && gap + (if (before.text.isBlank()) before.length else 0f) > p.glyph.size * 0.2f && chars.first { !it.text.isBlank() }.text.first() in BULLETS) close()
                        else if (gap > p.glyph.size * 0.17f && !before.text.isBlank() && !p.glyph.text.isBlank()) chars += LineChar(" ", null)
                    }
                    chars += LineChar(p.glyph.text, p.glyph)
                    end = p.from + p.glyph.length - p.glyph.onPage(p.glyph.charSpacing)
                }
                close()
                lines
            }
        }
    }

    private val BULLETS = setOf('\u2022', '\u25e6', '\u25aa', '\u25cf', '\u25cb', '\u2023', '\u2013', '\uf0b7', '\uf0a7')
    val SHOWS = setOf("Tj", "TJ", "'", "\"")
    /** What people type instead. */
    private val LIGATURES = mapOf(
        "\u00a0" to " ", "\ufb00" to "ff", "\ufb01" to "fi", "\ufb02" to "fl", "\ufb03" to "ffi", "\ufb04" to "ffl"
    )
    private val FILLS = setOf("g", "rg", "k", "sc", "scn", "cs")

    /** Two pages use the same font if this is the same. */
    fun key(font: PDFont): COSDictionary = font.cosObject
}
