package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.hypot

/** A line of the PDF's own text. [number] is its place in what [LineReader] finds. */
data class LineOnPage(
    val page: Int, val number: Int, val text: String,
    /** Where each character begins, at the foot of the letters, and last where the line ends. Shares of the page. */
    val spots: List<Offset>,
    /** From the foot of the letters to their top. */
    val up: Offset,
    /** The parts of [text] that stand together: the cells of a row, or all of an ordinary line. */
    val stretches: List<IntRange> = if (text.isEmpty()) emptyList() else listOf(text.indices)
) {
    internal companion object {
        fun of(page: Int, number: Int, line: EditableLine, geometry: PageGeometry): LineOnPage {
            val dx = line.first.alongX / line.first.along
            val dy = line.first.alongY / line.first.along
            fun point(along: Float, lift: Float) =
                geometry.pageToShown(along * dx - (line.across + lift) * dy, along * dy + (line.across + lift) * dx)
            val spots = mutableListOf<Offset>()
            var last = line.start
            line.chars.forEachIndexed { i, char ->
                val from = if (char.glyph != null) line.from(i) else last
                val to = if (char.glyph != null) line.to(i) else if (line.chars.getOrNull(i + 1)?.glyph != null) line.from(i + 1) else last
                repeat(char.text.length) { spots += point(from + (to - from) * it / char.text.length, 0f) }
                last = to
            }
            spots += point(last, 0f)
            return LineOnPage(
                page, number, line.text, spots, point(line.start, line.first.size * 0.8f) - point(line.start, 0f),
                line.stretches.map { line.textAt(it.first) until line.textAt(it.last + 1) }
            )
        }
    }
}

/** A place between two characters. */
data class TextSpot(val line: Int, val at: Int)

/** What is chosen for changing. [caret] is where a finger touched it, until it is chosen more exactly. */
data class TextPick(val page: Int, val from: TextSpot, val to: TextSpot, val caret: Int? = null)

/** The chosen part of one line. */
internal class PickedRow(val line: LineOnPage, val from: Int, val to: Int)

/** Choosing text on a page with a finger. Everything here is in the pixels of the page. */
internal class TextPicking(private val lines: List<LineOnPage>, private val page: Size) {
    private inner class Placed(val line: LineOnPage) {
        val spots = line.spots.map { on(it) }
        val up = on(line.up)
        val height = up.getDistance().coerceAtLeast(0.01f)
        val rise = up / height
        /** The way the text runs: upwards turned right. */
        val run = Offset(-rise.y, rise.x)
        val start = dot(spots.first(), run)
        val end = dot(spots.last(), run)
        val lift = dot(spots.first(), rise)

        fun away(at: Offset): Float {
            val along = dot(at, run)
            val above = dot(at, rise) - lift
            return hypot(maxOf(start - along, along - end, 0f), maxOf(-0.3f * height - above, above - height, 0f))
        }

        fun nearest(at: Offset): Int = dot(at, run).let { along -> spots.indices.minBy { abs(dot(spots[it], run) - along) } }
        /** The character under a finger. */
        fun under(at: Offset): Int = dot(at, run).let { along -> (spots.indices.lastOrNull { dot(spots[it], run) <= along } ?: 0).coerceAtMost(line.text.length - 1) }
        fun runsLike(other: Placed) = dot(run, other.run) > 0.99f
        fun isBeside(other: Placed) = abs(lift - other.lift) < minOf(height, other.height) * 0.6f
    }

    private fun on(share: Offset) = Offset(share.x * page.width, share.y * page.height)
    private fun dot(a: Offset, b: Offset) = a.x * b.x + a.y * b.y
    private val placed = lines.filter { it.text.isNotEmpty() }.map(::Placed)
    val isEmpty get() = placed.isEmpty()
    private fun line(number: Int) = placed.firstOrNull { it.line.number == number }

    /** What a tap picks: the stretch under the finger, or the nearest one within [reach]. */
    fun stretchAt(at: Offset, reach: Float): TextPick? {
        val hit = placed.minByOrNull { it.away(at) }?.takeIf { it.away(at) <= reach } ?: return null
        val char = hit.under(at)
        val range = hit.line.stretches.minByOrNull { maxOf(it.first - char, char - it.last, 0) } ?: return null
        val space = hit.line.text.indexOf(' ', char.coerceIn(range))
        return pick(hit.line, range.first, range.last + 1, if (space < 0) range.last + 1 else minOf(space, range.last + 1))
    }

    fun wordAt(at: Offset, reach: Float): TextPick? {
        val hit = placed.minByOrNull { it.away(at) }?.takeIf { it.away(at) <= reach } ?: return null
        val text = hit.line.text
        val char = hit.under(at)
        if (text[char].isWhitespace()) return stretchAt(at, reach)
        var from = char
        while (from > 0 && !text[from - 1].isWhitespace() && text[from - 1] != '|') from--
        var to = char + 1
        while (to < text.length && !text[to].isWhitespace() && text[to] != '|') to++
        return pick(hit.line, from, to, null)
    }

    private fun pick(line: LineOnPage, from: Int, to: Int, caret: Int?) =
        TextPick(line.page, TextSpot(line.number, from), TextSpot(line.number, to), caret)

    /** The place in the picked text that a tap at [at] means, or null if it is beside it. */
    fun caretIn(pick: TextPick, at: Offset, reach: Float): Int? {
        val row = rows(pick).singleOrNull() ?: return null
        val hit = line(row.line.number)?.takeIf { it.away(at) <= reach } ?: return null
        return hit.nearest(at).takeIf { it in row.from..row.to }
    }

    /** [pick] with its beginning or its end moved to [at]. At least one character stays chosen. */
    fun moved(pick: TextPick, start: Boolean, at: Offset): TextPick {
        val anchor = line((if (start) pick.to else pick.from).line) ?: return pick
        // Other cells on the same height are a different text, not more of this one.
        val target = placed.filter { it.runsLike(anchor) && (it === anchor || !it.isBeside(anchor)) }.minByOrNull { it.away(at) } ?: return pick
        val spot = TextSpot(target.line.number, target.nearest(at))
        val next = if (start) pick.copy(from = spot, caret = null) else pick.copy(to = spot, caret = null)
        return if (isBefore(next.from, next.to)) next else pick
    }

    private fun isBefore(a: TextSpot, b: TextSpot): Boolean {
        if (a.line == b.line) return a.at < b.at
        return (line(a.line) ?: return false).lift > (line(b.line) ?: return false).lift
    }

    /** The lines of [pick] from top to bottom. Of several columns, only the one it began in. */
    fun rows(pick: TextPick): List<PickedRow> {
        val first = line(pick.from.line) ?: return emptyList()
        val last = line(pick.to.line) ?: return emptyList()
        if (first === last) return listOf(PickedRow(first.line, pick.from.at, pick.to.at))
        fun shared(it: Placed) = minOf(it.end, maxOf(first.end, last.end)) - maxOf(it.start, minOf(first.start, last.start))
        val between = placed.filter {
            it.runsLike(first) && it.lift < first.lift && it.lift > last.lift && !it.isBeside(first) && !it.isBeside(last) && shared(it) > 0f
        }.sortedByDescending { it.lift }
        val single = mutableListOf<Placed>()
        between.forEach { next ->
            val beside = single.lastOrNull()?.takeIf { it.isBeside(next) }
            if (beside == null) single += next else if (shared(next) > shared(beside)) single[single.lastIndex] = next
        }
        return listOf(PickedRow(first.line, pick.from.at, first.line.text.length)) +
            single.map { PickedRow(it.line, 0, it.line.text.length) } + PickedRow(last.line, 0, pick.to.at)
    }
}
