package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.yourname.pdftoolkit.ui.screens.PdfImageOverlay
import com.yourname.pdftoolkit.ui.screens.PdfTextOverlay
import com.yourname.pdftoolkit.ui.screens.PlacedItem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Stamps, typed text and pictures: where they are, how they turn and how their words are drawn.
 * The page on screen and the saved PDF both use this, so they cannot disagree.
 */

internal const val LINE_SPACING = 1.2f
internal val TEXT_FONT: PDFont = PDType1Font.HELVETICA
internal val STAMP_FONT: PDFont = PDType1Font.HELVETICA_BOLD

/** Below a line's baseline there is room for the tail of a "g". */
private const val TAIL = 0.28f
private val TEXT_SIZES = 5f..220f
private const val SMALLEST_PICTURE = 0.05f
private const val LARGEST_PICTURE = 1.5f

internal fun canEncode(line: String): Boolean = try {
    TEXT_FONT.getStringWidth(line)
    true
} catch (e: Exception) {
    false
}

/** How wide [line] is, in points. Words the PDF's own font lacks are drawn with the phone's font. */
internal fun lineWidth(line: String, size: Float, stamp: Boolean): Float =
    if (canEncode(line)) (if (stamp) STAMP_FONT else TEXT_FONT).getStringWidth(line) / 1000f * size
    else Paint().apply { textSize = 100f }.measureText(line) * size / 100f

/** The lines as they are drawn. Long ones are broken between words. */
internal fun PdfTextOverlay.lines(): List<String> {
    if (isStamp) return listOf(text)
    return text.split("\n").flatMap { line ->
        if (lineWidth(line, 1f, false) <= wrapAt) return@flatMap listOf(line)
        val rows = mutableListOf<String>()
        var row = ""
        for (word in line.split(" ")) {
            val longer = if (row.isEmpty()) word else "$row $word"
            if (row.isNotEmpty() && lineWidth(longer, 1f, false) > wrapAt) {
                rows += row
                row = word
            } else row = longer
        }
        rows + row
    }
}

/** An item's place on its page, in points from the top left. It is turned around its middle. */
internal data class ItemBox(val left: Float, val top: Float, val width: Float, val height: Float, val turn: Float) {
    val middle get() = Offset(left + width / 2f, top + height / 2f)

    /** [point] of the page, as seen from an item that is not turned. */
    fun upright(point: Offset) = middle + (point - middle).turned(-turn)

    /** The page's view of [point] of the item. */
    fun onPage(point: Offset) = middle + (point - middle).turned(turn)

    fun contains(point: Offset, slack: Offset = Offset.Zero): Boolean = upright(point).let {
        it.x in (left - slack.x)..(left + width + slack.x) && it.y in (top - slack.y)..(top + height + slack.y)
    }
}

internal fun Offset.turned(degrees: Float): Offset {
    val angle = degrees * PI / 180
    val c = cos(angle).toFloat()
    val s = sin(angle).toFloat()
    return Offset(x * c - y * s, x * s + y * c)
}

/** [page] is the page's size in points. */
internal fun PlacedItem.box(page: Size): ItemBox = when (this) {
    is PdfImageOverlay -> ItemBox(x * page.width, y * page.height, widthNorm * page.width, heightNorm * page.height, turn)
    is PdfTextOverlay -> if (isStamp) ItemBox(
        x * page.width, y * page.height,
        lineWidth(text, fontSizePt, true) + 2 * StampFrame.SIDE * fontSizePt, StampFrame.HEIGHT * fontSizePt, turn
    ) else {
        val lines = lines()
        ItemBox(
            x * page.width, y * page.height, lines.maxOf { lineWidth(it, fontSizePt, false) }.coerceAtLeast(fontSizePt * 0.5f),
            fontSizePt * (1f + TAIL + (lines.size - 1) * LINE_SPACING), turn
        )
    }
}

/**
 * The item with its middle at [middle], [scale] times as large and turned to [turn]. Its middle always
 * stays on the page, so nothing can get lost.
 */
internal fun PlacedItem.placed(page: Size, middle: Offset, scale: Float = 1f, turn: Float = this.turn): PlacedItem {
    val angle = normalTurn(turn)
    val sized = when (this) {
        is PdfTextOverlay -> copy(fontSizePt = (fontSizePt * scale).coerceIn(TEXT_SIZES), turn = angle)
        is PdfImageOverlay -> {
            val share = max(widthNorm, heightNorm)
            val by = scale.coerceIn(minOf(1f, SMALLEST_PICTURE / share), maxOf(1f, LARGEST_PICTURE / share))
            copy(widthNorm = widthNorm * by, heightNorm = heightNorm * by, turn = angle)
        }
    }
    val box = sized.box(page)
    val x = (middle.x.coerceIn(0f, page.width) - box.width / 2f) / page.width
    val y = (middle.y.coerceIn(0f, page.height) - box.height / 2f) / page.height
    return when (sized) {
        is PdfTextOverlay -> sized.copy(x = x, y = y)
        is PdfImageOverlay -> sized.copy(x = x, y = y)
    }
}

/** The same item with other words. Text grows from its corner, a stamp or anything turned from its middle. */
internal fun PlacedItem.reworded(text: String, size: Float, color: Color, page: Size): PlacedItem {
    if (this !is PdfTextOverlay || text.isBlank()) return this
    val new = copy(text = text.trim(), fontSizePt = size, color = color)
    return if (isStamp || turn != 0f) new.placed(page, box(page).middle) else new
}

/** Moved as little as needed to be on the page as a whole, if it fits. */
internal fun PlacedItem.inside(page: Size): PlacedItem {
    val box = box(page)
    fun middle(at: Float, length: Float, room: Float) =
        if (length >= room) room / 2f else at.coerceIn(length / 2f, room - length / 2f)
    return placed(page, Offset(middle(box.middle.x, box.width, page.width), middle(box.middle.y, box.height, page.height)))
}

/** Between -180 and 180. */
internal fun normalTurn(degrees: Float): Float {
    val turn = ((degrees % 360f) + 360f) % 360f
    return if (turn > 180f) turn - 360f else turn
}

/** Nearly straight becomes straight. */
internal fun snappedTurn(degrees: Float): Float {
    val straight = (degrees / 90f).roundToInt() * 90f
    return normalTurn(if (abs(degrees - straight) < 4f) straight else degrees)
}

/** Draws typed text or a stamp. [scale] is pixels per point. */
internal fun Canvas.drawItemText(item: PdfTextOverlay, page: Size, scale: Float) {
    val box = item.box(page)
    save()
    scale(scale, scale)
    rotate(box.turn, box.middle.x, box.middle.y)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = item.color.toArgb()
        textSize = item.fontSizePt
    }
    if (item.isStamp) {
        val line = StampFrame.LINE * item.fontSizePt
        drawRect(
            box.left + line / 2, box.top + line / 2, box.left + box.width - line / 2, box.top + box.height - line / 2,
            Paint(paint).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = line
            }
        )
    }
    item.lines().forEachIndexed { row, line ->
        if (line.isBlank()) return@forEachIndexed
        if (canEncode(line)) {
            // The phone's font is not quite as wide as the PDF's, and the saved page must look the same.
            paint.typeface = if (item.isStamp) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
            paint.textScaleX = 1f
            val natural = paint.measureText(line)
            if (natural > 0f) paint.textScaleX = lineWidth(line, item.fontSizePt, item.isStamp) / natural
        } else {
            paint.typeface = Typeface.DEFAULT
            paint.textScaleX = 1f
        }
        if (item.isStamp) drawText(line, box.left + StampFrame.SIDE * item.fontSizePt, box.top + item.fontSizePt * StampFrame.BASELINE, paint)
        else drawText(line, box.left, box.top + item.fontSizePt * (1f + row * LINE_SPACING), paint)
    }
    restore()
}
