package folix.tools

import folix.Pdfium
import folix.edit.PageBox
import folix.edit.PageGeometry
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
     */
    fun toPicture(document: PDDocument, index: Int, drawn: Pdfium.Document, dots: Float = 200f, quality: Float = 0.85f, grey: Boolean = false, keep: PageBox? = null) {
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
        val words = words(drawn, index, part)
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
                words.forEach { (text, box) -> hidden(cs, text, box, geometry) }
                cs.endText()
            }
        }
    }

    private val KEPT = setOf("Type", "Parent", "MediaBox", "CropBox", "Rotate", "UserUnit")
    private val FONT = PDType1Font.HELVETICA

    /** The words of the page that lie wholly in [part], with their places in it. */
    private fun words(drawn: Pdfium.Document, index: Int, part: PageBox): List<Pair<String, PageBox>> {
        val size = drawn.size(index)
        val text = drawn.text(index)
        val found = mutableListOf<Pair<String, PageBox>>()
        val word = StringBuilder()
        var box: folix.doc.Box? = null
        fun end() {
            box?.let { b ->
                val at = PageBox((b.left / size.width - part.left) / (part.right - part.left), (b.top / size.height - part.top) / (part.bottom - part.top), (b.right / size.width - part.left) / (part.right - part.left), (b.bottom / size.height - part.top) / (part.bottom - part.top))
                if (at.left >= -0.002f && at.top >= -0.002f && at.right <= 1.002f && at.bottom <= 1.002f) found += word.toString() to at
            }
            word.clear(); box = null
        }
        text.text.forEachIndexed { i, c ->
            if (c.isWhitespace() || !text.isDrawn(i)) end() else {
                val b = text.box(i)
                if (box != null && (kotlin.math.abs(b.middle.y - box!!.middle.y) > maxOf(b.height, box!!.height) || b.left > box!!.right + b.height * 2)) end()
                word.append(c)
                box = box?.with(b) ?: b
            }
        }
        end()
        return found
    }

    private fun hidden(cs: PDPageContentStream, text: String, box: PageBox, geometry: PageGeometry) {
        val known = text.filter { letter -> try { FONT.encode(letter.toString()); true } catch (e: IllegalArgumentException) { false } }
        val height = (box.bottom - box.top) * geometry.height
        val width = (box.right - box.left) * geometry.width
        val size = height.coerceIn(1f, 200f)
        val natural = if (known.isBlank()) 0f else FONT.getStringWidth(known) / 1000f * size
        if (natural <= 0f || width <= 0f) return
        cs.setFont(FONT, size)
        cs.setTextMatrix(Matrix(width / natural, 0f, 0f, 1f, box.left * geometry.width, (1f - box.bottom) * geometry.height))
        cs.showText("$known ")
    }
}
