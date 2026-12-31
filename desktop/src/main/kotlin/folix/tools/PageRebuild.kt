package folix.tools

import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
import folix.edit.QuarterTurn
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.util.Matrix
import kotlin.math.roundToInt

/** Turns a page into a picture of itself, so that nothing can hide in it any more. Its words can still be found. */
object PageRebuild {
    /**
     * @param drawn the same PDF, open for drawing: page [index] there is the page as it was
     * @param keep the part of the shown page that stays, all of it if null. [document]'s page must have that size already.
     * @param covered is painted black, and what stands there is forgotten
     */
    fun toPicture(document: PDDocument, index: Int, drawn: Pdfium.Document, dots: Float = 200f, quality: Float = 0.85f, grey: Boolean = false, keep: PageBox? = null, covered: List<PageBox> = emptyList()) {
        val page = document.getPage(index)
        val geometry = PageGeometry.of(page)
        val whole = drawn.size(index)
        val part = keep ?: PageBox(0f, 0f, 1f, 1f)
        val scale = minOf(dots / 72f, 7000f / maxOf(whole.width, whole.height))
        val picture = drawn.image(index, (whole.width * scale).roundToInt().coerceAtLeast(1), (whole.height * scale).roundToInt().coerceAtLeast(1), printing = true).let { all ->
            if (keep == null) all else {
                val left = (part.left * all.width).roundToInt().coerceIn(0, all.width - 1)
                val top = (part.top * all.height).roundToInt().coerceIn(0, all.height - 1)
                all.getSubimage(left, top, (part.right * all.width).roundToInt().coerceIn(left + 1, all.width) - left, (part.bottom * all.height).roundToInt().coerceIn(top + 1, all.height) - top)
            }
        }
        if (covered.isNotEmpty()) picture.createGraphics().apply {
            color = java.awt.Color.BLACK
            covered.forEach { val left = (it.left * picture.width).toInt(); val top = (it.top * picture.height).toInt(); fillRect(left, top, kotlin.math.ceil(it.right * picture.width).toInt() - left, kotlin.math.ceil(it.bottom * picture.height).toInt() - top) }
            dispose()
        }
        val words = words(drawn, index, part, covered) + covered.map { Word(Redactor.COVERED, it, 0) }
        // Nothing of the old page stays: not what draws it, nor what hangs on it.
        for (name in page.cosObject.keySet().toList()) if (name.name !in KEPT) page.cosObject.removeItem(name)
        page.resources = PDResources()
        val image = PDImageXObject.createFromByteArray(document, Shrinker.jpeg(Shrinker.scaled(picture, picture.width, picture.height, grey), quality), "page")
        PDPageContentStream(document, page).use { cs ->
            cs.transform(geometry.shownToPage())
            cs.drawImage(image, 0f, 0f, geometry.width, geometry.height)
            if (words.isNotEmpty()) {
                cs.beginText()
                cs.setRenderingMode(RenderingMode.NEITHER)
                words.forEach { hidden(cs, it.text, it.box, geometry, it.turn) }
                cs.endText()
            }
        }
    }

    internal val KEPT = setOf("Type", "Parent", "MediaBox", "CropBox", "Rotate", "UserUnit")
    private val FONT = PDType1Font.HELVETICA

    /** A word to be found but not seen. [turn] is which way it reads: 0 to the right, 90 downwards, and so on. */
    internal class Word(val text: String, val box: PageBox, val turn: Int)

    /** The words of the page that lie wholly in [part], with their places in it. */
    internal fun words(drawn: Pdfium.Document, index: Int, part: PageBox = PageBox(0f, 0f, 1f, 1f), covered: List<PageBox> = emptyList()): List<Word> {
        val size = drawn.size(index)
        val text = drawn.text(index)
        val found = mutableListOf<Word>()
        val word = StringBuilder()
        var box: folix.doc.Box? = null
        var first: folix.doc.Box? = null
        var last: folix.doc.Box? = null
        fun end() {
            box?.let { b ->
                val at = PageBox((b.left / size.width - part.left) / (part.right - part.left), (b.top / size.height - part.top) / (part.bottom - part.top), (b.right / size.width - part.left) / (part.right - part.left), (b.bottom / size.height - part.top) / (part.bottom - part.top))
                val dx = last!!.middle.x - first!!.middle.x
                val dy = last!!.middle.y - first!!.middle.y
                val turn = if (kotlin.math.abs(dy) <= kotlin.math.abs(dx) * 1.5f) (if (dx < -1) 180 else 0) else if (dy > 0) 90 else 270
                if (at.left >= -0.002f && at.top >= -0.002f && at.right <= 1.002f && at.bottom <= 1.002f) found += Word(word.toString(), at, turn)
            }
            word.clear(); box = null
        }
        text.text.forEachIndexed { i, c ->
            fun isCovered() = text.box(i).let { b -> val at = PageBox(b.left / size.width, b.top / size.height, b.right / size.width, b.bottom / size.height); covered.any(at::intersects) }
            if (c.isWhitespace() || !text.isDrawn(i) || isCovered()) end() else {
                val b = text.box(i)
                if (box != null && !goesOn(last!!, b)) end()
                if (box == null) first = b
                word.append(c)
                last = b
                box = box?.with(b) ?: b
            }
        }
        end()
        return found
    }

    /** Whether the letter [b] stands right behind [a], whichever way the line runs. */
    internal fun goesOn(a: folix.doc.Box, b: folix.doc.Box): Boolean {
        val reach = maxOf(a.width, a.height, b.width, b.height) * 1.1f
        val beside = kotlin.math.abs(a.middle.y - b.middle.y) < maxOf(a.height, b.height) * 0.8f && maxOf(b.left - a.right, a.left - b.right) < reach
        val below = kotlin.math.abs(a.middle.x - b.middle.x) < maxOf(a.width, b.width) * 0.8f && maxOf(b.top - a.bottom, a.top - b.bottom) < reach
        return beside || below
    }

    /** [box] is where it is seen, and [turn] which way it reads. */
    internal fun hidden(cs: PDPageContentStream, text: String, box: PageBox, geometry: PageGeometry, turn: Int = 0) {
        val known = text.filter { letter -> try { FONT.encode(letter.toString()); true } catch (e: IllegalArgumentException) { false } }
        val upright = PageGeometry(0f, 0f, geometry.width, geometry.height, -turn)
        val at = QuarterTurn.box(box, -turn)
        val height = (at.bottom - at.top) * upright.height
        val width = (at.right - at.left) * upright.width
        val size = height.coerceIn(1f, 200f)
        val natural = if (known.isBlank()) 0f else FONT.getStringWidth(known) / 1000f * size
        if (natural <= 0f || width <= 0f) return
        cs.setFont(FONT, size)
        cs.setTextMatrix(Matrix(width / natural, 0f, 0f, 1f, at.left * upright.width, (1f - at.bottom) * upright.height).multiply(upright.shownToPage()))
        cs.showText("$known ")
    }
}
