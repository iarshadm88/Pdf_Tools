package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlin.math.abs

/**
 * Where the letters of the words being typed stand on the page as it would be with them. So the caret and the choice
 * can be shown among the PDF's own letters, and not among those of a font that is only alike.
 */
internal class LiveWords private constructor(
    /** What was typed when this was made. */
    val text: String,
    private val offset: Int, private val whole: String, private val letters: List<Letter>, private val begin: Place, private val gap: Float, private val below: Offset
) {
    private class Letter(val line: LineOnPage, val at: Int)
    /** The foot of the letters, and from there to their top. Shares of the page. */
    class Place(val foot: Offset, val up: Offset)

    /** The lines of the page that the words are in. */
    val lines: List<LineOnPage> get() = letters.map { it.line }.distinct()

    /** How far the letters that begin at [at] are from the start of the whole, along the line, in the dots of a page of [size]. */
    fun along(at: Int, size: Size): Float {
        val up = begin.up.on(size)
        val run = Offset(-up.y, up.x).let { if (it.getDistance() > 0f) it / it.getDistance() else Offset(1f, 0f) }
        val by = place(at).foot.on(size) - begin.foot.on(size)
        return by.x * run.x + by.y * run.y
    }

    /** Whether the caret before [a] and that before [b] are on the same line. */
    fun isSameLine(a: Int, b: Int, size: Size): Boolean {
        val up = begin.up.on(size)
        val by = place(b).foot.on(size) - place(a).foot.on(size)
        return kotlin.math.abs(by.x * up.x + by.y * up.y) < up.getDistance() * up.getDistance() * 0.4f
    }

    /** How many letters, not counting blanks, stand before each place of [whole]. */
    private val counts = IntArray(whole.length + 1).also { for (i in whole.indices) it[i + 1] = it[i] + if (whole[i].isWhitespace()) 0 else 1 }

    /** The place of the caret before character [at] of what was typed. */
    fun place(at: Int): Place {
        val here = offset + at.coerceIn(0, text.length)
        val count = counts[here]
        val blanks = (here - 1 downTo 0).takeWhile { whole[it].isWhitespace() }.map { whole[it] }
        val next = letters.getOrNull(count)
        val last = letters.getOrNull(count - 1)
        // Just before a letter: where it begins.
        if (next != null && whole.getOrNull(here)?.isWhitespace() == false && (last == null || blanks.isNotEmpty() || last.line !== next.line)) return next.line.at(next.at)
        if (last == null) return Place(begin.foot + begin.along() * (gap * blanks.size), begin.up)
        val end = last.line.at(last.at + 1)
        val turns = blanks.count { it == '\n' }
        if (turns > 0) return Place(last.line.spots.first() + below * turns.toFloat(), end.up)
        return Place(end.foot + end.along() * (gap * blanks.size), end.up)
    }

    private fun LineOnPage.at(i: Int) = Place(spots[i.coerceIn(spots.indices)], up)
    private fun Place.along() = letters.firstOrNull()?.line?.let { line -> (line.spots.last() - line.spots.first()).let { if (it.getDistance() > 0f) it / it.getDistance() else null } } ?: Offset(1f, 0f)

    /** The place in what was typed that is nearest to [spot], in the dots of a page of [size]. */
    fun nearest(spot: Offset, size: Size): Int = (0..text.length).minBy { i ->
        val place = place(i)
        val middle = place.foot.on(size) + place.up.on(size) * 0.4f
        val up = place.up.on(size).let { if (it.getDistance() > 0f) it / it.getDistance() else Offset(0f, -1f) }
        val away = spot - middle
        // The right line first, and then the right letter in it.
        abs(away.x * up.x + away.y * up.y) * 6 + abs(away.x * -up.y + away.y * up.x)
    }

    /** What lies behind the letters from [from] up to [to]. */
    fun areas(from: Int, to: Int, size: Size): List<Path> {
        val first = counts[offset + from.coerceIn(0, text.length)]
        val last = counts[offset + to.coerceIn(0, text.length)]
        return letters.subList(first, maxOf(first, last)).groupBy { it.line }.map { (line, some) ->
            val a = line.spots[some.first().at].on(size)
            val b = line.spots[some.last().at + 1].on(size)
            val up = line.up.on(size)
            Path().apply { (a - up * 0.32f).let { moveTo(it.x, it.y) }; listOf(b - up * 0.32f, b + up * 1.12f, a + up * 1.12f).forEach { lineTo(it.x, it.y) }; close() }
        }
    }

    companion object {
        private fun Offset.on(size: Size) = Offset(x * size.width, y * size.height)

        /** Finds what [typing] would be, [text], among the [lines] of the page as it would be. Null if it is not there as expected. */
        fun of(typing: Typing, text: String, lines: List<LineOnPage>, size: Size): LiveWords? {
            val rows = typing.rows
            val first = rows.first().line
            val whole = if (typing.single) first.text.replaceRange(typing.start, typing.end, text) else text
            val wanted = whole.filterNot(Char::isWhitespace)
            val up = first.up.on(size)
            val high = up.getDistance().coerceAtLeast(0.01f)
            val rise = up / high
            fun lift(line: LineOnPage) = line.spots.first().on(size).let { it.x * rise.x + it.y * rise.y }
            fun along(spot: Offset) = spot.on(size).let { it.x * -rise.y + it.y * rise.x }
            val left = rows.minOf { along(it.line.spots.first()) }
            val right = rows.maxOf { along(it.line.spots.last()) }
            val top = lift(first)
            val like = lines.filter { it.text.isNotBlank() && it.up.on(size).let { other -> other.getDistance() > 0f && (other.x * up.x + other.y * up.y) / (other.getDistance() * high) > 0.99f } }
            val found = mutableListOf<Letter>()
            fun take(line: LineOnPage) { line.text.forEachIndexed { i, c -> if (!c.isWhitespace()) found += Letter(line, i) } }
            if (wanted.isNotEmpty()) {
                if (typing.single) take(like.filter { line -> line.text.filterNot(Char::isWhitespace) == wanted && abs(lift(line) - top) < high }.minByOrNull { abs(lift(it) - top) } ?: return null)
                else for (line in like.filter { lift(it) < top + high * 0.5f && along(it.spots.last()) > left - high && along(it.spots.first()) < right + high }.sortedByDescending(::lift)) {
                    if (found.size >= wanted.length) break
                    if (wanted.startsWith(line.text.filterNot(Char::isWhitespace), found.size)) take(line) else if (found.isNotEmpty()) return null
                }
                if (found.size != wanted.length) return null
            }
            val step = typing.look.step * size.width
            return LiveWords(
                text, if (typing.single) typing.start else 0, whole, found, Place(first.spots[typing.start], first.up), typing.look.size * 0.27f,
                Offset(-rise.x * step / size.width, -rise.y * step / size.height)
            )
        }
    }
}
