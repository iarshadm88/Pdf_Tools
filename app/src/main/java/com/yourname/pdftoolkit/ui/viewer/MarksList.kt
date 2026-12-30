package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.ui.graphics.Color
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.screens.AnnotationStroke
import com.yourname.pdftoolkit.ui.screens.AnnotationTool
import com.yourname.pdftoolkit.ui.screens.TextNote

internal enum class PageMarkKind(val label: Int) {
    HIGHLIGHT(R.string.viewer_highlight), UNDERLINE(R.string.pdf_underline), STRIKE(R.string.viewer_tool_strike), NOTE(R.string.pdf_note)
}

/** A highlight, a line on words or a note. [page] counts from 0, and [boxes] are where it is on the shown page. */
internal data class PageMark(val page: Int, val kind: PageMarkKind, val boxes: List<PageBox>, val note: String?, val color: Color?) {
    val top get() = boxes.minOfOrNull { it.top } ?: 0f

    /** The words under it, in the order they are read. A word that is only partly marked is given whole. */
    fun words(text: PageText?): String {
        val chars = text?.chars.orEmpty()
        val marked = BooleanArray(chars.size) { at ->
            val x = (chars[at].box.left + chars[at].box.right) / 2f
            val y = (chars[at].box.top + chars[at].box.bottom) / 2f
            boxes.any { x in it.left..it.right && y in it.top..it.bottom }
        }
        // Some PDFs have gaps between words instead of blanks.
        fun belongs(at: Int, to: Int): Boolean {
            val (left, right) = if (at < to) chars[at] to chars[to] else chars[to] to chars[at]
            return left.turn == 0 && right.turn == 0 && left.text.isNotBlank() && right.text.isNotBlank() &&
                left.box.top < right.box.bottom && right.box.top < left.box.bottom &&
                right.box.left - left.box.right in -(left.box.right - left.box.left)..(left.box.right - left.box.left) * 0.4f
        }
        for (at in 1 until chars.size) if (marked[at - 1] && belongs(at, at - 1)) marked[at] = true
        for (at in chars.size - 2 downTo 0) if (marked[at + 1] && belongs(at, at + 1)) marked[at] = true
        return chars.filterIndexed { at, _ -> marked[at] }.joinToString("") { it.text }.replace(Regex("\\s+"), " ").trim()
    }
}

internal object MarksList {
    private val LISTED = mapOf(
        AnnotationTool.HIGHLIGHTER to PageMarkKind.HIGHLIGHT, AnnotationTool.UNDERLINE to PageMarkKind.UNDERLINE, AnnotationTool.STRIKETHROUGH to PageMarkKind.STRIKE
    )

    /** What was drawn since the PDF was opened. [aspect] is the height of a page divided by its width. */
    fun drawn(strokes: List<AnnotationStroke>, aspect: (Int) -> Float): List<PageMark> = strokes.mapNotNull { stroke ->
        val kind = LISTED[stroke.tool] ?: return@mapNotNull null
        if (stroke.points.isEmpty()) return@mapNotNull null
        PageMark(stroke.pageIndex, kind, listOf(roomOf(stroke, aspect(stroke.pageIndex))), null, stroke.color)
    }

    fun notes(notes: Map<Int, List<TextNote>>): List<PageMark> = notes.flatMap { (page, all) ->
        all.map { PageMark(page, PageMarkKind.NOTE, listOf(PageBox(it.x, it.y, it.x, it.y)), it.text, null) }
    }

    /** What the PDF itself holds, from Folix or from another app. */
    fun inPdf(document: PDDocument): List<PageMark> {
        val found = mutableListOf<PageMark>()
        document.pages.forEachIndexed { index, page ->
            if (!page.cosObject.containsKey("Annots")) return@forEachIndexed
            runCatching {
                val geometry = PageGeometry.of(page)
                page.annotations.filterIsInstance<PDAnnotationTextMarkup>().forEach { mark ->
                    val kind = when (mark.subtype) {
                        PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT -> PageMarkKind.HIGHLIGHT
                        PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE, PDAnnotationTextMarkup.SUB_TYPE_SQUIGGLY -> PageMarkKind.UNDERLINE
                        PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT -> PageMarkKind.STRIKE
                        else -> return@forEach
                    }
                    val quads = mark.quadPoints?.toList().orEmpty().chunked(8).filter { it.size == 8 }.map { q ->
                        geometry.boxFromPage(minOf(q[0], q[2], q[4], q[6]), minOf(q[1], q[3], q[5], q[7]), maxOf(q[0], q[2], q[4], q[6]), maxOf(q[1], q[3], q[5], q[7]))
                    }.ifEmpty { listOfNotNull(mark.rectangle?.let { geometry.boxFromPage(it.lowerLeftX, it.lowerLeftY, it.upperRightX, it.upperRightY) }) }
                    val ink = mark.color?.components?.takeIf { it.size == 3 }?.let { Color(it[0].coerceIn(0f, 1f), it[1].coerceIn(0f, 1f), it[2].coerceIn(0f, 1f)) }
                    if (quads.isNotEmpty()) found += PageMark(index, kind, quads, mark.contents?.trim()?.ifEmpty { null }, ink)
                }
            }
        }
        return found
    }

    /** The part of the page with the words a stroke belongs to. A line under words reaches up over them. */
    fun roomOf(stroke: AnnotationStroke, aspect: Float): PageBox {
        val across = stroke.strokeWidth / 2f
        val down = across / aspect
        val left = stroke.points.minOf { it.x }
        val right = stroke.points.maxOf { it.x }
        val top = stroke.points.minOf { it.y }
        val bottom = stroke.points.maxOf { it.y }
        // The line's width was made from the height of the letters, see lineOn.
        val letters = stroke.strokeWidth / 0.08f / aspect
        return when (stroke.tool) {
            AnnotationTool.UNDERLINE -> PageBox(left, top - letters, right, bottom + down)
            AnnotationTool.STRIKETHROUGH -> PageBox(left, top - letters * 0.6f, right, bottom + letters * 0.45f)
            // Its round ends reach a little over the next words, which are not meant.
            else -> (if (right - left > across) 0f else across).let { PageBox(left - it, top - down, right + it, bottom + down) }
        }
    }
}
