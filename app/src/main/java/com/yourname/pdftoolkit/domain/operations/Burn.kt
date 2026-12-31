package com.yourname.pdftoolkit.domain.operations

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.util.Matrix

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
        val box = form.bBox?.transform(form.matrix)?.let { path -> android.graphics.RectF().also { path.computeBounds(it, true) } } ?: return null
        if (box.width() <= 0 || box.height() <= 0) return null
        val left = minOf(rect[0], rect[2])
        val bottom = minOf(rect[1], rect[3])
        val wide = kotlin.math.abs(rect[2] - rect[0]) / box.width()
        val high = kotlin.math.abs(rect[3] - rect[1]) / box.height()
        return form to Matrix(wide, 0f, 0f, high, left - box.left * wide, bottom - box.top * high)
    }
}

/** Pages often share their resources. Afterwards this one has its own, so that something new is not on all of them. */
internal fun PDPage.ownResources(): PDResources {
    val own = COSDictionary(resources?.cosObject ?: COSDictionary())
    for (kind in listOf(COSName.XOBJECT, COSName.EXT_G_STATE, COSName.FONT, COSName.PROPERTIES)) (own.getDictionaryObject(kind) as? COSDictionary)?.let { own.setItem(kind, COSDictionary(it)) }
    return PDResources(own).also { resources = it }
}

internal fun COSArray.dictionaries(): List<COSDictionary> = (0 until size()).mapNotNull { getObject(it) as? COSDictionary }
