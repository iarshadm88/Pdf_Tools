package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

internal enum class Align { LEFT, RIGHT, CENTRE }

/** What a tap picks for editing: one line, or the lines of a paragraph that was wrapped. */
internal class TextBlock(val lines: List<EditableLine>, val align: Align, /** Rows end at the same place on both sides. */ val justified: Boolean,
    /** How far rows may go. A little more than they do, if other text on the page goes further. */ val limit: Float) {
    /** Each letter with the number of its line. The break between two lines reads as a space. */
    val chars: List<Pair<LineChar, Int>> = lines.flatMapIndexed { row, line ->
        val broken = row < lines.lastIndex && !line.text.endsWith("-")
        line.chars.map { it to row } + if (broken) listOf(LineChar(" ", null) to row) else emptyList()
    }
    val text = chars.joinToString("") { it.first.text }
    val box = PageBox(lines.minOf { it.box.left }, lines.minOf { it.box.top }, lines.maxOf { it.box.right }, lines.maxOf { it.box.bottom })
    /** Where each character of [text] is, as shares of the shown page. */
    fun spots(geometry: PageGeometry): List<Offset> {
        var last = Offset(0f, 0f)
        return chars.flatMap { (char, _) ->
            char.glyph?.let { last = geometry.pageToShown(it.x + it.alongX / it.along * it.length / 2f, it.y + it.alongY / it.along * it.length / 2f) }
            List(char.text.length) { last }
        }
    }
    val left = lines.minOf { it.start }
    val right = lines.maxOf { it.end }
    val first get() = lines.first().first
    val invisible get() = first.invisible
}

internal object Paragraphs {
    /**
     * Joins lines that belong together. A line goes on in the next one only if the next one's first word
     * would not have fitted behind it: that is what tells a wrapped paragraph from a list or an address.
     */
    fun of(lines: List<EditableLine>, corners: List<Pair<Float, Float>>): List<TextBlock> {
        val blocks = mutableListOf<TextBlock>()
        // What stands behind a bullet or a number of its own begins something new.
        val labels = lines.filter { it.text.length == 1 && it.text[0] in BULLETS || LABEL.matches(it.text) }
        val marked = lines.filterTo(HashSet()) { line ->
            labels.any { abs(it.across - line.across) < line.first.size * 0.3f && it.end <= line.start && line.start - it.end < line.first.size * 5 }
        }
        // How wide text usually is here. A page with next to nothing on it cannot tell, its size can.
        val page = minOf(corners.maxOf { it.first } - corners.minOf { it.first }, corners.maxOf { it.second } - corners.minOf { it.second })
        val span = maxOf(lines.maxOfOrNull { it.end }?.minus(lines.minOf { it.start }) ?: 0f, page * 0.65f)
        lines.groupBy { Math.round(it.first.alongX / it.first.along * 50) to Math.round(it.first.alongY / it.first.along * 50) }.values.forEach { same ->
            val left = same.sortedWith(compareBy({ -it.across }, { it.start })).toMutableList()
            while (left.isNotEmpty()) {
                val rows = mutableListOf(left.removeAt(0))
                while (true) {
                    val next = follower(rows, left) ?: break
                    left -= next
                    rows += next
                }
                blocks += block(split(rows, same, marked, span), same, corners).also { made -> left += rows.filter { row -> made.none { row in it.lines } } }
                left.sortWith(compareBy({ -it.across }, { it.start }))
            }
        }
        // In reading order, so that a number always means the same block.
        return blocks.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    private fun follower(rows: List<EditableLine>, others: List<EditableLine>): EditableLine? {
        val last = rows.last()
        val size = last.first.size
        val step = if (rows.size > 1) rows[rows.size - 2].across - last.across else null
        return others.filter { next ->
            val down = last.across - next.across
            down > size * 0.8f && (if (step != null) abs(down - step) < size * 0.12f else down < size * 2.1f) &&
                abs(next.first.size - size) < size * 0.06f && next.first.ink == last.first.ink && next.first.invisible == last.first.invisible &&
                next.start < last.end && next.end > last.start
        }.minByOrNull { abs(it.start - last.start) }?.takeIf { next ->
            // The first line of a paragraph may be set in, or stick out.
            abs(next.start - last.start) < size * 0.35f || rows.size == 1 && abs(next.start - last.start) < size * 4f && next.end > last.start + size * 4 ||
                abs((next.start + next.end) - (last.start + last.end)) < size * 0.5f
        }
    }

    /** Keeps only as many rows as really wrap into each other. */
    private fun split(rows: List<EditableLine>, all: List<EditableLine>, marked: Set<EditableLine>, span: Float): List<EditableLine> {
        val own = rows.maxOf { it.end }
        val wide = own - rows.minOf { it.start }
        // Three rows that nearly fill their width are a paragraph of that width. Fewer could be anything.
        val sure = rows.size > 2 && rows.dropLast(1).count { own - it.end < wide * 0.15f } >= (rows.size - 1) * 0.6f
        val right = if (sure) own else maxOf(own, column(rows, all))
        for (i in 0 until rows.lastIndex) {
            val next = rows[i + 1]
            val word = next.chars.takeWhile { it.text.isNotBlank() }.mapNotNull { it.glyph }
            val width = if (word.isEmpty()) 0f else word.sumOf { it.length.toDouble() }.toFloat()
            val room = right - rows[i].end
            val starts = next.text.firstOrNull { !it.isWhitespace() }
            // In a narrow block, a capital is more likely the next item than the next word.
            if (next in marked || wide < span * 0.4f && (starts?.isUpperCase() == true || starts?.isDigit() == true)) return rows.take(i + 1)
            if (width + rows[i].first.size * 0.15f < room || starts in BULLETS || NUMBER.containsMatchIn(next.text)) return rows.take(i + 1)
        }
        return rows
    }

    /** Where the text that begins at the same place ends. */
    private fun column(rows: List<EditableLine>, all: List<EditableLine>): Float =
        all.filter { line -> rows.any { abs(line.start - it.start) < 1f } }.maxOf { it.end }

    private fun block(rows: List<EditableLine>, all: List<EditableLine>, corners: List<Pair<Float, Float>>): List<TextBlock> {
        val first = rows.first()
        val near = 0.8f
        if (rows.size > 1) {
            val body = rows.drop(1)
            val straightLeft = body.all { abs(it.start - body.first().start) < near }
            val full = rows.dropLast(1)
            val straightRight = full.all { abs(it.end - full.first().end) < near }
            val centred = rows.all { abs((it.start + it.end) - (first.start + first.end)) < 2 * near }
            val sameStart = straightLeft && abs(first.start - body.first().start) < near
            val align = when {
                sameStart -> Align.LEFT
                centred -> Align.CENTRE
                straightLeft && !(rows.size == 2 && abs(first.end - body.first().end) < near) -> Align.LEFT
                straightRight && abs(rows.last().end - first.end) < near -> Align.RIGHT
                else -> Align.LEFT
            }
            val right = rows.maxOf { it.end }
            val wide = right - rows.minOf { it.start }
            val limit = column(rows, all).takeIf { it - right < wide * 0.12f } ?: right
            return listOf(TextBlock(rows, align, align == Align.LEFT && straightRight && (rows.size > 2 || all.any { it !in rows && abs(it.end - first.end) < near && abs(it.start - body.first().start) < near }), maxOf(right, limit)))
        }
        val others = all.filter { it !== first }
        val lefts = others.count { abs(it.start - first.start) < near }
        val rights = others.count { abs(it.end - first.end) < near }
        val middle = first.start + first.end
        val middles = others.count { abs(it.start + it.end - middle) < 2 * near && abs(it.start - first.start) > near }
        val across = corners.map { (x, y) -> (x * first.first.alongX + y * first.first.alongY) / first.first.along }
        val onPage = abs(across.min() + across.max() - middle) < 3f
        return listOf(TextBlock(rows, when {
            rights >= 2 && rights > lefts -> Align.RIGHT
            lefts == 0 && (onPage || middles >= 1) -> Align.CENTRE
            else -> Align.LEFT
        }, false, first.end))
    }

    val BULLETS = setOf('•', '◦', '▪', '●', '○', '‣', '–', '\uf0b7', '\uf0a7')
    private val LABEL = Regex("^\\(?[0-9a-zA-Z]{1,3}[.)]$")
    private val NUMBER = Regex("^\\s*(\\(?[0-9]{1,3}[.)]|\\(?[a-zA-Z][.)])\\s")
}
