package folix.tools

import folix.edit.PageGeometry
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.apache.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class WaterSpot(val title: String) { CENTER("Middle"), TOP_LEFT("Top left"), TOP_RIGHT("Top right"), BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right"), TILED("All over") }

/** [picture] is used if there is one, and [text] otherwise. [size] is that of the letters, or the width of the picture, in points. */
data class Watermark(
    val text: String = "CONFIDENTIAL", val picture: File? = null, val size: Float = 48f, /** Degrees, against the clock. */ val turn: Float = 45f, /** From 0 to 1. */ val strength: Float = 0.3f,
    val color: Int = 0x808080, val spot: WaterSpot = WaterSpot.CENTER, /** From 0. Null is all of them. */ val pages: Set<Int>? = null,
    /** One of [LetterFonts]. Empty is the plain one. */ val font: String = "", val bold: Boolean = true
) {
    val isEmpty get() = picture == null && text.isBlank()
}

object Watermarks {
    private const val EDGE = 50f

    /** Returns on how many pages it is. */
    fun write(input: Input, target: File, mark: Watermark, going: Going = Going()): Int = input.changed(target, going) { document ->
        val image = mark.picture?.let { Images.toPdf(document, it, 2000) }
        val label = if (image == null) Letters.of(mark.text.trim(), mark.bold, LetterFonts.find(mark.font)?.let { FontInPdf(document, it.file(mark.bold)) }) else null
        val count = document.numberOfPages
        document.pages.toList().withIndex().count { (index, page) ->
            going.at(0.9f * index / count)
            (mark.pages == null || index in mark.pages).also { if (it) put(document, page, mark, label, image) }
        }
    }

    private fun put(document: PDDocument, page: PDPage, mark: Watermark, label: Letters?, image: PDImageXObject?) {
        // The page as it is seen: cropped, and turned.
        val shown = PageGeometry.of(page)
        page.ownResources()
        PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            // So that every app, and this one, knows what it is and can take it off again.
            cs.beginMarkedContent(COSName.ARTIFACT, PDPropertyList.create(COSDictionary().apply { setName(COSName.TYPE, "Pagination"); setName(COSName.SUBTYPE, "Watermark") }))
            cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = mark.strength; strokingAlphaConstant = mark.strength })
            cs.transform(shown.shownToPage())
            cs.setNonStrokingColor(mark.color shr 16 and 0xFF, mark.color shr 8 and 0xFF, mark.color and 0xFF)
            val width = if (image != null) mark.size else label!!.width * mark.size
            val height = if (image != null) mark.size * image.height / image.width else mark.size
            val angle = Math.toRadians(mark.turn.toDouble())
            /** Turned around its middle, so that it stays where it was put. */
            fun at(x: Float, y: Float) {
                val matrix = Matrix().apply { translate(x, y); rotate(angle) }
                if (image != null) {
                    cs.saveGraphicsState()
                    cs.transform(matrix)
                    cs.drawImage(image, -width / 2, -height / 2, width, height)
                    cs.restoreGraphicsState()
                } else {
                    // Letters stand on the line, and capitals are about 0.7 of the size high.
                    matrix.translate(-width / 2, -mark.size * 0.35f)
                    label!!.draw(cs, matrix, mark.size)
                }
            }
            // The room it takes when it is turned.
            val wide = (abs(width * cos(angle)) + abs(height * sin(angle))).toFloat()
            val high = (abs(width * sin(angle)) + abs(height * cos(angle))).toFloat()
            val left = EDGE + wide / 2
            val bottom = EDGE + high / 2
            when (mark.spot) {
                WaterSpot.CENTER -> at(shown.width / 2, shown.height / 2)
                WaterSpot.TOP_LEFT -> at(left, shown.height - bottom)
                WaterSpot.TOP_RIGHT -> at(shown.width - left, shown.height - bottom)
                WaterSpot.BOTTOM_LEFT -> at(left, bottom)
                WaterSpot.BOTTOM_RIGHT -> at(shown.width - left, bottom)
                WaterSpot.TILED -> {
                    val stepX = maxOf(wide * 1.25f, 40f)
                    val stepY = maxOf(high * 1.25f, 40f)
                    var y = shown.height / 2 % stepY - stepY
                    var row = 0
                    while (y < shown.height + stepY) {
                        var x = shown.width / 2 % stepX - stepX * if (row % 2 == 0) 1f else 1.5f
                        while (x < shown.width + stepX) { at(x, y); x += stepX }
                        y += stepY
                        row++
                    }
                }
            }
            cs.endMarkedContent()
        }
    }
}
