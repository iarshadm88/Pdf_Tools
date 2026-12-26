package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.FloatingSurface
import com.yourname.pdftoolkit.ui.design.QuietButton
import kotlin.math.abs

private val SelectionBlue = Color(0xFF1B3FE0)

internal fun DrawScope.drawPageBox(box: PageBox, color: Color) = drawRect(
    color = color,
    topLeft = Offset(box.left * size.width, box.top * size.height),
    size = Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height)
)

/** Selected text on one page: marks, two handles, and what can be done with it. */
@Composable
internal fun BoxScope.TextSelectionLayer(
    chars: List<TextChar>,
    start: Int,
    end: Int,
    onChange: (Int, Int) -> Unit,
    onClear: () -> Unit,
    onMark: (List<PageBox>, AnnotationTool) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val lines = remember(chars, start, end) { linesOf(chars.subList(start, end)) }
    val from = chars[start].box
    val to = chars[end - 1].box
    val currentStart by rememberUpdatedState(start)
    val currentEnd by rememberUpdatedState(end)
    val currentFrom by rememberUpdatedState(Offset(from.left, from.bottom))
    val currentTo by rememberUpdatedState(Offset(to.right, to.bottom))
    val currentChars by rememberUpdatedState(chars)

    Box(
        Modifier
            .matchParentSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) { detectTapGestures(onTap = { onClear() }) }
            .pointerInput(Unit) {
                var dragging = 0
                detectDragGestures(
                    onDragStart = { at ->
                        fun distance(p: Offset) = (at - Offset(p.x * size.width, p.y * size.height)).getDistance()
                        val reach = 40.dp.toPx()
                        val a = distance(currentFrom)
                        val b = distance(currentTo)
                        dragging = when {
                            a < reach && a < b -> 1
                            b < reach -> 2
                            else -> 0
                        }
                        if (dragging != 0) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { dragging = 0 },
                    onDrag = { change, _ ->
                        if (dragging == 0) return@detectDragGestures
                        change.consume()
                        val at = Offset(change.position.x / size.width, change.position.y / size.height)
                        val index = findClosestCharIndex(at, currentChars)
                        if (index >= 0) {
                            if (dragging == 1 && index < currentEnd) onChange(index, currentEnd)
                            if (dragging == 2 && index >= currentStart) onChange(currentStart, index + 1)
                        }
                    }
                )
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            lines.forEach { drawPageBox(it, SelectionBlue.copy(alpha = 0.28f)) }
            val w = this.size.width
            val h = this.size.height
            drawCircle(SelectionBlue, 8.dp.toPx(), Offset(from.left * w, from.bottom * h))
            drawCircle(SelectionBlue, 8.dp.toPx(), Offset(to.right * w, to.bottom * h))
        }
        val top = lines.minOf { it.top }
        val bottom = lines.maxOf { it.bottom }
        val middle = (lines.minOf { it.left } + lines.maxOf { it.right }) / 2f
        FloatingSurface(
            Modifier.layout { measurable, constraints ->
                val menu = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val gap = 16.dp.roundToPx()
                val x = (middle * size.width - menu.width / 2f).toInt()
                    .coerceIn(0, (size.width - menu.width).coerceAtLeast(0))
                val above = (top * size.height).toInt() - menu.height - gap
                val y = if (above >= 0) above else (bottom * size.height).toInt() + gap
                layout(menu.width, menu.height) { menu.place(x, y) }
            }
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                QuietButton(stringResource(R.string.action_copy), {
                    val text = chars.subList(start, end).joinToString("") { it.text }
                    clipboard.setText(AnnotatedString(text.trim()))
                    Toast.makeText(context, R.string.pdf_copied_to_clipboard, Toast.LENGTH_SHORT).show()
                    onClear()
                })
                listOf(
                    AnnotationTool.HIGHLIGHTER to R.string.viewer_highlight, AnnotationTool.UNDERLINE to R.string.pdf_underline,
                    AnnotationTool.STRIKETHROUGH to R.string.viewer_tool_strike
                ).forEach { (tool, name) ->
                    QuietButton(stringResource(name), {
                        onMark(lines, tool)
                        onClear()
                    })
                }
            }
        }
    }
}

/** Merges characters into one box per line. */
internal fun linesOf(chars: List<TextChar>): List<PageBox> {
    val lines = mutableListOf<PageBox>()
    for (char in chars) {
        val box = char.box
        val middle = (box.top + box.bottom) / 2f
        val at = lines.indexOfLast { middle in it.top..it.bottom }
        if (at < 0) lines += box else lines[at] = lines[at].let {
            PageBox(minOf(it.left, box.left), minOf(it.top, box.top), maxOf(it.right, box.right), maxOf(it.bottom, box.bottom))
        }
    }
    return lines
}

/** The character under or near [at], or -1 when the finger is nowhere near text. */
internal fun findClosestCharIndex(at: Offset, chars: List<TextChar>): Int {
    var best = -1
    var bestDistance = Float.MAX_VALUE
    chars.forEachIndexed { index, char ->
        if (char.text.isBlank()) return@forEachIndexed
        val dx = at.x - (char.box.left + char.box.right) / 2f
        // Lines matter more than columns when picking text with a finger.
        val dy = (at.y - (char.box.top + char.box.bottom) / 2f) * 2f
        val distance = dx * dx + dy * dy
        if (distance < bestDistance) {
            bestDistance = distance
            best = index
        }
    }
    return if (bestDistance <= 0.09f * 0.09f) best else -1
}

/** Start and end (exclusive) of the word around [index]. */
internal fun findWordBounds(index: Int, chars: List<TextChar>): Pair<Int, Int> {
    if (index !in chars.indices) return 0 to 0
    fun isLetter(i: Int): Boolean {
        val c = chars[i].text.firstOrNull() ?: return false
        return c.isLetterOrDigit() || c == '\'' || c == '_' || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
            || Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()
    }
    fun joined(i: Int, j: Int): Boolean {
        if (i !in chars.indices || j !in chars.indices || !isLetter(i) || !isLetter(j)) return false
        val a = chars[i].box
        val b = chars[j].box
        val sameLine = abs(a.bottom - b.bottom) < (a.bottom - a.top)
        val gap = maxOf(a.left, b.left) - minOf(a.right, b.right)
        return sameLine && gap < (a.right - a.left + b.right - b.left) * 0.2f || !sameLine && abs(a.left - b.left) < 0.01f
    }
    var start = index
    while (joined(start - 1, start)) start--
    var end = index + 1
    while (joined(end - 1, end)) end++
    return start to end
}
