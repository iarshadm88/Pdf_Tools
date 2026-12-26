package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/*
 * Underlines and shapes are kept as plain pen strokes. So they turn with the page, are erased,
 * undone and saved exactly like handwriting.
 */

internal val SHAPES = setOf(AnnotationTool.RECTANGLE, AnnotationTool.CIRCLE, AnnotationTool.ARROW)
internal val TEXT_LINES = setOf(AnnotationTool.UNDERLINE, AnnotationTool.STRIKETHROUGH)

/** Yellow is for highlighting; a yellow line can hardly be seen. */
internal val LineRed = Color(0xFFD32F2F)

/** The outline of a shape dragged from [from] to [to], in pixels. [width] is the line's width. */
internal fun shapePoints(tool: AnnotationTool, from: Offset, to: Offset, width: Float): List<Offset> = when (tool) {
    AnnotationTool.RECTANGLE -> listOf(from, Offset(to.x, from.y), to, Offset(from.x, to.y), from)
    AnnotationTool.CIRCLE -> {
        val centre = (from + to) / 2f
        val rx = abs(to.x - from.x) / 2f
        val ry = abs(to.y - from.y) / 2f
        (0..48).map { step ->
            val angle = 2 * PI * step / 48
            Offset(centre.x + rx * cos(angle).toFloat(), centre.y + ry * sin(angle).toFloat())
        }
    }
    AnnotationTool.ARROW -> {
        val length = (to - from).getDistance()
        val head = minOf(maxOf(width * 4f, length * 0.16f), length * 0.5f)
        val direction = atan2(to.y - from.y, to.x - from.x)
        fun side(turn: Float) = Offset(to.x - head * cos(direction + turn), to.y - head * sin(direction + turn))
        listOf(from, to, side(0.5f), to, side(-0.5f))
    }
    else -> listOf(from, to)
}

/** A line to draw on the page: ends and width as shares of the page's width and height. */
internal data class TextLine(val from: Offset, val to: Offset, val width: Float)

/**
 * The words a finger drew along, as a neat line under or through them. Null where there is no
 * text, as on a scan; then the line goes where it was drawn.
 */
internal fun lineAlongText(tool: AnnotationTool, chars: List<TextChar>, left: Float, right: Float, y: Float, aspect: Float): TextLine? {
    val near = chars.filter { it.text.isNotBlank() && it.box.right > left && it.box.left < right }
    fun middle(char: TextChar) = (char.box.top + char.box.bottom) / 2f
    val closest = near.minByOrNull { abs(middle(it) - y) } ?: return null
    val height = closest.box.bottom - closest.box.top
    if (abs(middle(closest) - y) > height * 1.3f) return null
    val line = near.filter { middle(closest) in it.box.top..it.box.bottom }
    return lineOn(tool, PageBox(line.minOf { it.box.left }, line.minOf { it.box.top }, line.maxOf { it.box.right }, line.maxOf { it.box.bottom }), aspect)
}

/** [aspect] is the page's height divided by its width. */
internal fun lineOn(tool: AnnotationTool, box: PageBox, aspect: Float): TextLine {
    val height = box.bottom - box.top
    val y = if (tool == AnnotationTool.UNDERLINE) box.bottom else box.top + height * 0.58f
    return TextLine(Offset(box.left, y), Offset(box.right, y), (height * aspect * 0.08f).coerceAtLeast(0.0012f))
}

/** How far [point] is from the line through [points]. */
internal fun distanceToLine(point: Offset, points: List<Offset>): Float {
    if (points.size < 2) return points.firstOrNull()?.let { (it - point).getDistance() } ?: Float.MAX_VALUE
    return points.zipWithNext().minOf { (a, b) ->
        val along = b - a
        val length = along.x * along.x + along.y * along.y
        val t = if (length == 0f) 0f else (((point.x - a.x) * along.x + (point.y - a.y) * along.y) / length).coerceIn(0f, 1f)
        hypot(point.x - a.x - along.x * t, point.y - a.y - along.y * t)
    }
}

/** What a stamp says, and in which ink. */
internal val STAMPS = listOf(
    "APPROVED" to Color(0xFF1B8A3A), "REJECTED" to Color(0xFFC62828), "DRAFT" to Color(0xFF5F6368),
    "CONFIDENTIAL" to Color(0xFFC62828), "FINAL" to Color(0xFF1B3FE0), "FOR REVIEW" to Color(0xFFB26A00), "VOID" to Color(0xFFC62828)
)

/** A stamp's frame, in shares of its letter size. The page on screen and the saved PDF both use it. */
internal object StampFrame {
    const val SIDE = 0.55f
    const val TOP = 0.32f
    const val LINE = 0.11f
    const val HEIGHT = 1f + 2 * TOP
    /** From the top of the frame. Capitals are about 0.72 of the letter size, so this centres them. */
    const val BASELINE = (HEIGHT + 0.72f) / 2
}
