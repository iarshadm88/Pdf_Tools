package com.yourname.pdftoolkit.ui.viewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix

/** Words that cannot be seen, on top of a picture of them, so that they can be searched and copied. */
internal object HiddenText {
    private val FONT = PDType1Font.HELVETICA

    /** Adds [words], each with its place on the shown page, but none where the page has text already. */
    fun add(document: PDDocument, index: Int, words: List<Pair<String, PageBox>>) {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        val there = try {
            PageTextReader.read(document, index, geometry).chars.filter { it.text.isNotBlank() }.map { it.box }
        } catch (e: Exception) {
            emptyList()
        }
        val missing = words.filter { (_, box) ->
            there.none { (it.left + it.right) / 2f in box.left..box.right && (it.top + it.bottom) / 2f in box.top..box.bottom }
        }
        if (missing.isEmpty()) return
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            cs.transform(geometry.shownToPage())
            cs.beginText()
            cs.setRenderingMode(RenderingMode.NEITHER)
            missing.forEach { (text, box) -> put(cs, text, box, 0, geometry) }
            cs.endText()
        }
    }

    /** [box] is on the page turned so that the text is upright; [turn] is how far it was turned. */
    fun put(cs: PDPageContentStream, text: String, box: PageBox, turn: Int, geometry: PageGeometry) {
        val known = text.filter(::isKnown)
        if (known.isBlank()) return
        val upright = PageGeometry(0f, 0f, geometry.width, geometry.height, -turn)
        val boxHeight = (box.bottom - box.top) * upright.height
        val boxWidth = (box.right - box.left) * upright.width
        val size = (boxHeight * 0.8f).coerceIn(1f, 200f)
        val natural = FONT.getStringWidth(known) / 1000f * size
        if (natural <= 0f || boxWidth <= 0f) return
        cs.setFont(FONT, size)
        cs.setTextMatrix(
            Matrix(
                boxWidth / natural, 0f, 0f, 1f,
                box.left * upright.width, (1f - box.bottom) * upright.height + boxHeight * 0.2f
            ).multiply(upright.shownToPage())
        )
        cs.showText(known)
    }

    private fun isKnown(letter: Char) = try {
        FONT.encode(letter.toString())
        true
    } catch (e: IllegalArgumentException) {
        false
    }
}
