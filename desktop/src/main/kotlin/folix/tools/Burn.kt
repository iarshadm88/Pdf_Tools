package folix.tools

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSNumber
import org.apache.pdfbox.cos.COSStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.util.Matrix

/** Makes what an annotation looks like a part of the page. */
object Burn {
    private const val HIDDEN = 2 or 32

    /** Draws [annotations] of this page or of the one it was copied from. Those without a drawing of their own are passed over. */
    fun into(document: PDDocument, page: PDPage, annotations: List<COSDictionary>) {
        val drawn = annotations.mapNotNull { item -> look(item)?.let { place(it, item) } }
        if (drawn.isEmpty()) return
        page.ownResources()
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { content ->
            drawn.forEach { (form, matrix) ->
                content.saveGraphicsState()
                content.transform(matrix)
                content.drawForm(form)
                content.restoreGraphicsState()
            }
        }
    }

    private fun look(item: COSDictionary): PDFormXObject? {
        if (item.getInt(COSName.F, 0) and HIDDEN != 0) return null
        var look = (item.getDictionaryObject(COSName.AP) as? COSDictionary)?.getDictionaryObject(COSName.N)
        if (look !is COSStream && look is COSDictionary) look = item.getCOSName(COSName.AS)?.let((look as COSDictionary)::getDictionaryObject)
        return (look as? COSStream)?.let { PDFormXObject(it) }
    }

    /** As the PDF standard says: the drawing's box, turned by its own matrix, is fitted into the rectangle. */
    private fun place(form: PDFormXObject, item: COSDictionary): Pair<PDFormXObject, Matrix>? {
        val rect = (item.getDictionaryObject(COSName.RECT) as? COSArray)?.let { list -> (0 until list.size()).mapNotNull { (list.getObject(it) as? COSNumber)?.floatValue() } }?.takeIf { it.size == 4 } ?: return null
        val box = form.bBox?.transform(form.matrix)?.bounds2D ?: return null
        if (box.width <= 0 || box.height <= 0) return null
        val left = minOf(rect[0], rect[2])
        val bottom = minOf(rect[1], rect[3])
        val wide = kotlin.math.abs(rect[2] - rect[0]) / box.width.toFloat()
        val high = kotlin.math.abs(rect[3] - rect[1]) / box.height.toFloat()
        return form to Matrix(wide, 0f, 0f, high, left - box.x.toFloat() * wide, bottom - box.y.toFloat() * high)
    }
}
