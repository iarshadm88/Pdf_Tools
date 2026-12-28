package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.geometry.Offset
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.PdfImageOverlay
import com.yourname.pdftoolkit.ui.screens.PdfRedactionBox
import com.yourname.pdftoolkit.ui.screens.PdfTextOverlay
import com.yourname.pdftoolkit.ui.screens.TextNote

/** Everything the user changed in the viewer. The original file is never touched. */
data class PdfEdits(
    val strokes: List<AnnotationStroke> = emptyList(),
    val notes: Map<Int, List<TextNote>> = emptyMap(),
    val texts: List<PdfTextOverlay> = emptyList(),
    val images: List<PdfImageOverlay> = emptyList(),
    val redactions: List<PdfRedactionBox> = emptyList(),
    /** Page index to extra degrees clockwise, on top of the page's own rotation. */
    val rotations: Map<Int, Int> = emptyMap(),
    /** The PDF to start from, if lines of its own text were changed. */
    val rewritten: java.io.File? = null
) {
    /** The same with every page number changed by [place]. Whatever lies on a page without a place is left out. */
    internal fun moved(place: (Int) -> Int?): PdfEdits = PdfEdits(
        strokes = strokes.mapNotNull { item -> place(item.pageIndex)?.let { item.copy(pageIndex = it) } },
        notes = notes.moved(place),
        texts = texts.mapNotNull { item -> place(item.pageIndex)?.let { item.copy(pageIndex = it) } },
        images = images.mapNotNull { item -> place(item.pageIndex)?.let { item.copy(pageIndex = it) } },
        redactions = redactions.mapNotNull { item -> place(item.pageIndex)?.let { item.copy(pageIndex = it) } },
        rotations = rotations.moved(place),
        rewritten = rewritten
    )

    internal operator fun plus(other: PdfEdits) = PdfEdits(
        strokes + other.strokes, notes + other.notes, texts + other.texts, images + other.images,
        redactions + other.redactions, rotations + other.rotations, rewritten
    )

    fun hasFixedItemsOn(page: Int) =
        texts.any { it.pageIndex == page } || images.any { it.pageIndex == page }

    fun isTouched(page: Int) = strokes.any { it.pageIndex == page } ||
        redactions.any { it.pageIndex == page } || hasFixedItemsOn(page)

    /**
     * Turns [page] and everything drawn on it. Typed text and pictures stay upright, so they
     * cannot be turned; callers check [hasFixedItemsOn] first.
     *
     * @param aspect width divided by height of the page as shown before turning
     */
    fun rotated(page: Int, degrees: Int, aspect: Float): PdfEdits {
        val turn = QuarterTurn.normalize(degrees)
        if (turn == 0) return this
        val total = QuarterTurn.normalize((rotations[page] ?: 0) + turn)
        return copy(
            strokes = strokes.map { if (it.pageIndex == page) it.rotated(turn, aspect) else it },
            notes = notes.mapValues { (index, list) ->
                if (index == page) list.map { it.rotated(turn) } else list
            },
            redactions = redactions.map { if (it.pageIndex == page) it.rotated(turn) else it },
            rotations = if (total == 0) rotations - page else rotations + (page to total)
        )
    }
}

internal fun <T> Map<Int, T>.moved(place: (Int) -> Int?): Map<Int, T> =
    entries.mapNotNull { (page, value) -> place(page)?.let { it to value } }.toMap()

internal fun AnnotationStroke.rotated(degrees: Int, aspect: Float) = copy(
    points = points.map { QuarterTurn.point(it, degrees) },
    // Widths are a share of the page width, which changes when the page lies on its side.
    strokeWidth = if (degrees % 180 == 0) strokeWidth else strokeWidth * aspect
)

internal fun TextNote.rotated(degrees: Int): TextNote =
    QuarterTurn.point(Offset(x, y), degrees).let { copy(x = it.x, y = it.y) }

internal fun PdfRedactionBox.rotated(degrees: Int): PdfRedactionBox =
    QuarterTurn.box(PageBox(left, top, right, bottom), degrees)
        .let { copy(left = it.left, top = it.top, right = it.right, bottom = it.bottom) }
